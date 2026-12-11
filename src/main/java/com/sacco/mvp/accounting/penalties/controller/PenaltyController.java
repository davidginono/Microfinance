package com.sacco.mvp.accounting.penalties.controller;

import com.sacco.mvp.accounting.loans.service.LoanRecordingPdfService;
import com.sacco.mvp.accounting.penalties.dto.Penalties.*;
import com.sacco.mvp.accounting.penalties.service.PenaltyService;
import com.sacco.mvp.accounting.penalties.service.PenaltyService.Action;
import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.web.WebRequestClassifier;
import com.sacco.mvp.web.WorkspaceDenial;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.context.MessageSource;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.util.UriComponentsBuilder;
import java.util.*;

@Controller
@RequiredArgsConstructor
public class PenaltyController {
    private static final String BASE="/finance/overdue-penalties";
    private static final String REPORT="/reports/financial/operations/penalty-stoppage";
    private final PenaltyService penalties;
    private final LoanRecordingPdfService pdf;
    private final MessageSource messages;

    @InitBinder("command") void command(WebDataBinder b) {
        b.setAllowedFields("key","reason","checked","evidence","fingerprint");
    }
    @InitBinder("filter") void filter(WebDataBinder b) {
        b.setAllowedFields("client","product","staff","state","from","through","cutoff","page");
    }
    @GetMapping(BASE)
    public String list(@AuthenticationPrincipal AppUserPrincipal actor,@RequestParam(defaultValue="ELIGIBLE") Tab tab,
                       @RequestParam(defaultValue="") String search,@RequestParam(defaultValue="0") int page,
                       HttpServletRequest request,HttpServletResponse response,Model m) {
        response.addHeader("Vary",WebRequestClassifier.PENALTY_FRAGMENT_HEADER);
        m.addAttribute("records",penalties.list(actor,tab,search,page));
        m.addAttribute("tab",tab);
        m.addAttribute("search",search);
        return WebRequestClassifier.isPenaltyRegisterFragment(request)
            ? "accounting/penalties/register-section" : "accounting/penalties/register";
    }
    @GetMapping(BASE+"/{loan}")
    public String detail(@AuthenticationPrincipal AppUserPrincipal actor,@PathVariable UUID loan,
                         @RequestParam(required=false) UUID requestId,@RequestParam(defaultValue="0") int page,Model m) {
        var detail=penalties.detail(actor,loan,requestId,page);
        m.addAttribute("item",detail);
        m.addAttribute("agreement",detail.loan().agreement());
        m.addAttribute("token",UUID.randomUUID());
        return "accounting/penalties/details";
    }
    @PostMapping(BASE+"/{loan}/{action}")
    public String act(@AuthenticationPrincipal AppUserPrincipal actor,@PathVariable UUID loan,@PathVariable Action action,
                      @RequestParam(required=false) UUID requestId,@RequestParam UUID key,
                      @ModelAttribute("command") Command command,RedirectAttributes flash) {
        String url="redirect:"+BASE+"/"+loan;
        try {
            penalties.act(actor,loan,requestId,action,command);
            flash.addFlashAttribute("notice","penalty.saved");
        } catch(IllegalArgumentException ex) {
            flash.addFlashAttribute("problem",messageKey(ex));
            flash.addFlashAttribute("entry",command);
            flash.addFlashAttribute("attempt",action);
            if(requestId!=null)url+="?requestId="+requestId;
        }
        return url;
    }
    @GetMapping(REPORT)
    public String report(@AuthenticationPrincipal AppUserPrincipal actor, @ModelAttribute("filter") Filter filter,
                         BindingResult binding, @RequestParam(defaultValue = "false") boolean run,
                         @RequestHeader(name = WorkspaceDenial.REQUEST_HEADER, required = false) String workspaceRequest,
                         Model model, HttpServletResponse response) {
        if (!run || binding.hasErrors()) {
            penalties.reportParameters(actor, filter);
            if (binding.hasErrors()) {
                return reportParameterError("penalty.error.filter", workspaceRequest, model, response);
            }
            return "accounting/penalties/report-parameters";
        }
        try {
            model.addAttribute("report", penalties.report(actor, filter, null));
            model.addAttribute("parametersQuery", reportQuery(filter, false));
            model.addAttribute("snapshotQuery", reportQuery(filter, true));
            return "accounting/penalties/report-preview";
        } catch (IllegalArgumentException ex) {
            return reportParameterError(messageKey(ex), workspaceRequest, model, response);
        }
    }

    private String reportParameterError(String problem, String workspaceRequest, Model model, HttpServletResponse response) {
        // Workspace GET navigation renders the returned form only for a successful HTML response.
        if (!"1".equals(workspaceRequest)) response.setStatus(HttpStatus.BAD_REQUEST.value());
        model.addAttribute("problem", problem);
        return "accounting/penalties/report-parameters";
    }

    private String reportQuery(Filter filter, boolean includeCutoff) {
        var query = UriComponentsBuilder.newInstance()
            .queryParam("from", "{from}").queryParam("through", "{through}")
            .queryParam("client", "{client}").queryParam("product", "{product}").queryParam("staff", "{staff}")
            .queryParam("state", filter.getState());
        Map<String, Object> values = new HashMap<>(Map.of(
            "from", filter.getFrom(), "through", filter.getThrough(),
            "client", filter.getClient(), "product", filter.getProduct(), "staff", filter.getStaff()));
        if (includeCutoff) {
            query.queryParam("cutoff", "{cutoff}");
            values.put("cutoff", filter.getCutoff());
        }
        return query.encode().buildAndExpand(values).toUriString();
    }
    @GetMapping(REPORT+"/{format:pdf|print}")
    @ResponseBody
    public ResponseEntity<byte[]> export(@AuthenticationPrincipal AppUserPrincipal actor,@ModelAttribute("filter") Filter f,
                                          @PathVariable String format,Locale locale) {
        var report=penalties.report(actor,f,format);
        var lines=new ArrayList<String>();
        lines.add(f.getFrom()+" - "+f.getThrough()+"   "+label("cutoff",locale)+" "+f.getCutoff());
        lines.add(label("stopped",locale)+" "+report.stopped()+"   "+label("resumed",locale)+" "+report.resumed()+
            "   "+label("open",locale)+" "+report.open());
        lines.add(label("client",locale)+" "+f.getClient()+"   "+label("product",locale)+" "+f.getProduct()+"   "+
            label("stoppedBy",locale)+" "+f.getStaff()+"   "+label("state."+f.getState(),locale));
        for(var row:report.rows()) {
            lines.add(row.number()+" | "+row.client()+" | "+row.product()+" | "+label("duration",locale)+" "+row.days());
            lines.add(label("stoppedBy",locale)+" "+row.stoppedBy()+" | "+row.stopped()+" | "+row.reason()+" | "+row.reference());
            lines.add(row.resumed()==null?label("open",locale):label("resumed",locale)+" "+row.resumed()+" | "+
                row.requestedBy()+" | "+row.resumeReason()+" | "+label("verifiedBy",locale)+" "+row.verifiedBy());
        }
        var doc=new LoanRecordingPdfService.Document(label("report",locale),report.institution(),report.branch(),"penalty-stoppage.pdf",lines);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_PDF)
            .header(HttpHeaders.CONTENT_DISPOSITION,("print".equals(format)?"inline":"attachment")+"; filename=penalty-stoppage.pdf")
            .body(pdf.render(doc));
    }
    private String label(String key,Locale locale) {return messages.getMessage("penalty."+key,null,locale);}
    private String messageKey(IllegalArgumentException ex) {
        var key=Objects.toString(ex.getMessage(),"");
        return key.startsWith("penalty.error.") || key.startsWith("charges.error.") || key.startsWith("voucher.error.")?key:"penalty.error.input";
    }
    @ModelAttribute void noStore(HttpServletResponse response) { response.setHeader("Cache-Control","no-store"); }
    @ExceptionHandler(IllegalArgumentException.class)
    void invalid(IllegalArgumentException ex) {throw new ResponseStatusException(HttpStatus.BAD_REQUEST,null,ex);}
}
