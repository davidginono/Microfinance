package com.sacco.mvp.accounting.loans.controller;

import com.sacco.mvp.accounting.loans.dto.LoanRecordingDtos.*;
import com.sacco.mvp.accounting.loans.service.LoanRecordingService;
import com.sacco.mvp.security.AppUserPrincipal;
import java.time.LocalDate;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.context.MessageSource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MultipartHttpServletRequest;

@RestController
@RequestMapping("/disbursement/batches")
@PreAuthorize("@access.hasDisbursementAreaIdentity(principal) and @access.requirePermissions(principal, 'DISBURSEMENT_QUEUE_DISBURSE')")
@RequiredArgsConstructor
public class DisbursementBatchController {
    private final LoanRecordingService service;
    private final MessageSource messages;

    @GetMapping("/accounts")
    public List<Choice> accounts(@AuthenticationPrincipal AppUserPrincipal actor,@RequestParam(defaultValue="") String search,
                                @RequestParam(defaultValue="0") int page) {
        return service.batchAccounts(actor,search,page);
    }

    @PostMapping("/preview")
    public Map<String,Object> preview(@AuthenticationPrincipal AppUserPrincipal actor,@RequestParam List<UUID> selected,
            @RequestParam UUID account,@RequestParam(defaultValue="") String reference,Locale locale) {
        var preview=service.previewFunding(actor,selected,account,reference);
        var issues=new LinkedHashMap<UUID,String>();
        preview.rows().forEach(row->{if(row.issue()!=null)issues.put(row.loan(),label(row.issue(),locale));});
        return Map.of("quote",preview,"issues",issues);
    }

    @com.sacco.mvp.submissions.controller.SubmissionTracking.AcceptedJson
    @PostMapping
    public Map<String,Object> confirm(@AuthenticationPrincipal AppUserPrincipal actor, @RequestParam UUID key,
            @RequestParam List<UUID> selected,@RequestParam UUID account,@RequestParam(defaultValue="") String reference,
            @RequestParam String fingerprint,MultipartHttpServletRequest request) {
        var proof=new HashMap<UUID,List<MultipartFile>>();
        for(UUID id:selected){
            var files=request.getFiles("proof-"+id);
            if(!files.isEmpty())proof.put(id,files);
        }
        UUID batch=service.confirmFunding(actor,key,selected,account,reference,fingerprint,proof);
        var vouchers=service.batchVouchers(actor,batch);
        var firstVoucher=vouchers.isEmpty()?null:vouchers.getFirst().number();
        return Map.of("reference",FundingBatch.reference(batch,firstVoucher),"vouchers",vouchers);
    }

    @com.sacco.mvp.submissions.controller.SubmissionTracking.AcceptedJson
    @PostMapping("/fees")
    @PreAuthorize("@access.requireDisbursementArea(principal)")
    public Map<String,Object> fee(@AuthenticationPrincipal AppUserPrincipal actor,@RequestParam UUID loan,
            @RequestParam String fee,@RequestParam UUID key,@RequestParam UUID account,@RequestParam String reference,
            @RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate feeDate) {
        var posting=service.postUpfrontFee(actor,loan,fee,key,account,reference,feeDate);
        return Map.of("posting",posting.id(),"reference",posting.reference());
    }

    @com.sacco.mvp.submissions.controller.SubmissionTracking.AcceptedJson
    @PostMapping("/returns")
    public Map<String,Object> returnLoan(@AuthenticationPrincipal AppUserPrincipal actor,@RequestParam UUID loan,
            @RequestParam String returnReason) {
        service.returnFunding(actor,loan,returnReason);
        return Map.of("returned",true);
    }

    @ExceptionHandler({IllegalArgumentException.class,DataIntegrityViolationException.class})
    public ResponseEntity<Map<String,String>> invalid(Exception error,Locale locale) {
        return ResponseEntity.badRequest().body(Map.of("error",label(error.getMessage(),locale)));
    }

    private String label(String key,Locale locale) {
        String fallback=messages.getMessage("recording.error.batchBlocked",null,locale);
        return key!=null && key.matches("[A-Za-z][A-Za-z.]{1,100}")?messages.getMessage(key,null,fallback,locale):fallback;
    }
}
