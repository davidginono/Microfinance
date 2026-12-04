package com.sacco.mvp.accounting.bankdisbursement.controller;

import com.sacco.mvp.accounting.bankdisbursement.dto.BankDisbursements.*;
import com.sacco.mvp.accounting.bankdisbursement.service.*;
import com.sacco.mvp.security.AppUserPrincipal;
import jakarta.servlet.http.HttpServletResponse;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.util.UriComponentsBuilder;

@Controller @RequiredArgsConstructor @RequestMapping(BankDisbursementController.BASE)
public class BankDisbursementController {
    public static final String BASE="/reports/financial/bank-disbursements";
    private static final String VIEWS="accounting/bank-disbursements/";
    private final BankDisbursementService service;
    private final BankDisbursementPdf documents;
    @ModelAttribute void headers(HttpServletResponse response){
        response.setHeader("Cache-Control","no-store");
        response.addHeader("Vary","X-Statement-Fragment");
    }
    private String preview(Model model, Filter filter, String fragment) {
        model.addAttribute("parametersQuery",criteriaUrl(filter).encode()
            .buildAndExpand(filter.from(),filter.through(),filter.search()).toUriString());
        return VIEWS+("report".equals(fragment)?"preview-fragment":"report");
    }
    public record Criteria(@DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate from,
        @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate through,String search,
        @DateTimeFormat(iso=DateTimeFormat.ISO.DATE_TIME) OffsetDateTime cutoff,Integer page,UUID accountId){}
    private Filter filter(Criteria c){return service.filter(c.from(),c.through(),Objects.toString(c.search(),""),c.cutoff(),c.page()==null?0:c.page(),c.accountId());}
    static String query(Filter f,int page){
        return criteriaUrl(f).queryParam("run",true)
            .queryParam("cutoff","{c}").queryParam("page",page).encode().buildAndExpand(f.from(),f.through(),f.search(),f.cutoff()).toUriString();
    }
    private static UriComponentsBuilder criteriaUrl(Filter f){
        return UriComponentsBuilder.newInstance().queryParam("from","{a}").queryParam("through","{b}").queryParam("search","{q}")
            .queryParamIfPresent("accountId",Optional.ofNullable(f.accountId()));
    }
    private void context(Model m,Filter f){m.addAttribute("filter",f);m.addAttribute("query",query(f,f.page()));}
    @GetMapping public String report(@AuthenticationPrincipal AppUserPrincipal a,@ModelAttribute Criteria criteria,BindingResult binding,
            @RequestParam(defaultValue="false") boolean run,
            @RequestHeader(name="X-Statement-Fragment",required=false) String fragment,Model m,HttpServletResponse response){
        service.authorize(a);
        m.addAttribute("today",service.today());
        try {
            if(criteria!=null && criteria.accountId()!=null)m.addAttribute("account",service.selectedAccount(a,criteria.accountId()));
            if(binding.hasErrors())throw new IllegalArgumentException("bankRecon.parameters");
            var f=filter(criteria);
            context(m,f);
            if(run){
                m.addAttribute("results",service.report(a,f));
                m.addAttribute("scopeLabel",service.scopeLabel(a));
                m.addAttribute("previous",query(f,Math.max(0,f.page()-1)));m.addAttribute("next",query(f,f.page()+1));
                return preview(m,f,fragment);
            }
        } catch(IllegalArgumentException invalid) {
            if(!binding.hasErrors() && !"bankRecon.parameters".equals(invalid.getMessage()))throw invalid;
            response.setStatus(HttpStatus.BAD_REQUEST.value());
            m.addAttribute("formError","bankRecon.parameters");
        }
        return VIEWS+"report";
    }
    @GetMapping("/accounts") @ResponseBody public List<Account> accounts(@AuthenticationPrincipal AppUserPrincipal a,
            @RequestParam(defaultValue="") String search,@RequestParam(defaultValue="0") int page){
        return service.accounts(a,search,page);
    }
    @GetMapping("/{id}") public String details(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable UUID id,Criteria criteria,
            @RequestParam(defaultValue="0") int detailPage,
            @RequestHeader(name="X-Statement-Fragment",required=false) String fragment,Model m){
        var f=filter(criteria);context(m,f);var t=service.transfer(a,id,f.cutoff());
        m.addAttribute("scopeLabel",service.scopeLabel(a));
        m.addAttribute("transfer",t);
        m.addAttribute("results",service.details(a,t,f.cutoff(),detailPage));
        m.addAttribute("detailPage",detailPage);
        return preview(m,f,fragment);
    }
    @GetMapping({"/pdf","/print","/{id}/pdf","/{id}/print"}) @ResponseBody
    public ResponseEntity<byte[]> document(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable(required=false) UUID id,
            Criteria criteria,Locale locale,jakarta.servlet.http.HttpServletRequest request){
        byte[] pdf=documents.build(a,filter(criteria),id,locale);
        String disposition=request.getRequestURI().endsWith("/print")?"inline":"attachment";
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).header("Content-Disposition",disposition+"; filename=\"bank-disbursements.pdf\"").body(pdf);
    }
    @ExceptionHandler(IllegalArgumentException.class) String invalid(IllegalArgumentException error,Model m,HttpServletResponse response){
        response.setStatus(400);m.addAttribute("managementError","bankRecon.large".equals(error.getMessage())?"bankRecon.large":"bankRecon.parameters");
        return "accounting/management/error";
    }
}
