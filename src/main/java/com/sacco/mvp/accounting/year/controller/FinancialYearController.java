package com.sacco.mvp.accounting.year.controller;

import com.sacco.mvp.accounting.year.dto.FinancialYearModels.*;
import com.sacco.mvp.accounting.year.service.FinancialYearService;
import com.sacco.mvp.security.AppUserPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.io.IOException;
import java.util.UUID;

@Controller
@RequiredArgsConstructor
@RequestMapping("/finance/financial-years")
public class FinancialYearController {
    private static final String ROOT="/finance/financial-years";
    private final FinancialYearService years;

    @GetMapping
    public String register(@AuthenticationPrincipal AppUserPrincipal actor,@RequestParam(defaultValue="0") int page,Model model) {
        var rows=years.years(actor,page);
        model.addAttribute("rows",rows.stream().limit(25).toList());
        model.addAttribute("next",rows.size()>25);
        model.addAttribute("policy",years.policy(actor));
        model.addAttribute("accounts",years.equityAccounts(actor));
        common(model,page);
        return "accounting/year/register";
    }

    @GetMapping("/{year}")
    public String details(@AuthenticationPrincipal AppUserPrincipal actor,@PathVariable int year,@RequestParam(defaultValue="0") int page,Model model) {
        var details=years.details(actor,year,page);
        model.addAttribute("details",details);
        model.addAttribute("ownBranch",actor.getStationId());
        if (!details.year().state().equals("CLOSED")) {
            model.addAttribute("transfer",years.plan(actor,year));
            model.addAttribute("transferKey",UUID.randomUUID());
            model.addAttribute("accounts",years.equityAccounts(actor));
        }
        model.addAttribute("branchKeys",details.branches().stream().collect(java.util.stream.Collectors.toMap(Branch::id,b->UUID.randomUUID())));
        common(model,page);
        return "accounting/year/details";
    }

    @GetMapping("/{year}/reviews/{id}")
    public String snapshot(@AuthenticationPrincipal AppUserPrincipal actor,@PathVariable int year,@PathVariable UUID id,
                           @RequestParam(defaultValue="0") int page,Model model) {
        var snapshot=years.reviewed(actor,year,id);
        if (page<0 || page>1000) throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST);
        model.addAttribute("year",year);
        model.addAttribute("review",id);
        model.addAttribute("statement",snapshot.statementId());
        model.addAttribute("trial",snapshot.trial().stream().skip(page*25L).limit(25).toList());
        model.addAttribute("next",snapshot.trial().size()>(page+1)*25);
        model.addAttribute("page",page);
        return "accounting/year/snapshot";
    }

    @GetMapping("/{year}/opening-balances")
    public String carried(@AuthenticationPrincipal AppUserPrincipal actor,@PathVariable int year,
                          @RequestParam(defaultValue="0") int page,Model model) {
        var snapshot=years.carried(actor,year);
        if (page<0 || page>1000) throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST);
        var balances=snapshot.trial().stream().filter(line->java.util.Set.of("ASSET","LIABILITY","EQUITY").contains(line.type())).toList();
        model.addAttribute("trial",balances.stream().skip(page*25L).limit(25).toList());
        model.addAttribute("next",balances.size()>(page+1)*25);
        model.addAttribute("page",page);
        model.addAttribute("year",year);
        model.addAttribute("carried",true);
        return "accounting/year/snapshot";
    }

    @GetMapping("/{year}/evidence/{id}")
    public ResponseEntity<byte[]> document(@AuthenticationPrincipal AppUserPrincipal actor,@PathVariable int year,@PathVariable UUID id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_PDF)
            .header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.attachment().filename("reconciliation-"+year+".pdf").build().toString())
            .header("X-Content-Type-Options","nosniff").body(years.document(actor,year,id));
    }

    @PostMapping
    public String open(@AuthenticationPrincipal AppUserPrincipal actor,@RequestParam int year,@RequestParam UUID requestKey,
                       @RequestParam String reason,@RequestParam(required=false) UUID earningsAccount,
                       Model model,RedirectAttributes flash) {
        try {
            years.change(actor,year,new Command(requestKey,null,Action.OPEN,reason,earningsAccount));
        } catch (IllegalArgumentException failure) {
            model.addAttribute("yearError",failure.getMessage());
            model.addAttribute("inputYear",year);
            model.addAttribute("reason",reason);
            model.addAttribute("earningsAccount",earningsAccount);
            return register(actor,0,model);
        }
        return saved(year,flash);
    }

    @PostMapping("/{year}")
    public String change(@AuthenticationPrincipal AppUserPrincipal actor,@PathVariable int year,@RequestParam UUID requestKey,
                         @RequestParam int expected,@RequestParam Action action,@RequestParam String reason,
                         @RequestParam(required=false) UUID earningsAccount,@RequestParam(required=false) Boolean reviewRequired,@RequestParam(defaultValue="false") boolean bankPdfRequired,
                         Model model,RedirectAttributes flash) {
        try {
            if (action==Action.OPEN) throw new IllegalArgumentException("financialYear.error.changed");
            years.change(actor,year,new Command(requestKey,expected,action,reason,earningsAccount,reviewRequired,bankPdfRequired));
        } catch (IllegalArgumentException failure) {
            model.addAttribute("yearError",failure.getMessage());
            model.addAttribute("reason",reason);
            model.addAttribute("settingsInput",action==Action.CONFIGURE);
            model.addAttribute("selectedEquity",earningsAccount);
            model.addAttribute("selectedReview",reviewRequired);
            model.addAttribute("selectedBankPdf",bankPdfRequired);
            return details(actor,year,0,model);
        }
        return saved(year,flash);
    }

    @PostMapping("/{year}/transfer")
    public String transfer(@AuthenticationPrincipal AppUserPrincipal actor,@PathVariable int year,@RequestParam UUID requestKey,
                           @RequestParam int expected,@RequestParam String fingerprint,Model model,RedirectAttributes flash) {
        try {
            years.transfer(actor,year,expected,requestKey,fingerprint);
        } catch (IllegalArgumentException failure) {
            model.addAttribute("yearError",failure.getMessage());
            return details(actor,year,0,model);
        }
        return saved(year,flash);
    }

    @PostMapping("/{year}/evidence")
    public String evidence(@AuthenticationPrincipal AppUserPrincipal actor,@PathVariable int year,@RequestParam UUID requestKey,
                           @RequestParam int expected,@RequestParam String branch,@RequestParam long bankPostings,
                           @RequestParam(defaultValue="false") boolean confirmed,@RequestParam String reference,
                           @RequestParam(required=false) MultipartFile document,Model model,RedirectAttributes flash) throws IOException {
        try {
            if (document!=null && document.getSize()>5242880) throw new IllegalArgumentException("financialYear.error.document");
            years.evidence(actor,year,new Evidence(requestKey,expected,branch,bankPostings,confirmed,reference,
                document==null || document.isEmpty()?null:document.getBytes()));
        } catch (IllegalArgumentException failure) {
            model.addAttribute("yearError",failure.getMessage());
            model.addAttribute("input",new Evidence(requestKey,expected,branch,bankPostings,confirmed,reference,null));
            return details(actor,year,0,model);
        }
        return saved(year,flash);
    }

    private static void common(Model model,int page) {
        model.addAttribute("page",page);
        model.addAttribute("requestKey",UUID.randomUUID());
    }

    private static String saved(int year,RedirectAttributes flash) {
        flash.addFlashAttribute("successMessageCode","financialYear.saved");
        return "redirect:"+ROOT+"/"+year;
    }
}
