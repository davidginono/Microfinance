package com.sacco.mvp.staffoffice.controller;

import com.sacco.mvp.accounting.loans.service.LoanGroupApprovalService;
import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.staffoffice.dto.OfficeWork.ReviewFilter;
import com.sacco.mvp.staffoffice.service.StaffOfficeService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.MessageSource;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import jakarta.servlet.http.HttpServletResponse;
import java.time.LocalDate;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.springframework.web.server.ResponseStatusException;

@Controller @RequiredArgsConstructor
@RequestMapping("/staff/offices")
public class StaffOfficeController {
    private final StaffOfficeService offices;
    private final LoanGroupApprovalService reviews;
    private final MessageSource messages;

    @GetMapping("/loan-review-archive")
    public String archive(@AuthenticationPrincipal AppUserPrincipal actor,
                          @RequestParam(defaultValue="") String search,
                          @RequestParam(defaultValue="newest") String sort,
                          @RequestParam(defaultValue="0") int page, Model model, HttpServletResponse response) {
        response.setHeader("Cache-Control","no-store");
        try {
            model.addAttribute("archive",reviews.archive(actor,search,sort,page));
        } catch(IllegalArgumentException invalid) {
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST,null,invalid);
        }
        model.addAttribute("search",search);
        model.addAttribute("sort",sort);
        return "staff/loan-review-archive";
    }

    @GetMapping("/{office}/dashboard")
    public String formerDashboard(@AuthenticationPrincipal AppUserPrincipal actor,@PathVariable String office,HttpServletResponse response) {
        response.setHeader("Cache-Control","no-store");
        offices.requireOffice(actor,office);
        return "redirect:/staff/dashboard";
    }
    @GetMapping("/{office}/queue")
    public String queue(@AuthenticationPrincipal AppUserPrincipal actor,@PathVariable String office,
            @RequestParam(defaultValue="") String search,
            @RequestParam(defaultValue="") String product,
            @RequestParam(defaultValue="") String recorder,
            @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue="") String sort,@RequestParam(defaultValue="0") int page,Model model,HttpServletResponse response) {
        response.setHeader("Cache-Control","no-store");
        try {
            var filter=new ReviewFilter(product,from,to,recorder);
            model.addAttribute("officeView",offices.queue(actor,office,search,sort,page,filter));
            model.addAttribute("filter",filter);
        } catch(IllegalArgumentException invalid) {throw new ResponseStatusException(HttpStatus.BAD_REQUEST,null,invalid);}
        model.addAttribute("search",search);model.addAttribute("sort",sort.isBlank()?"number":sort);
        return "staff/office";
    }

    @GetMapping("/{office}/queue/{loan}/preview")
    public String preview(@AuthenticationPrincipal AppUserPrincipal actor,@PathVariable String office,@PathVariable UUID loan,
                          @RequestParam(required=false) String decision,Model model,HttpServletResponse response) {
        response.setHeader("Cache-Control","no-store");
        try {
            var preview=offices.reviewPreview(actor,office,loan,decision);
            model.addAttribute("preview",preview);
            model.addAttribute("reviewOffice",office);
        } catch(IllegalArgumentException changed) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,null,changed);
        }
        if(decision==null)return "staff/loan-review-preview";
        model.addAttribute("commandKey",UUID.randomUUID());
        return "staff/loan-review-confirmation";
    }

    @GetMapping("/{office}/queue/{loan}/attachments/{file}")
    public ResponseEntity<byte[]> reviewAttachment(@AuthenticationPrincipal AppUserPrincipal actor,@PathVariable String office,
                                                  @PathVariable UUID loan,@PathVariable String file) {
        var document=offices.reviewAttachment(actor,office,loan,file);
        var disposition=org.springframework.http.ContentDisposition.attachment()
            .filename(document.getOriginalName(),java.nio.charset.StandardCharsets.UTF_8).build();
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore())
            .contentType(org.springframework.http.MediaType.parseMediaType(document.getContentType()))
            .header("Content-Disposition",disposition.toString()).header("X-Content-Type-Options","nosniff").body(document.getContent());
    }

    public record DecisionResult(String message) {}

    @com.sacco.mvp.submissions.controller.SubmissionTracking.AcceptedJson
    @PostMapping("/{office}/queue/{loan}/decide")
    @ResponseBody
    public ResponseEntity<DecisionResult> decide(@AuthenticationPrincipal AppUserPrincipal actor,@PathVariable String office,
            @PathVariable UUID loan,@RequestParam UUID request,@RequestParam int step,@RequestParam UUID key,
            @RequestParam String decision,@RequestParam String reason,Locale locale,HttpServletResponse response) {
        response.setHeader("Cache-Control","no-store");
        try {
            String state=offices.decide(actor,office,loan,request,step,key,decision,reason);
            String code=switch(state) {
                case "READY_FOR_DISBURSEMENT" -> "loanGroups.ready";
                case "RECORDED" -> "loanGroups.RETURN";
                case "REJECTED" -> "office.reviewRejected";
                default -> "office.reviewRecorded";
            };
            return ResponseEntity.ok(new DecisionResult(messages.getMessage(code,null,locale)));
        } catch(IllegalArgumentException invalid) {
            String code=java.util.Objects.toString(invalid.getMessage(),"");
            boolean stale=Set.of("loanGroups.error.changed","loanGroups.error.state","loanGroups.error.independent",
                "loanGroups.error.retired","loanGroups.error.retry").contains(code);
            String message=messages.getMessage(code,null,messages.getMessage("office.reviewSaveError",null,locale),locale);
            return ResponseEntity.status(stale?HttpStatus.CONFLICT:HttpStatus.BAD_REQUEST).body(new DecisionResult(message));
        }
    }
}
