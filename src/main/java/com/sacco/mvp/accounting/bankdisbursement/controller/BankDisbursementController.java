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
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.util.UriComponentsBuilder;

@Controller @RequiredArgsConstructor @RequestMapping(BankDisbursementController.BASE)
public class BankDisbursementController {
    public static final String BASE="/reports/financial/bank-disbursements";
    private static final String VIEWS="accounting/bank-disbursements/";
    private final BankDisbursementService service;
    private final BankDisbursementPdf documents;
    @ModelAttribute void headers(HttpServletResponse response){response.setHeader("Cache-Control","no-store");}
    public record Criteria(@DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate from,
        @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate through,String search,
        @DateTimeFormat(iso=DateTimeFormat.ISO.DATE_TIME) OffsetDateTime cutoff,Integer page){}
    private Filter filter(Criteria c){return service.filter(c.from(),c.through(),Objects.toString(c.search(),""),c.cutoff(),c.page()==null?0:c.page());}
    static String query(Filter f,int page){
        return UriComponentsBuilder.newInstance().queryParam("from","{a}").queryParam("through","{b}").queryParam("search","{q}")
            .queryParam("cutoff","{c}").queryParam("page",page).encode().buildAndExpand(f.from(),f.through(),f.search(),f.cutoff()).toUriString();
    }
    private void context(Model m,Filter f){m.addAttribute("filter",f);m.addAttribute("query",query(f,f.page()));}
    @GetMapping public String report(@AuthenticationPrincipal AppUserPrincipal a,Criteria criteria,Model m){
        var f=filter(criteria);context(m,f);m.addAttribute("results",service.report(a,f));
        m.addAttribute("previous",query(f,Math.max(0,f.page()-1)));m.addAttribute("next",query(f,f.page()+1));return VIEWS+"report";
    }
    @GetMapping("/{id}") public String details(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable UUID id,Criteria criteria,
            @RequestParam(defaultValue="0") int detailPage,Model m){
        var f=filter(criteria);context(m,f);var t=service.transfer(a,id,f.cutoff());
        m.addAttribute("transfer",t);m.addAttribute("results",service.details(a,t,f.cutoff(),detailPage));m.addAttribute("detailPage",detailPage);return VIEWS+"details";
    }
    @GetMapping({"/pdf","/print","/{id}/pdf","/{id}/print"}) @ResponseBody
    public ResponseEntity<byte[]> document(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable(required=false) UUID id,
            Criteria criteria,Locale locale,jakarta.servlet.http.HttpServletRequest request){
        byte[] pdf=documents.build(a,filter(criteria),id,locale);
        String disposition=request.getRequestURI().endsWith("/print")?"inline":"attachment";
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).header("Content-Disposition",disposition+"; filename=\"bank-disbursements.pdf\"").body(pdf);
    }
    @GetMapping({"/new","/{id}/edit"}) public String form(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable(required=false) UUID id,Model m){
        var f=service.edit(a,id);m.addAttribute("form",f);return editor(a,f,m);
    }
    private String editor(AppUserPrincipal a,Form f,Model m){
        m.addAttribute("accounts",service.accounts(a,"",0).stream().limit(25).toList());
        service.selected(a,f.getAccountId()).ifPresent(c->m.addAttribute("selected",c));return VIEWS+"form";
    }
    @InitBinder("form") void bind(WebDataBinder b){b.setAllowedFields("id","revision","accountId","date","reference","debit","evidence","numbers");}
    @PostMapping("/save") public String save(@AuthenticationPrincipal AppUserPrincipal a,@ModelAttribute("form") Form f,BindingResult result,Model m,HttpServletResponse response){
        service.authorizeEdit(a);
        if(!result.hasErrors()){
            try{service.save(a,f);return "redirect:"+BASE+"/"+f.getId();}
            catch(IllegalArgumentException invalid){
                if(invalid.getMessage()==null || !invalid.getMessage().startsWith("bankRecon."))throw invalid;
                result.reject(invalid.getMessage());
            }
        }
        response.setStatus(400);return editor(a,f,m);
    }
    @GetMapping("/accounts") @ResponseBody public List<Choice> accounts(@AuthenticationPrincipal AppUserPrincipal a,
        @RequestParam(defaultValue="") String search,@RequestParam(defaultValue="0") int page){return service.accounts(a,search,page);}
    @GetMapping("/vouchers") @ResponseBody public List<Voucher> vouchers(@AuthenticationPrincipal AppUserPrincipal a,@RequestParam UUID account,
        @RequestParam UUID transfer,@RequestParam(defaultValue="") String search,@RequestParam(defaultValue="0") int page){return service.candidates(a,account,transfer,search,page);}
    @ExceptionHandler(IllegalArgumentException.class) String invalid(IllegalArgumentException error,Model m,HttpServletResponse response){
        response.setStatus(400);m.addAttribute("managementError","bankRecon.large".equals(error.getMessage())?"bankRecon.large":"bankRecon.parameters");
        return "accounting/management/error";
    }
}
