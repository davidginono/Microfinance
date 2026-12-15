package com.sacco.mvp.accounting.batch.controller;

import com.sacco.mvp.accounting.batch.dto.ReceiptBatchDtos.*;
import com.sacco.mvp.accounting.batch.service.*;
import com.sacco.mvp.accounting.loans.dto.LoanRecordingDtos.Choice;
import com.sacco.mvp.accounting.loans.service.LoanRecordingService;
import com.sacco.mvp.accounting.repayment.dto.RepaymentPolicyDtos.*;
import com.sacco.mvp.accounting.repayment.service.RepaymentPolicyService;
import com.sacco.mvp.accounting.service.LoanReceiptService;
import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.service.ApplicationClock;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.context.MessageSource;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import java.util.*;

@Controller @RequiredArgsConstructor @RequestMapping("/finance/batches/receipts")
@PreAuthorize("@access.requirePermissions(principal, 'ACCOUNTING_BUSINESS_VIEW', 'LOAN_RECORDING_VIEW')")
@com.sacco.mvp.submissions.controller.SubmissionTracking.AcceptedJson
public class ReceiptBatchController {
    private final ReceiptBatchService batches;
    private final LoanReceiptService receipts;
    private final LoanRecordingService loans;
    private final RepaymentPolicyService policies;
    private final ApplicationClock clock;
    private final MessageSource messages;
    @ModelAttribute void cache(HttpServletResponse response){response.setHeader("Cache-Control","no-store");}
    @GetMapping
    public String register(@AuthenticationPrincipal AppUserPrincipal a, @RequestParam(defaultValue="") String search,
                           @RequestParam(defaultValue="0") int page, Model m) {
        m.addAttribute("batches", batches.list(a, search, page));
        m.addAttribute("search", search);
        m.addAttribute("createRequestKey", UUID.randomUUID());
        return "accounting/batches/register";
    }

    @PostMapping
    @PreAuthorize("@access.requirePermissions(principal, 'ACCOUNTING_BUSINESS_VIEW', 'LOAN_RECORDING_VIEW', "
    + "'ACCOUNTING_BUSINESS_CREATE', 'LOAN_RECORDING_POST')")
    public String create(@AuthenticationPrincipal AppUserPrincipal a, @RequestParam UUID requestKey, RedirectAttributes flash) {
        UUID id = batches.create(a, requestKey);
        flash.addFlashAttribute("successMessageCode", "batch.createSuccess");
        return "redirect:/finance/batches/receipts/" + id;
    }
    @PostMapping("/{id}/delete")
    @PreAuthorize("@access.requirePermissions(principal, 'ACCOUNTING_BUSINESS_VIEW', 'LOAN_RECORDING_VIEW', "
    + "'ACCOUNTING_BUSINESS_CREATE', 'LOAN_RECORDING_POST')")
    public String deleteDraft(@AuthenticationPrincipal AppUserPrincipal actor, @PathVariable UUID id,
                              @RequestParam int version, @RequestParam(defaultValue="") String search,
                              RedirectAttributes flash, Locale locale) {
        try {
            batches.deleteDraft(actor, id, version);
            flash.addFlashAttribute("successMessageCode", "batch.deleteSuccess");
        } catch (IllegalArgumentException failure) {
            String key = "batch.error.stale".equals(failure.getMessage()) ? "batch.error.stale" : "batch.error.deleteDraft";
            flash.addFlashAttribute("error", messages.getMessage(key, null, locale));
        }
        if (!search.isBlank() && search.length() <= 100) flash.addAttribute("search", search);
        return "redirect:/finance/batches/receipts";
    }
    @GetMapping("/{id}") public String editor(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable UUID id,Model m){m.addAttribute("summary",batches.get(a,id));m.addAttribute("payrollLinked",batches.payrollLinked(a,id));m.addAttribute("today",clock.today());return "accounting/batches/editor";}
    @GetMapping("/{id}/posted")
    public String posted(@AuthenticationPrincipal AppUserPrincipal actor,@PathVariable UUID id,RedirectAttributes flash){
        var summary = batches.get(actor,id);
        if ("COMPLETED".equals(summary.batch().state()) && actor.getMemberId().equals(summary.batch().owner()))
            flash.addFlashAttribute("successMessageCode","batch.postSuccess");
        return "redirect:/finance/batches/receipts/"+id;
    }
    @GetMapping("/{id}/summary") @ResponseBody public Summary summary(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable UUID id){return batches.get(a,id);}
    @GetMapping("/{id}/items") @ResponseBody public Page<Item> items(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable UUID id,@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="")String state,Locale locale){var result=batches.items(a,id,page,state);return new Page<>(result.rows().stream().map(i->i.withFailureMessage(i.failureKey()==null?"":messages.getMessage(i.failureKey(),null,messages.getMessage("batch.error.failed",null,locale),locale))).toList(),result.page(),result.hasNext());}
    @PutMapping("/{id}/items/{item}") @ResponseBody public Item save(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable UUID id,@PathVariable UUID item,@RequestBody SaveItem form){return batches.save(a,id,item,form);}
    @DeleteMapping("/{id}/items/{item}") @ResponseBody public Map<String,Boolean> delete(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable UUID id,@PathVariable UUID item,@RequestParam int version){batches.delete(a,id,item,version);return Map.of("deleted",true);}
    @PostMapping("/{id}/items/{item}/estimate") @ResponseBody public Plan estimate(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable UUID id,@PathVariable UUID item){return batches.estimate(a,id,item);}
    @PostMapping("/{id}/items/{item}/link-accounts") @ResponseBody public Item linkAccounts(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable UUID id,@PathVariable UUID item,@RequestBody LinkAccounts request){return batches.linkAccounts(a,id,item,request);}
    @PostMapping("/{id}/validate") @ResponseBody public Summary validate(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable UUID id,@RequestParam int version){batches.start(a,id,version,false);return batches.get(a,id);}
    @PostMapping("/{id}/post") @ResponseBody public Summary post(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable UUID id,@RequestParam int version){batches.start(a,id,version,true);return batches.get(a,id);}
    @PostMapping("/{id}/stop") @ResponseBody public Summary stop(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable UUID id){batches.cancel(a,id);return batches.get(a,id);}
    @GetMapping("/choices/{category}") @ResponseBody public List<Choice> choices(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable String category,@RequestParam(required=false)UUID clientId,@RequestParam(defaultValue="")String search,@RequestParam(defaultValue="0")int page){batches.authorize(a,true);return switch(category){case "clients","loans","interest"->receipts.choices(a,category,clientId,search,page);case "money"->loans.choices(a,"money",search,page);default->throw new IllegalArgumentException("batch.error.input");};}
    @GetMapping("/loan-context") @ResponseBody public List<Balances> loanContext(@AuthenticationPrincipal AppUserPrincipal a,@RequestParam UUID loanId,@RequestParam java.time.LocalDate date){return batches.balances(a,loanId,date);}
    @GetMapping("/effective-policy") @ResponseBody public Policy effectivePolicy(@AuthenticationPrincipal AppUserPrincipal a,@RequestParam java.time.LocalDate date){batches.authorize(a,true);return policies.effective(a,date,false);}
    @ExceptionHandler(IllegalArgumentException.class) @ResponseBody
    public ResponseEntity<Map<String,String>> invalid(IllegalArgumentException failure,Locale locale){String key=ReceiptBatchWorkerService.safeError(failure);return ResponseEntity.badRequest().body(Map.of("code",key,"message",messages.getMessage(key,null,messages.getMessage("batch.error.failed",null,locale),locale)));}
}
