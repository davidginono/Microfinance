package com.sacco.mvp.accounting.controller;

import com.sacco.mvp.accounting.dto.OpeningBalanceDtos.Form;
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
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.UUID;

@Controller
@RequiredArgsConstructor
@RequestMapping("/finance/opening-balances")
public class OpeningBalanceController {
    private static final String ROOT="/finance/opening-balances";
    private final OpeningBalanceService service;
    private final ApplicationClock clock;

    @InitBinder("openingForm")
    public void bind(WebDataBinder binder) {
        binder.setAllowedFields("requestKey","replaces","date","reference","entries","approvalRequired","correctionReason");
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
        var form=new Form();
        service.baseline(a).filter(b->!b.archived()).ifPresent(b->{form.setReplaces(b.id());form.setDate(b.date());});
        form.setApprovalRequired(service.approvalRequired(a));
        model.addAttribute("openingForm",form);
        return formPage(a,model);
    }

    @PostMapping
    public String submit(@AuthenticationPrincipal AppUserPrincipal a,@ModelAttribute("openingForm") Form form,BindingResult errors,
                         @RequestParam(required=false) MultipartFile evidence,Model model,RedirectAttributes flash) {
        service.authorize(a,"CREATE");
        if(!errors.hasErrors()){
            try{
                UUID id=service.submit(a,form,evidence);
                flash.addFlashAttribute("successMessageCode",service.proposal(a,id).state().equals("POSTED")
                    ? "openings.posted" : "openings.sent");
                return "redirect:"+ROOT+"/"+id;
            }catch(IllegalArgumentException failure){errors.reject(failure.getMessage());}
        }
        form.setApprovalRequired(service.approvalRequired(a));
        return formPage(a,model);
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
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_PDF)
            .header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=opening-trial-balance.pdf")
            .header("X-Content-Type-Options","nosniff").header("Content-Security-Policy","sandbox").body(service.evidence(a,id));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Void> invalidRequest(){return ResponseEntity.badRequest().build();}

    private String formPage(AppUserPrincipal a,Model model) {
        service.authorize(a,"CREATE");
        model.addAttribute("today",clock.today());
        return "accounting/openings/form";
    }
}
