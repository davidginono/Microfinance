package com.sacco.mvp.accounting.controller;

import com.sacco.mvp.accounting.dto.OpeningBalanceDtos.AccountChoice;
import com.sacco.mvp.accounting.dto.OpeningBalanceDtos.Form;
import com.sacco.mvp.accounting.dto.OpeningBalanceDtos.RowForm;
import com.sacco.mvp.accounting.service.OpeningBalanceService;
import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.service.ApplicationClock;
import lombok.RequiredArgsConstructor;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.beans.PropertyEditorSupport;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static com.sacco.mvp.accounting.dto.OpeningBalanceDtos.MAX_ROWS;

@Controller
@RequiredArgsConstructor
@RequestMapping("/finance/opening-balances")
public class OpeningBalanceController {
    private static final String ROOT="/finance/opening-balances";
    private final OpeningBalanceService service;
    private final ApplicationClock clock;
    private final ObjectMapper json;

    @InitBinder("openingForm")
    public void bind(WebDataBinder binder) {
        binder.setAllowedFields("requestKey","replaces","date","description","rows","approvalRequired","correctionReason");
        binder.registerCustomEditor(List.class,"rows",new PropertyEditorSupport() {
            @Override
            public void setAsText(String value) {
                if(value.length()>250_000)throw new IllegalArgumentException("Opening rows exceed the request limit");
                try{
                    var rows=json.readValue(value,RowForm[].class);
                    if(rows==null || rows.length>MAX_ROWS)throw new IllegalArgumentException("Invalid number of opening rows");
                    setValue(Arrays.asList(rows));
                }catch(JacksonException failure){
                    throw new IllegalArgumentException("Invalid opening rows",failure);
                }
            }
        });
    }

    @GetMapping
    public String register(@AuthenticationPrincipal AppUserPrincipal a,@RequestParam(defaultValue="0") int page,Model model) {
        var rows=service.proposals(a,page);
        model.addAttribute("rows",rows.stream().limit(25).toList());
        model.addAttribute("hasNext",rows.size()>25);
        model.addAttribute("page",page);
        model.addAttribute("baseline",service.baseline(a).orElse(null));
        model.addAttribute("approvalRequired",service.approvalRequired(a));
        return "accounting/openings/register";
    }

    @PostMapping("/approval")
    public String configureApproval(@AuthenticationPrincipal AppUserPrincipal a,@RequestParam boolean approvalRequired,
                                    RedirectAttributes flash) {
        service.configureApproval(a,approvalRequired);
        flash.addFlashAttribute("successMessageCode","openings.approvalSaved");
        return "redirect:"+ROOT;
    }

    @GetMapping("/new")
    public String form(@AuthenticationPrincipal AppUserPrincipal a,Model model) {
        service.authorize(a,"CREATE");
        var form=new Form();
        form.setRows(List.of(new RowForm(null,null,null),new RowForm(null,null,null)));
        service.baseline(a).filter(b->!b.archived()).ifPresent(b->{form.setReplaces(b.id());form.setDate(b.date());});
        form.setApprovalRequired(service.approvalRequired(a));
        model.addAttribute("openingForm",form);
        return formPage(model);
    }

    @GetMapping(value="/accounts",produces=MediaType.APPLICATION_JSON_VALUE)
    @ResponseBody
    public ResponseEntity<List<AccountChoice>> accounts(@AuthenticationPrincipal AppUserPrincipal a,
        @RequestParam(defaultValue="") String search,@RequestParam(defaultValue="0") int page) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.accounts(a,search,page));
    }

    @PostMapping
    public String submit(@AuthenticationPrincipal AppUserPrincipal a,@ModelAttribute("openingForm") Form form,BindingResult errors,
                         Model model,RedirectAttributes flash) {
        service.authorize(a,"CREATE");
        if(!errors.hasErrors()){
            try{
                UUID id=service.submit(a,form);
                flash.addFlashAttribute("successMessageCode",service.proposal(a,id).state().equals("POSTED")
                    ? "openings.posted" : "openings.sent");
                return "redirect:"+ROOT+"/"+id;
            }catch(IllegalArgumentException failure){errors.reject(failure.getMessage());}
        }
        if(errors.hasFieldErrors("rows") || form.getRows().isEmpty()){
            form.setRows(List.of(new RowForm(null,null,null),new RowForm(null,null,null)));
        }
        form.setApprovalRequired(service.approvalRequired(a));
        return formPage(model);
    }

    @GetMapping("/{id}")
    public String detail(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable UUID id,Model model) {
        var proposal=service.proposal(a,id);
        model.addAttribute("proposal",proposal);
        model.addAttribute("entries",service.entries(a,id));
        model.addAttribute("independent",!a.getMemberId().equals(proposal.maker()));
        return "accounting/openings/details";
    }

    @PostMapping("/{id}/decision")
    public String review(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable UUID id,
                         @RequestParam boolean approved,@RequestParam String reason,RedirectAttributes flash) {
        try{
            service.review(a,id,approved,reason);
            flash.addFlashAttribute("successMessageCode",approved?"openings.posted":"openings.returned");
        }catch(IllegalArgumentException failure){
            flash.addFlashAttribute("reviewError",failure.getMessage());
            flash.addFlashAttribute("reviewReason",reason);
        }
        return "redirect:"+ROOT+"/"+id;
    }

    @GetMapping("/{id}/evidence")
    public ResponseEntity<byte[]> evidence(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable UUID id) {
        return service.evidence(a,id).map(bytes->ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .contentType(MediaType.APPLICATION_PDF)
            .header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=opening-trial-balance.pdf")
            .header("X-Content-Type-Options","nosniff").header("Content-Security-Policy","sandbox").body(bytes))
            .orElseGet(()->ResponseEntity.notFound().cacheControl(CacheControl.noStore()).build());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Void> invalidRequest(){return ResponseEntity.badRequest().build();}

    private String formPage(Model model) {
        model.addAttribute("today",clock.today());
        model.addAttribute("openingMaxRows",MAX_ROWS);
        return "accounting/openings/form";
    }
}
