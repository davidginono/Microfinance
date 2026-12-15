package com.sacco.mvp.accounting.controller;

import com.sacco.mvp.accounting.dto.VoucherDtos.*;
import com.sacco.mvp.accounting.dto.VoucherDtos.Mapping;
import com.sacco.mvp.accounting.approval.service.VoucherApprovalGate;
import com.sacco.mvp.accounting.service.VoucherService;
import com.sacco.mvp.accounting.service.VoucherPdfService;
import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.service.ApplicationClock;
import com.sacco.mvp.service.SaccoLogoStorageService;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import java.time.LocalDate;
import java.util.*;

@Controller @RequiredArgsConstructor
@RequestMapping("/finance/vouchers/{kind}")
public class VoucherController {
    private final VoucherService vouchers;
    private final VoucherPdfService pdf;
    private final ApplicationClock clock;
    private final SaccoLogoStorageService logos;
    private final com.sacco.mvp.accounting.service.LoanReceiptService loanReceipts;
    private final com.sacco.mvp.accounting.service.LoanReceiptPdfService loanPdf;
    private final VoucherApprovalGate approvalGate;
    private final com.sacco.mvp.accounting.approval.service.VoucherWorkflowService approvalWorkflows;
    private final com.sacco.mvp.accounting.pettycash.service.PettyCashService pettyCash;
    @ExceptionHandler({Invalid.class, org.springframework.beans.InvalidPropertyException.class})
    public ResponseEntity<String> invalidRequest(RuntimeException invalid){return ResponseEntity.badRequest().cacheControl(CacheControl.noStore()).body("Invalid voucher request");}
    public static Type type(String kind){return switch(kind){case "receipts"->Type.RECEIPT;case "payments"->Type.PAYMENT;case "journals"->Type.JOURNAL;default->throw new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND);};}
    @InitBinder("voucherForm") void binder(WebDataBinder binder){
        binder.setAutoGrowCollectionLimit(50);
        binder.setAllowedFields("equity","equityMovement","equityChoice","equityReason","pettyCash","requestKey","effectiveDate","party","description","evidence","moneyAccountId","activityId","activityIds","receiptPurpose","loanPayer","clientId","interestAccountId","payoffRefundId","rows[*].loanId","rows[*].transactionId","rows[*].templateKey","rows[*].component","rows[*].description","rows[*].amount","rows[*].debitAccountId","rows[*].creditAccountId","rows[*].entries[*].side","rows[*].entries[*].accountId","rows[*].entries[*].amount");
    }
    @GetMapping
    public String list(@PathVariable String kind,@AuthenticationPrincipal AppUserPrincipal actor,
                       @RequestParam(defaultValue="") String search,@RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate from,
                       @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate through,@RequestParam(defaultValue="") String state,
                       @RequestParam(defaultValue="newest") String sort,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="30") int size,Model model){
        vouchers.authorize(actor,type(kind),"VIEW");var filter=new Filter(search,from,through,state,sort,page,size);context(kind,model);model.addAttribute("filter",filter);model.addAttribute("tablePageSize",size);
        model.addAttribute("batchEnabled",approvalWorkflows.batchAvailable(actor,type(kind)));model.addAttribute("batchRequestKey",UUID.randomUUID());
        model.addAttribute("vouchers",type(kind)==Type.RECEIPT?loanReceipts.list(actor,filter):vouchers.list(actor,type(kind),filter));return "accounting/vouchers/register";
    }
    @GetMapping("/new")
    public String create(@PathVariable String kind,@AuthenticationPrincipal AppUserPrincipal actor,@RequestParam(defaultValue="OTHER") String purpose,@RequestParam(required=false) UUID loanId,@RequestParam(required=false) UUID payoffRefundId,@RequestParam(defaultValue="false") boolean pettyCash,Model model){
        vouchers.authorize(actor,type(kind),"CREATE");var f=new Form();f.setEffectiveDate(clock.today());
        if(!Set.of("OTHER","LOAN_REPAYMENT").contains(purpose) || (type(kind)!=Type.RECEIPT && !"OTHER".equals(purpose)))throw new Invalid("","request");
        f.setReceiptPurpose(purpose);if(loanId!=null){if(!"LOAN_REPAYMENT".equals(purpose))throw new Invalid("","request");loanReceipts.prefill(actor,f,loanId);}
        if (payoffRefundId!=null) {
            if (type(kind)!=Type.PAYMENT || pettyCash || loanId!=null) throw new Invalid("","request");
            vouchers.prefillPayoffRefund(actor,f,payoffRefundId);
            model.addAttribute("voucherForm",f);
            return refundForm(actor,model);
        }
        if(pettyCash){
            if(type(kind)!=Type.PAYMENT)throw new Invalid("","request");
            var fund=this.pettyCash.expenseFund(actor);f.setPettyCash(true);f.setMoneyAccountId(fund.accountId());
            var debit=new EntryForm();debit.setSide("DEBIT");var credit=new EntryForm();credit.setSide("CREDIT");credit.setAccountId(fund.accountId());
            f.getRows().getFirst().setEntries(new ArrayList<>(List.of(debit,credit)));
        }
        model.addAttribute("voucherForm",f);model.addAttribute("newVoucherForm",!pettyCash);formContext(kind,actor,f,model);return "accounting/vouchers/form";
    }
    @PostMapping("/number") @ResponseBody
    public ResponseEntity<NumberReservation> number(@PathVariable String kind,@AuthenticationPrincipal AppUserPrincipal actor,
            @RequestParam UUID requestKey,@RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate effectiveDate){
        if (type(kind) == Type.RECEIPT) return ResponseEntity.notFound().build();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(vouchers.reserveNumber(actor,type(kind),effectiveDate,requestKey));
    }
    @com.sacco.mvp.submissions.controller.SubmissionTracking.SuccessfulRedirect
    @PostMapping
    public String post(@PathVariable String kind,@AuthenticationPrincipal AppUserPrincipal actor,@ModelAttribute("voucherForm") Form form,
                       BindingResult errors,@RequestParam(defaultValue="post") String action,Model model,RedirectAttributes flash,HttpServletResponse response){
        vouchers.authorize(actor,type(kind),"CREATE");context(kind,model);boolean loan=type(kind)==Type.RECEIPT && "LOAN_REPAYMENT".equals(form.getReceiptPurpose());
        if(!errors.hasErrors())try{
            if("preview".equals(action)){if(loan)model.addAttribute("loanPreview",loanReceipts.preview(actor,form));else model.addAttribute("preview",vouchers.preview(actor,type(kind),form));if(form.getPayoffRefundId()!=null && type(kind)==Type.PAYMENT)return refundForm(actor,model);formContext(kind,actor,form,model);return "accounting/vouchers/form";}
            boolean draft="draft".equals(action);
            if(!draft && !"post".equals(action) && !"send".equals(action))throw new Invalid("","request");
            if(!loan && approvalGate.required(actor,type(kind))){
                try{
                    if(draft)return "redirect:/finance/approval/"+approvalWorkflows.capture(actor,type(kind),form,false);
                    var result=approvalWorkflows.captureForApproval(actor,type(kind),form);
                    if(result.sentForApproval())flash.addFlashAttribute("successMessageCode","approval.sentForApproval");
                    return "redirect:/finance/approval/"+result.workflowId();
                }catch(com.sacco.mvp.security.MissingPermissionException missing){
                    throw missing;
                }catch(AccessDeniedException denied){
                    response.setStatus(HttpStatus.FORBIDDEN.value());
                    errors.reject(draft?"approval.error.draftDenied":"approval.error.sendDenied");
                    model.addAttribute("deniedApprovalAction",draft?"draft":"send");
                }
            }else{
                if("send".equals(action))throw new com.sacco.mvp.accounting.approval.dto.VoucherWorkflowDtos.Invalid("configuration");
                if(draft)throw new Invalid("","request");
                if(loan)loanReceipts.post(actor,form);else vouchers.post(actor,type(kind),form);
                flash.addFlashAttribute("successMessageCode","voucher.posted");return "redirect:/finance/vouchers/"+kind;
            }
        }catch(Invalid invalid){if(invalid.field().isEmpty())errors.reject(invalid.getMessage());else errors.rejectValue(invalid.field(),invalid.getMessage());}
         catch(DataIntegrityViolationException duplicate){errors.reject("voucher.error.duplicate");}
         catch(IllegalArgumentException invalid){errors.reject(accountingError(invalid));}
        if(form.getPayoffRefundId()!=null && type(kind)==Type.PAYMENT)return refundForm(actor,model);
        formContext(kind,actor,form,model);return "accounting/vouchers/form";
    }
    private String refundForm(AppUserPrincipal actor,Model model) {
        context("payments",model);
        model.addAttribute("moneyAccounts",vouchers.accounts(actor,Type.PAYMENT,"",0,"MONEY"));
        return "accounting/vouchers/payoff-refund";
    }
    @com.sacco.mvp.submissions.controller.SubmissionTracking.SuccessfulRedirect
    @PostMapping("/batches") public String batch(@PathVariable String kind,@AuthenticationPrincipal AppUserPrincipal actor,@RequestParam UUID requestKey){
        var id=approvalWorkflows.batch(actor,type(kind),requestKey);var details=approvalWorkflows.details(actor,id);
        return "redirect:/finance/approval/"+id+"/vouchers/"+details.items().getFirst().id();
    }
    @GetMapping("/{id}")
    public String details(@PathVariable String kind,@PathVariable UUID id,@AuthenticationPrincipal AppUserPrincipal actor,Model model){
        context(kind,model);if(type(kind)==Type.RECEIPT){var loan=loanReceipts.find(actor,id);if(loan.isPresent()){loanDetails(actor,loan.get(),model);return "accounting/vouchers/loan-details";}}
        model.addAttribute("voucher",vouchers.view(actor,type(kind),id));model.addAttribute("reverseKey",UUID.randomUUID());model.addAttribute("today",clock.today());return "accounting/vouchers/details";
    }
    @com.sacco.mvp.submissions.controller.SubmissionTracking.SuccessfulRedirect
    @PostMapping("/{id}/reverse")
    public String reverse(@PathVariable String kind,@PathVariable UUID id,@AuthenticationPrincipal AppUserPrincipal actor,@RequestParam UUID requestKey,
                          @RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate effectiveDate,@RequestParam String reason,Model model){
        var loan=type(kind)==Type.RECEIPT?loanReceipts.find(actor,id):Optional.<LoanReceipt>empty();
        try{return "redirect:/finance/vouchers/"+kind+"/"+(loan.isPresent()?loanReceipts.reverse(actor,id,requestKey,effectiveDate,reason).header().id():vouchers.reverse(actor,type(kind),id,requestKey,effectiveDate,reason).id());}
        catch(Invalid invalid){model.addAttribute("reverseError",invalid.getMessage());}
        catch(DataIntegrityViolationException duplicate){model.addAttribute("reverseError","voucher.error.duplicate");}
        catch(IllegalArgumentException invalid){model.addAttribute("reverseError",accountingError(invalid));}
        if(loan.isPresent()){context(kind,model);loanDetails(actor,loanReceipts.find(actor,id).orElse(loan.get()),model);model.addAttribute("reverseKey",requestKey);model.addAttribute("today",effectiveDate);model.addAttribute("reason",reason);return "accounting/vouchers/loan-details";}
        context(kind,model);model.addAttribute("voucher",vouchers.view(actor,type(kind),id));model.addAttribute("reverseKey",requestKey);model.addAttribute("today",effectiveDate);model.addAttribute("reason",reason);return "accounting/vouchers/details";
    }
    @GetMapping("/{id}/pdf")
    public ResponseEntity<byte[]> pdf(@PathVariable String kind,@PathVariable UUID id,@RequestParam(defaultValue="false") boolean inline,
                                     @RequestParam(defaultValue="A4") PaperSize paperSize,
                                     @AuthenticationPrincipal AppUserPrincipal actor,Locale locale){
        Type voucherType=type(kind);
        LoanReceipt loan=null;
        Voucher voucher;
        if(voucherType==Type.RECEIPT && loanReceipts.find(actor,id).isPresent()){
            loan=loanReceipts.export(actor,id);
            vouchers.authorize(actor,Type.RECEIPT,"VIEW");
            voucher=loan.header();
        }else voucher=vouchers.export(actor,voucherType,id);
        byte[] result;
        if(paperSize==PaperSize.A4){
            byte[] logo=logos.hasLogo(actor.getSaccoId())?logos.load(actor.getSaccoId()).content():null;
            result=loan==null?pdf.render(voucher,locale,logo).bytes():loanPdf.render(loan,locale,logo);
        }else result=pdf.renderThermal(voucher,loan,locale,paperSize);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_PDF)
            .header(HttpHeaders.CONTENT_DISPOSITION,(inline?"inline":"attachment")+"; filename="+paperSize.filename(voucher.number())).header("X-Content-Type-Options","nosniff").body(result);
    }
    @GetMapping("/{id}/print")
    public ResponseEntity<byte[]> print(@PathVariable String kind,@PathVariable UUID id,@RequestParam(defaultValue="A4") PaperSize paperSize,
                                        @AuthenticationPrincipal AppUserPrincipal actor,Locale locale){return pdf(kind,id,true,paperSize,actor,locale);}
    @GetMapping("/accounts") @ResponseBody
    public List<Account> accounts(@PathVariable String kind,@AuthenticationPrincipal AppUserPrincipal actor,@RequestParam(defaultValue="") String search,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="") String purpose){return vouchers.accounts(actor,type(kind),search,page,purpose);}
    @GetMapping("/transactions") @ResponseBody
    public List<Mapping> transactions(@PathVariable String kind,@AuthenticationPrincipal AppUserPrincipal actor,
            @RequestParam(required=false) UUID activityId,@RequestParam(required=false) List<UUID> activityIds,
            @RequestParam(defaultValue="") String search,@RequestParam(defaultValue="0") int page){
        if(activityIds==null)return vouchers.mappings(actor,type(kind),activityId,search,page);
        if(activityId!=null)throw new Invalid("activityIds","activities");
        return vouchers.mappingsForActivities(actor,type(kind),activityIds,search,page);
    }
    @GetMapping("/activities") @ResponseBody
    public List<Activity> activities(@PathVariable String kind,@AuthenticationPrincipal AppUserPrincipal actor,
        @RequestParam(defaultValue="") String search,@RequestParam(defaultValue="0") int page,
        @RequestParam(required=false) List<UUID> excludeActivityIds) {
        return vouchers.activities(actor,type(kind),search,page,excludeActivityIds==null?List.of():excludeActivityIds);
    }
    @GetMapping("/clients") @ResponseBody
    public List<Client> clients(@PathVariable String kind,@AuthenticationPrincipal AppUserPrincipal actor,@RequestParam(defaultValue="") String search,@RequestParam(defaultValue="0") int page){return vouchers.clients(actor,type(kind),search,page);}
    @GetMapping("/loan-choices/{category}") @ResponseBody
    public List<com.sacco.mvp.accounting.loans.dto.LoanRecordingDtos.Choice> loanChoices(@PathVariable String kind,@PathVariable String category,@AuthenticationPrincipal AppUserPrincipal actor,@RequestParam(required=false) UUID clientId,@RequestParam(defaultValue="") String search,@RequestParam(defaultValue="0") int page){if(type(kind)!=Type.RECEIPT)throw new Invalid("","request");return loanReceipts.choices(actor,category,clientId,search,page);}
    private void formContext(String kind,AppUserPrincipal actor,Form form,Model model){
        Type type=type(kind);
        if(form.isPettyCash()&&type==Type.PAYMENT&&form.getMoneyAccountId()==null)form.setMoneyAccountId(pettyCash.expenseFund(actor).accountId());
        context(kind,model);
        model.addAttribute("equityOptions",vouchers.equityOptions(actor,type,form));
        model.addAttribute("maxVoucherActivities",com.sacco.mvp.accounting.dto.VoucherDtos.MAX_ACTIVITIES);
        model.addAttribute("voucherActivityIds",form.selectedActivityIds().stream().limit(com.sacco.mvp.accounting.dto.VoucherDtos.MAX_ACTIVITIES).toList());
        model.addAttribute("voucherActivities",vouchers.selectedActivities(actor,type,form));
        model.addAttribute("voucherMappings",vouchers.selectedMappings(actor,type,form));
        boolean repayment="LOAN_REPAYMENT".equals(form.getReceiptPurpose());
        boolean approvalRequired=approvalGate.required(actor,type);
        Object deniedApprovalAction=model.getAttribute("deniedApprovalAction");
        boolean canSaveApprovalDraft=approvalRequired&&!"draft".equals(deniedApprovalAction)&&VoucherApprovalGate.canCaptureDraft(actor,type);
        model.addAttribute("approvalRequired",approvalRequired);
        model.addAttribute("canSaveApprovalDraft",canSaveApprovalDraft);
        model.addAttribute("canSendForApproval",approvalRequired&&!"send".equals(deniedApprovalAction)&&VoucherApprovalGate.canSendIndividual(actor,type));
        model.addAttribute("selectedAccounts",vouchers.selectedAccounts(actor,type,form));
        if(!repayment)model.addAttribute("voucherClient",vouchers.selectedClient(actor,type,form.getClientId()).orElse(null));
        if(type==Type.RECEIPT){
            model.addAttribute("canLoanReceipt",loanReceipts.available(actor,"POST")&&loanReceipts.available(actor,"VIEW"));
            if(repayment){
                model.addAttribute("repaymentPolicy",loanReceipts.defaults(actor,form));
                var selected=loanReceipts.selected(actor,form);
                model.addAttribute("loanLabels",selected.labels());
                model.addAttribute("loanPayerRequired",selected.payerRequired());
            }
        }
    }
    private void loanDetails(AppUserPrincipal actor,LoanReceipt receipt,Model model){model.addAttribute("receipt",receipt);model.addAttribute("voucher",receipt.header());model.addAttribute("canReverseLoanReceipt",!receipt.header().postedBy().equals(actor.getMemberId()) && loanReceipts.canReverse(actor,receipt));model.addAttribute("reverseKey",UUID.randomUUID());model.addAttribute("today",clock.today());}
    private String accountingError(IllegalArgumentException ex){return ex.getMessage()!=null && (ex.getMessage().startsWith("fs.error.") || ex.getMessage().startsWith("approval.error.") || ex.getMessage().startsWith("recording.error.") || ex.getMessage().startsWith("repayment.error.") || ex.getMessage().startsWith("voucher.error.") || ex.getMessage().startsWith("charges.error.") || ex.getMessage().startsWith("prepayment.error.") || ex.getMessage().startsWith("group.error.") || ex.getMessage().startsWith("asset.error."))?ex.getMessage():"voucher.error.request";}
    private void context(String kind,Model model){model.addAttribute("equityTypes",com.sacco.mvp.accounting.dto.VoucherDtos.equityTypes(type(kind)));model.addAttribute("voucherType",type(kind).name());model.addAttribute("voucherKind",kind);model.addAttribute("base","/finance/vouchers/"+kind);model.addAttribute("viewClaim",type(kind)==Type.JOURNAL?"ACCOUNTING_JOURNALS_VIEW":"ACCOUNTING_BUSINESS_VIEW");model.addAttribute("createClaim",type(kind)==Type.JOURNAL?"ACCOUNTING_JOURNALS_CREATE":"ACCOUNTING_BUSINESS_CREATE");model.addAttribute("reverseClaim",type(kind)==Type.JOURNAL?"ACCOUNTING_JOURNALS_REVERSE":"ACCOUNTING_BUSINESS_REVERSE");}
}
