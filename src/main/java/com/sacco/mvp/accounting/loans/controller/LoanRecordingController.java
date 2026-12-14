package com.sacco.mvp.accounting.loans.controller;

import com.sacco.mvp.accounting.loans.dto.LoanRecordingDtos.*;
import com.sacco.mvp.accounting.loans.service.*;
import com.sacco.mvp.accounting.loans.service.LoanRecordingPdfService.*;
import com.sacco.mvp.grouplending.service.SimpleGroupLoanService;
import com.sacco.mvp.domain.GroupLoanModel;
import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.service.ApplicationClock;
import com.sacco.mvp.service.SaccoLogoStorageService;
import com.sacco.mvp.accounting.reports.VoucherPdfDocument;
import com.sacco.mvp.accounting.reports.LoanAmortizationPdfDocument;
import com.sacco.mvp.accounting.reports.VoucherPdfDocument.Field;
import com.sacco.mvp.accounting.service.VoucherPdfService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.MessageSource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

@Controller @RequestMapping("/finance") @RequiredArgsConstructor
public class LoanRecordingController {
    private final SimpleGroupLoanService simpleGroups;
    private final LoanRecordingService service;
    private final LoanGroupApprovalService groupApprovals;
    private final LoanRecordingPdfService pdf;
    private final ApplicationClock clock;
    private final MessageSource messages;
    private final SaccoLogoStorageService logos;
    private final LoanRecordingEvidenceService evidence;
    @ExceptionHandler(IllegalArgumentException.class) @ResponseStatus(HttpStatus.BAD_REQUEST)
    public String invalidRequest(IllegalArgumentException exception,Model model){model.addAttribute("recordingError",error(exception));return "accounting/loans/error";}
    @GetMapping("/loan-records/{id}/interest-terms")
    @PreAuthorize("@access.requirePermissions(principal, 'LOAN_INTEREST_TERMS_UPDATE')")
    public String interestTerms(@AuthenticationPrincipal AppUserPrincipal actor,@PathVariable UUID id,Model model) {
        model.addAttribute("interestTermsLoan",id);
        model.addAttribute("interestTermsDate",service.proposedInterestChange(actor,id).orElse(null));
        if (!model.containsAttribute("interestTermsKey")) model.addAttribute("interestTermsKey",UUID.randomUUID());
        return "repayments/interest-terms";
    }

    @PostMapping("/loan-records/{id}/interest-terms")
    @PreAuthorize("@access.requirePermissions(principal, 'LOAN_INTEREST_TERMS_UPDATE')")
    public String recordInterestTerms(@AuthenticationPrincipal AppUserPrincipal actor,@PathVariable UUID id,
            @RequestParam UUID requestKey,@RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate effectiveDate,
            @RequestParam com.sacco.mvp.domain.EarlyPayoffInterest payoffInterest,@RequestParam String approvalReference,
            @RequestParam org.springframework.web.multipart.MultipartFile signedAmendment,RedirectAttributes flash) {
        try {
            service.recordInterestChange(actor,id,requestKey,effectiveDate,payoffInterest,approvalReference,signedAmendment);
            flash.addFlashAttribute("interestTermsSaved",effectiveDate);
            return "redirect:/finance/loan-records/"+id;
        } catch (IllegalArgumentException | DataIntegrityViolationException e) {
            flash.addFlashAttribute("interestTermsError",error(e));
            flash.addFlashAttribute("interestTermsKey",requestKey);
            flash.addFlashAttribute("interestTermsApproval",approvalReference);
            flash.addFlashAttribute("interestTermsRule",payoffInterest.name());
            return "redirect:/finance/loan-records/"+id+"/interest-terms";
        }
    }
    @InitBinder("recordForm") public void recordBinder(WebDataBinder b){b.setAutoGrowCollectionLimit(50);b.setAllowedFields("officerChange.clientId","officerChange.revision","officerChange.role","officerChange.officerId","officerChange.confirmed","penaltyPolicy","penaltyPdf","penaltyAgreed","penaltyReference","penaltyClause","loanFor","groupApplication.groupId","groupApplication.expectedVersion","groupApplication.signedOn","groupApplication.checked","groupApplication.removeAgreement","expectedGroupLoanModel","groupApplication.members[*].clientId","groupApplication.members[*].principal","groupApplication.members[*].monthlyPrincipalMinimum","monthlyPrincipalMinimum","groupApplication.members[*].files[*]","groupApplication.members[*].details.declarationAccepted","groupApplication.members[*].details.fields[*]","groupApplication.members[*].details.documentNames[*]","groupApplication.members[*].details.documentTypes[*]","groupApplication.members[*].details.requiredAttachmentIds[*]","groupApplication.members[*].details.guarantors[*].fullName","groupApplication.members[*].details.guarantors[*].phone","groupApplication.members[*].details.guarantors[*].relationship","groupApplication.members[*].details.collateral[*].itemName","groupApplication.members[*].details.collateral[*].itemNumber","groupApplication.members[*].details.collateral[*].itemType","groupApplication.members[*].details.collateral[*].phone","applicationId","expectedVersion","applicationDetails.declarationAccepted","applicationDetails.fields[*]","applicationDetails.guarantors[*].fullName","applicationDetails.guarantors[*].clientNumber","applicationDetails.guarantors[*].guaranteeBudget","applicationDetails.guarantors[*].signedAmountCap","applicationDetails.guarantors[*].guaranteeEvidence","applicationDetails.guarantors[*].signedOn","applicationDetails.guarantors[*].relationship","applicationDetails.guarantors[*].business","applicationDetails.guarantors[*].location","applicationDetails.guarantors[*].phone","applicationDetails.collateral[*].itemName","applicationDetails.collateral[*].itemNumber","applicationDetails.collateral[*].itemType","applicationDetails.collateral[*].description","applicationDetails.collateral[*].phone","applicationDetails.documentNames[*]","applicationDetails.documentTypes[*]","applicationDetails.requiredAttachmentIds[*]","requestKey","workflowRevision","clientId","topUpSourceLoanId","topUpAdditionalAmount","productId","applicationDate","principal","months","tenureUnit","tenureValue","loanMode","interestEntry","interestBasis","interestPercent","interestAmount","customFrequency","customMethod","purpose","guarantors","collateral","evidence","customApplicationCharge","customProcessingCharge","insurancePremium","customProcessingPercent","customInsurancePercent","customProcessingBasis","customInsuranceBasis","chargeMethods[*]","correctionOf");}
    @GetMapping({"/loan-records","/loan-disbursements","/loan-repayments"})
    public String register(@AuthenticationPrincipal AppUserPrincipal a,@RequestParam(defaultValue="") String search,
        @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate from,
        @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate through,
        @RequestParam(defaultValue="") String state,@RequestParam(defaultValue="newest") String sort,@RequestParam(defaultValue="0") int page,@RequestParam(required=false) UUID productId,
        jakarta.servlet.http.HttpServletRequest request,Model model){
        String kind=kind(request);var f=new Filter(search,from,through,state,sort,page,null,productId);context(kind,model);model.addAttribute("filter",f);
        if(productId!=null)model.addAttribute("selectedProduct",service.filterProduct(a,productId));
        if(kind.equals("LOAN")){var pageRows=service.list(a,f);model.addAttribute("records",pageRows);model.addAttribute("intakeIds",service.intakeIds(a,pageRows.rows().stream().map(LoanRow::id).toList()));}else model.addAttribute("records",service.register(a,kind,f));return "accounting/loans/register";
    }
    @GetMapping("/loan-records/new") public String create(@AuthenticationPrincipal AppUserPrincipal a,@RequestParam(required=false) UUID topUpLoanId,@RequestParam(required=false) UUID clientId,@RequestParam(required=false) UUID applicationId,@RequestParam(required=false) UUID groupDraftId,@RequestParam(required=false) UUID groupId,@RequestParam(required=false) UUID correctionOf,Model model){service.authorize(a,"CREATE");var f=correctionOf!=null?service.fundingReplacement(a,correctionOf):groupDraftId!=null?simpleGroups.draft(a,groupDraftId):applicationId==null?new RecordForm():evidence.draftForm(a,applicationId);if(correctionOf==null&&applicationId==null&&groupDraftId==null){f.setClientId(clientId);f.setApplicationDetails(new ApplicationDetails());f.setApplicationDate(clock.today());f.setTenureUnit("");}
        if(groupId!=null && correctionOf==null && applicationId==null && groupDraftId==null && topUpLoanId==null){
            var setup=simpleGroups.setup(a,groupId);
            f.setLoanFor("GROUP");f.setClientId(null);f.getGroupApplication().setGroupId(groupId);
            f.getGroupApplication().setExpectedVersion(setup.version());model.addAttribute("groupSetup",setup);
        }
        if(groupDraftId!=null){f.setExpectedGroupLoanModel(LoanRecordingService.memberGroup(f)?GroupLoanModel.MEMBER:GroupLoanModel.SHARED);}
        else if(applicationId==null && correctionOf==null && topUpLoanId==null){f.setExpectedGroupLoanModel(service.branchGroupLoanModel(a));}
        if(topUpLoanId!=null){var q=service.topUpQuote(a,topUpLoanId,clock.today(),null);f.setTopUpSourceLoanId(topUpLoanId);f.setClientId(q.clientId());model.addAttribute("topUpQuote",q);}
        model.addAttribute("recordForm",f);recordProductContext(a,f,model);return "accounting/loans/record-form";}

    @GetMapping("/loan-records/returned/{id}")
    public String returned(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable UUID id) {
        return "redirect:/finance/loan-records/new?correctionOf="+id;
    }

    @GetMapping("/loan-recording/workflow") @ResponseBody
    public Map<String,Object> workflow(@AuthenticationPrincipal AppUserPrincipal actor,
            @RequestParam(required=false) UUID productId,@RequestParam(defaultValue="false") boolean custom,
            Locale locale) {
        var preview=groupApprovals.workflow(actor,productId,custom);
        return preview==null?Map.of("label",label("loanGroups.waitingSetup",locale)):Map.of(
            "revision",preview.revision(),"label",workflowLabel(preview,locale),"route",preview.route().name());
    }

    private String workflowLabel(WorkflowPreview preview,Locale locale) {
        String key=preview.firstAction()==null?"loanGroups.nextPayout":"loanGroups.next."+preview.firstAction();
        return messages.getMessage(key,new Object[]{label("userGroup."+preview.firstGroup(),locale)},locale);
    }

    @GetMapping("/loan-recording/collection-options") @ResponseBody
    public Map<String,String> collectionOptions(@AuthenticationPrincipal AppUserPrincipal a,@RequestParam UUID product,
            @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate date) {
        return service.collectionOptions(a,product,date);
    }

    private String savedLoan(AppUserPrincipal actor,UUID id,boolean memberGroup) {
        if(memberGroup)return "redirect:/finance/member-group-loans/"+id;
        return service.outsidePortfolio(actor,id)?"redirect:/finance/loan-records":"redirect:/finance/loan-records/"+id;
    }

    @PostMapping("/loan-records") public String save(@AuthenticationPrincipal AppUserPrincipal a,@ModelAttribute RecordForm recordForm,BindingResult errors,@RequestParam(required=false) List<org.springframework.web.multipart.MultipartFile> attachments,@RequestParam(required=false) org.springframework.web.multipart.MultipartFile groupAgreement,@RequestParam(defaultValue="save") String action,Model model,RedirectAttributes flash){
        service.authorize(a,"CREATE");if(!errors.hasErrors())try{
            if(recordForm.getTopUpSourceLoanId()!=null){
                recordForm.setPrincipal(null);
                if(!Set.of("save","preview","send","draft").contains(action))throw new IllegalArgumentException("recording.error.topUpUnavailable");
            }
            if(action.equals("groupLoad")){if(!"GROUP".equals(recordForm.getLoanFor())||recordForm.getGroupApplication()==null||recordForm.getGroupApplication().getGroupId()==null)throw new IllegalArgumentException("simpleGroup.error.request");service.groupModelForRecording(a,recordForm);var selected=simpleGroups.setup(a,recordForm.getGroupApplication().getGroupId());recordForm.setClientId(null);recordForm.getGroupApplication().setExpectedVersion(selected.version());recordForm.getGroupApplication().setChecked(false);model.addAttribute("groupSetup",selected);recordProductContext(a,recordForm,model);return "accounting/loans/record-form";}
            if(action.equals("draft")){
                boolean group="GROUP".equals(recordForm.getLoanFor());
                var files=attachments==null?List.<org.springframework.web.multipart.MultipartFile>of():attachments;
                UUID id;
                if(group)id=service.saveGroupDraft(a,recordForm,files,groupAgreement);
                else if(recordForm.getTopUpSourceLoanId()!=null)id=service.saveTopUpDraft(a,recordForm,files);
                else id=evidence.saveApplication(a,recordForm,files);
                groupApprovals.waitForSetup(a,recordForm.getProductId(),"CUSTOM".equals(recordForm.getLoanMode()));
                return group?"redirect:/finance/loan-records/new?groupDraftId="+id:"redirect:/finance/loan-records/applications/"+id+"/edit";
            }
            if(action.equals("preview")){model.addAttribute("quote",service.preview(a,recordForm));recordProductContext(a,recordForm,model);return "accounting/loans/record-form";}
            if(action.equals("send")){
                var sent=groupApprovals.recordAndSend(a,recordForm,attachments==null?List.of():attachments,groupAgreement);
                flash.addFlashAttribute("reviewSubmitted",true);
                return savedLoan(a,sent.id(),sent.memberGroup());
            }
            if(!action.equals("save"))throw new IllegalArgumentException("recording.error.request");
            boolean group = "GROUP".equals(recordForm.getLoanFor());
            boolean memberGroup = group && service.groupModelForRecording(a,recordForm)==GroupLoanModel.MEMBER;
            var files=attachments==null?List.<org.springframework.web.multipart.MultipartFile>of():attachments;
            UUID id=memberGroup?service.saveMemberGroup(a,recordForm):group?service.saveGroup(a,recordForm,files,groupAgreement):service.save(a,recordForm,files);
            flash.addFlashAttribute("recordingSaved",true);
            return savedLoan(a,id,memberGroup);
        }catch(SimpleGroupLoanService.GroupCreditHistoryException e){
            rejectGroupHistory(errors,recordForm,e);
        }catch(LoanRecordingEvidenceService.FieldValidation e){errors.rejectValue(e.field(),e.getMessage());}
        catch(IllegalArgumentException|IllegalStateException e){
            if("recording.error.groupModelChanged".equals(e.getMessage()))model.addAttribute("groupModelChanged",true);
            rejectRecordField(errors,recordForm,error(e));
        }
        catch(DataIntegrityViolationException e){errors.reject(clientExitReason(e,"recording.error.duplicate"));}
        if(recordForm.getTopUpSourceLoanId()!=null)try{model.addAttribute("topUpQuote",service.topUpQuote(a,recordForm.getTopUpSourceLoanId(),recordForm.getApplicationDate(),null));}catch(IllegalArgumentException ex){model.addAttribute("topUpError",error(ex));}
        recordProductContext(a,recordForm,model);
        return "accounting/loans/record-form";
    }
    @GetMapping("/loan-records/{id}/edit") public String edit(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable UUID id,Model model){
        var form=service.editForm(a,id);model.addAttribute("recordForm",form);editContext(a,id,form,model);return "accounting/loans/record-form";
    }
    @PostMapping("/loan-records/{id}/edit") public String update(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable UUID id,@ModelAttribute RecordForm recordForm,BindingResult errors,@RequestParam(required=false) List<org.springframework.web.multipart.MultipartFile> attachments,@RequestParam(required=false) org.springframework.web.multipart.MultipartFile groupAgreement,Model model,RedirectAttributes flash){
        service.authorize(a,"CREATE");if(!errors.hasErrors())try{
            var files=attachments==null?List.<org.springframework.web.multipart.MultipartFile>of():attachments;
            if("GROUP".equals(recordForm.getLoanFor()))service.editGroup(a,id,recordForm,files,groupAgreement);
            else service.edit(a,id,recordForm,files);
            flash.addFlashAttribute("loanEditSaved",true);
            return savedLoan(a,id,false);
        }catch(SimpleGroupLoanService.GroupCreditHistoryException e){
            rejectGroupHistory(errors,recordForm,e);
        }catch(LoanRecordingEvidenceService.FieldValidation e){errors.rejectValue(e.field(),e.getMessage());}
        catch(IllegalArgumentException|IllegalStateException e){rejectRecordField(errors,recordForm,error(e));}
        catch(org.springframework.dao.OptimisticLockingFailureException e){errors.reject("loanGroups.error.changed");}
        catch(DataIntegrityViolationException e){errors.reject(clientExitReason(e,"loanGroups.error.changed"));}
        editContext(a,id,recordForm,model);return "accounting/loans/record-form";
    }
    private void editContext(AppUserPrincipal a,UUID id,RecordForm form,Model model){
        model.addAttribute("editingLoanId",id);
        model.addAttribute("recordedAttachments",service.attachments(a,id));
        if("GROUP".equals(form.getLoanFor())){
            var contract=simpleGroups.contract(a,id).orElseThrow(()->new org.springframework.security.access.AccessDeniedException("Group loan unavailable"));
            form.getGroupApplication().setGroupId(contract.groupId());
            model.addAttribute("recordedGroupAgreement",contract.agreementAvailable());
        }
        recordProductContext(a,form,model);
    }
    private void rejectGroupHistory(BindingResult errors,RecordForm form,SimpleGroupLoanService.GroupCreditHistoryException error){
        errors.addError(new org.springframework.validation.FieldError(errors.getObjectName(),"groupApplication.groupId",
            form.getGroupApplication().getGroupId(),false,null,null,
            creditHistoryMessage(error,org.springframework.context.i18n.LocaleContextHolder.getLocale())));
    }
    private String recordField(RecordForm form,String key){
        return switch(key){
            case "penalty.error.confirm","penalty.error.cause"->"penaltyAgreed";
            case "penalty.error.evidence"->"penaltyReference";
            case "penalty.error.pdf"->"attachments";
            case "recording.error.product","recording.error.topUpReplacementProduct"->"productId";
            case "recording.error.customConfiguration","charges.error.custom"->"loanMode";
            case "recording.error.client","recording.error.clientBusiness","applications.error.client","applications.error.verification",
                 "recording.error.sharedActiveLoan","recording.error.sharedCreditHistory","recording.error.sharedApplicationPending"->"clientId";
            case "recording.error.officer","recording.error.handover","recording.error.officerChanged"->"officerChange.officerId";
            case "recording.error.date","applications.error.date"->"applicationDate";
            case "recording.error.productLimits","recording.error.amount","recording.error.topUpCash"
                ->form.getTopUpSourceLoanId()==null?"principal":"topUpAdditionalAmount";
            case "recording.error.terms"->"CUSTOM".equals(form.getLoanMode()) && form.getInterestPercent()==null && !"AMOUNT".equals(form.getInterestEntry())?"interestPercent":"tenureValue";
            case "simpleGroup.error.changed","simpleGroup.error.inactive","simpleGroup.error.leader","simpleGroup.error.destination","simpleGroup.error.members",
                 "simpleGroup.error.history","simpleGroup.error.activeLoans","simpleGroup.error.incomeSource","simpleGroup.error.budget"->"groupApplication.groupId";
            case "simpleGroup.error.signatures"->"groupApplication.checked";
            case "simpleGroup.error.guarantee"->"guarantors";
            case "simpleGroup.error.charges"->"CUSTOM".equals(form.getLoanMode())?"loanMode":"productId";
            case "simpleGroup.error.document","simpleGroup.error.documentBusy","simpleGroup.error.freshAgreement"->"groupAgreement";
            case "applications.error.declaration"->"applicationDetails.declarationAccepted";
            case "recording.error.attachments","applications.error.attachments","recording.error.guarantorConsentAttachment"->"attachments";
            case "charges.error.insuranceLimit","charges.error.insuranceDuplicate"->"insurancePremium";
            default->key.startsWith("kyc.error.")?("GROUP".equals(form.getLoanFor())?"groupApplication.groupId":"clientId"):"";
        };
    }
    private void rejectRecordField(BindingResult errors,RecordForm form,String key){
        var field=recordField(form,key);
        if(Set.of("attachments","groupAgreement").contains(field)){
            errors.addError(new org.springframework.validation.FieldError("recordForm",field,null,false,new String[]{key},null,null));
        }else if(field.isEmpty())errors.reject(key);
        else errors.rejectValue(field,key);
    }

    @PostMapping({"/loan-recording/validate-step","/loan-records/{editId}/edit/validate-step"}) @ResponseBody
    public ResponseEntity<?> validateStep(@AuthenticationPrincipal AppUserPrincipal actor,@ModelAttribute RecordForm recordForm,
            BindingResult binding,@RequestParam String step,@RequestParam(required=false) List<org.springframework.web.multipart.MultipartFile> attachments,
            @RequestParam(required=false) org.springframework.web.multipart.MultipartFile groupAgreement,
            @PathVariable(required=false) UUID editId,Locale locale){
        service.authorize(actor,"CREATE");
        if(!Set.of("loan","guarantors","collateral","attachments").contains(step))return ResponseEntity.badRequest().build();
        var errors=binding.getFieldErrors().stream().filter(field->step.equals(recordStep(field.getField())))
            .map(field->Map.of("field",field.getField(),"message",label("recording.validation.invalidValue",locale))).toList();
        if(!errors.isEmpty())return invalidStep(errors);
        try{
            var files=attachments==null?List.<org.springframework.web.multipart.MultipartFile>of():attachments;
            if(editId==null)service.validateStep(actor,recordForm,step,files,groupAgreement);
            else service.validateStep(actor,recordForm,step,files,groupAgreement,editId);
            return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
        }catch(SimpleGroupLoanService.GroupCreditHistoryException e){
            return invalidStep(List.of(Map.of("field","groupApplication.groupId","message",creditHistoryMessage(e,locale))));
        }catch(LoanRecordingEvidenceService.FieldValidation e){
            return invalidStep(List.of(Map.of("field",e.field(),"message",label(e.getMessage(),locale))));
        }catch(IllegalArgumentException|IllegalStateException e){
            var key=error(e);
            if("recording.error.groupModelChanged".equals(key)){
                return ResponseEntity.unprocessableContent().cacheControl(CacheControl.noStore()).body(Map.of(
                    "errors",List.of(Map.of("field","","message",label(key,locale))),"groupModelChanged",true));
            }
            return invalidStep(List.of(Map.of("field",recordField(recordForm,key),"message",label(key,locale))));
        }
    }

    private ResponseEntity<?> invalidStep(List<Map<String,String>> errors){
        return ResponseEntity.unprocessableContent().cacheControl(CacheControl.noStore()).body(Map.of("errors",errors));
    }

    private String creditHistoryMessage(SimpleGroupLoanService.GroupCreditHistoryException error,Locale locale){
        var details=new ArrayList<String>();
        if(!error.missingHistory().isEmpty())details.add(messages.getMessage("simpleGroup.error.historyMissing",new Object[]{String.join(", ",error.missingHistory())},locale));
        if(error.hasOpenApplication())details.add(messages.getMessage("simpleGroup.error.historyPending",null,locale));
        if(!error.restrictedHistory().isEmpty())details.add(messages.getMessage("simpleGroup.error.historyRestricted",new Object[]{String.join(", ",error.restrictedHistory())},locale));
        return String.join(" ",details);
    }

    private String recordStep(String field){
        if(field.startsWith("applicationDetails.guarantors[")){
            return field.matches(".*\\.(clientNumber|guaranteeBudget|signedAmountCap|guaranteeEvidence|signedOn)$")?"attachments":"guarantors";
        }
        if(field.startsWith("applicationDetails.collateral[") || field.equals("groupApplication.checked"))return "collateral";
        if(field.startsWith("applicationDetails.document") || field.startsWith("applicationDetails.requiredAttachmentIds")
            || field.equals("applicationDetails.declarationAccepted"))return "attachments";
        return "loan";
    }
    private void recordProductContext(AppUserPrincipal a,RecordForm form,Model model){
        boolean custom="CUSTOM".equals(form.getLoanMode());
        if(custom || form.getProductId()!=null) {
            var workflow=groupApprovals.workflow(a,form.getProductId(),custom);
            model.addAttribute("workflowRevision",workflow==null?null:workflow.revision());
            var locale=org.springframework.context.i18n.LocaleContextHolder.getLocale();
            model.addAttribute("workflowLabel",workflow==null?label("loanGroups.waitingSetup",locale):workflowLabel(workflow,locale));
        }
        supportingFormContext(a,form,model);
        if(form.getTopUpSourceLoanId()!=null && !model.containsAttribute("topUpQuote")){
            try{model.addAttribute("topUpQuote",service.topUpQuote(a,form.getTopUpSourceLoanId(),form.getApplicationDate(),null));}
            catch(IllegalArgumentException ignored){/* Preserve the entered values when the source is no longer eligible. */}
        }
        if("CONFIGURED".equals(form.getLoanMode()) && form.getProductId()!=null)
            try{model.addAttribute("selectedProduct",service.recordProduct(a,form.getProductId()));}catch(IllegalArgumentException ignored){/* Keep the original validation error for an unavailable product. */}
    }
    private void supportingFormContext(AppUserPrincipal actor,RecordForm form,Model model) {
        model.addAttribute("officerRoles",com.sacco.mvp.clients.onboarding.service.OnboardingService.OFFICER_ROLES);
        if(form.getApplicationDetails()==null)form.setApplicationDetails(new ApplicationDetails());
        if(form.getApplicationId()!=null&&"GROUP".equals(form.getLoanFor()))model.addAttribute("groupDraftDocuments",simpleGroups.draftDocuments(actor,form.getApplicationId()));
        if(form.getApplicationId()!=null&&!"GROUP".equals(form.getLoanFor()))model.addAttribute("savedApplicationDocuments",evidence.draftDocuments(actor,form.getApplicationId()));
        model.addAttribute("documentTypes",com.sacco.mvp.clients.applications.service.ClientApplicationService.DOCUMENT_TYPES);
        if("GROUP".equals(form.getLoanFor())&&form.getGroupApplication()!=null&&form.getGroupApplication().getGroupId()!=null&&!model.containsAttribute("groupSetup")){
            model.addAttribute("groupSetup",simpleGroups.setup(actor,form.getGroupApplication().getGroupId()));
        }
        if(form.getClientId()!=null){var client=service.recordClient(actor,form.getClientId());model.addAttribute("selectedClientLabel",client.label());model.addAttribute("selectedClientType",client.purpose());}
        if("CONFIGURED".equals(form.getLoanMode()) && form.getProductId()!=null)
            try{model.addAttribute("evidenceProduct",evidence.product(actor,form.getProductId()));}catch(IllegalArgumentException ignored){/* Preserve entered values if the product became unavailable. */}
    }
    @GetMapping("/group-loan-drafts/{id}/files/{index}")
    public ResponseEntity<byte[]> groupDraftDocument(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable UUID id,@PathVariable int index){var file=simpleGroups.draftDocument(a,id,index);return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_OCTET_STREAM).header("X-Content-Type-Options","nosniff").header("Content-Security-Policy","sandbox").header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.attachment().filename(file.filename(),java.nio.charset.StandardCharsets.UTF_8).build().toString()).body(file.bytes());}
    @GetMapping("/loan-records/{id}/withdraw") public String withdrawForm(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable UUID id,Model m){service.authorize(a,"CREATE");if(!service.groupWithdrawalAvailable(a,id))throw new IllegalArgumentException("simpleGroup.error.withdrawal");m.addAttribute("withdrawLoan",groupApprovals.loan(a,id));m.addAttribute("requestKey",UUID.randomUUID());return "accounting/loans/group-withdraw";}
    @PostMapping("/loan-records/{id}/withdraw") public String withdraw(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable UUID id,@RequestParam UUID requestKey,@RequestParam String state,@RequestParam String terms,@RequestParam String reason,Model m){try{service.withdrawGroup(a,id,requestKey,state,terms,reason);return "redirect:/finance/loan-records/"+id;}catch(IllegalArgumentException|DataIntegrityViolationException e){m.addAttribute("withdrawError","simpleGroup.error.withdrawal");m.addAttribute("withdrawLoan",groupApprovals.loan(a,id));m.addAttribute("requestKey",requestKey);m.addAttribute("reason",reason);return "accounting/loans/group-withdraw";}}
    @GetMapping("/loan-records/{id}/group-history") public String groupHistory(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable UUID id,@RequestParam(defaultValue="0")int page,Model m){m.addAttribute("groupHistory",simpleGroups.history(a,id,page));m.addAttribute("historyLoan",groupApprovals.loan(a,id));return "accounting/loans/group-history";}
    @GetMapping("/loan-records/{id}/group-history/{kind}/{document}") public ResponseEntity<byte[]> historicalDocument(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable UUID id,@PathVariable String kind,@PathVariable UUID document){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_PDF).header("X-Content-Type-Options","nosniff").header("Content-Security-Policy","sandbox").header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=original-group-document.pdf").body(simpleGroups.historicalDocument(a,id,kind,document));}
    @GetMapping("/loan-recording/groups") @ResponseBody
    public ResponseEntity<?> groups(@AuthenticationPrincipal AppUserPrincipal a,@RequestParam(defaultValue="")String search,@RequestParam(defaultValue="0")int page){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(simpleGroups.choices(a,search,page));}
    @GetMapping("/loan-recording/groups/{id}") @ResponseBody
    public ResponseEntity<?> group(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable UUID id){service.authorize(a,"CREATE");return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("setup",simpleGroups.setup(a,id)));}
    @GetMapping("/loan-records/{id}/group-agreement")
    public ResponseEntity<byte[]> groupAgreement(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable UUID id){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_PDF).header("X-Content-Type-Options","nosniff").header("Content-Security-Policy","sandbox").header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=group-agreement.pdf").body(simpleGroups.document(a,id));}
    @GetMapping("/loan-recording/evidence/product/{id}") @ResponseBody
    public ResponseEntity<?> evidenceProduct(@AuthenticationPrincipal AppUserPrincipal actor,@PathVariable UUID id,Locale locale) {
        var product=evidence.product(actor,id);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new com.sacco.mvp.clients.applications.dto.ClientApplicationDtos.ProductFormView(
            product.product(),product.fields().stream().map(f->new com.sacco.mvp.clients.applications.dto.ClientApplicationDtos.Field(
                f.getName(),f.getType(),f.isRequired(),f.getMin(),f.getMax(),f.getEnumOptions(),messages.getMessage(f.getLabelKey(),null,f.getName(),locale))).toList(),product.requirements(),product.attachmentsRequired()));
    }
    @GetMapping("/loan-recording/top-up-quote") @ResponseBody
    public ResponseEntity<?> topUpQuote(@AuthenticationPrincipal AppUserPrincipal a,@RequestParam UUID source,@RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate date,@RequestParam(required=false) BigDecimal additionalAmount,Locale locale){
        service.authorize(a,"CREATE");try{var q=service.topUpQuote(a,source,date,null);return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("principal",q.principal().toPlainString(),"interest",q.interest().toPlainString(),"excludedInterest",q.excludedInterest().toPlainString(),"total",q.total().toPlainString(),"charges",q.charges().toPlainString(),"chargeSequence",q.chargeSequence(),"cash",(additionalAmount==null?BigDecimal.ZERO:additionalAmount).toPlainString(),"newPrincipal",(additionalAmount==null?q.total():q.total().add(additionalAmount)).toPlainString()));}
        catch(IllegalArgumentException e){return ResponseEntity.badRequest().body(Map.of("error",label(error(e),locale)));}
    }
    @PostMapping("/loan-records/{id}/reverse-top-up") public String reverseTopUp(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable UUID id,@RequestParam UUID requestKey,@RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate date,@RequestParam String reason,@RequestParam String evidence,RedirectAttributes flash){
        try{service.reverseTopUp(a,id,requestKey,date,reason,evidence);flash.addFlashAttribute("recordingSaved",true);}catch(IllegalArgumentException e){flash.addFlashAttribute("topUpCorrectionError",error(e));flash.addFlashAttribute("topUpCorrectionDate",date);flash.addFlashAttribute("topUpReason",reason);flash.addFlashAttribute("topUpEvidence",evidence);flash.addFlashAttribute("topUpReverseKey",requestKey);}return "redirect:/finance/loan-records/"+id;
    }
    @PostMapping({"/loan-recording/quote","/loan-records/{editId}/edit/quote"}) @ResponseBody
    public ResponseEntity<?> quote(@AuthenticationPrincipal AppUserPrincipal a,@ModelAttribute RecordForm recordForm,BindingResult errors,
            @PathVariable(required=false) UUID editId,Locale locale){
        service.authorize(a,"CREATE");if(errors.hasErrors())return ResponseEntity.badRequest().body(Map.of("error",label("recording.error.terms",locale)));
        recordForm.setFirstPaymentDate(null);
        try {
            service.checkGroupModelForPreview(a,recordForm,editId);
            boolean topUp=recordForm.getTopUpSourceLoanId()!=null;
            if(topUp)recordForm.setPrincipal(null);
            var applicationSnapshot=topUp || recordForm.getApplicationId()==null || "GROUP".equals(recordForm.getLoanFor())
                ?null:evidence.applicationSnapshot(a,recordForm);
            var topUpPricing=topUp?service.topUpPricing(a,recordForm):null;
            var q=topUp?topUpPricing.interest():applicationSnapshot==null
                ?service.interestQuote(a,recordForm):evidence.applicationQuote(a,recordForm,applicationSnapshot);
            var response=new LinkedHashMap<String,Object>(Map.of("product",q.product(),"rate",q.rate().toPlainString(),
                "ratePercent",q.rate().multiply(new BigDecimal("100")).stripTrailingZeros().toPlainString(),
                "method",q.method(),"frequency",q.frequency(),"installment",q.installment().toPlainString(),
                "interest",q.interest()==null?"":q.interest().toPlainString(),"tenureUnit",q.tenureUnit(),"tenureValue",q.tenureValue(),
                "schedule",q.schedule().stream().map(r->Map.of("number",r.number(),"principal",r.principal().toPlainString(),
                    "interest",r.interest().toPlainString(),"amount",r.amount().toPlainString(),
                    "beginningBalance",r.beginningBalance().toPlainString(),"endingBalance",r.endingBalance().toPlainString())).toList()));
            var totals=ScheduleTotals.of(q.schedule());
            response.put("scheduleTotals",Map.of("principal",totals.principal().toPlainString(),"interest",totals.interest().toPlainString()));
            if(applicationSnapshot!=null)response.put("applicationFees",applicationSnapshot);
            var chargeQuote=topUp?topUpPricing.charges():applicationSnapshot==null?service.chargeQuote(a,recordForm):null;
            var penalty=service.penaltyTerms(a,recordForm,editId);
            if(penalty!=null && !penalty.isEmpty()) {
                String summary=label("penalty."+penalty.get("scope"),locale)+" / "+("FIXED".equals(penalty.get("method").toString())
                    ?"TZS "+penalty.get("value"):penalty.get("value")+"% "+label("penalty."+penalty.get("basis"),locale))
                    +" / "+label("penalty.days",locale)+" "+penalty.get("graceDays")
                    +" / "+label(Boolean.TRUE.equals(penalty.get("repeat"))?"recording.frequency."+q.frequency():"penalty.once",locale)
                    +("".equals(penalty.get("cap"))?"":" / "+label("penalty.cap",locale)+" TZS "+penalty.get("cap"));
                response.put("penalty",Map.of("policy",penalty.get("policy"),"summary",summary));
            }
            if(chargeQuote!=null)response.put("charges",chargeView(chargeQuote,locale));
            if(topUp){
                var plan=chargeQuote.plan();
                var basis=topUpPricing.basis();
                response.put("topUp",Map.of("principal",recordForm.getPrincipal().toPlainString(),
                    "deductions",plan.deductions().toPlainString(),"separate",plan.separate().toPlainString(),
                    "netCash",recordForm.getTopUpAdditionalAmount().subtract(plan.deductions()).toPlainString(),
                    "percentageBasis",basis==null?"":label("loanTopUp.basis."+basis.name(),locale)));
            }
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(response);
        }
        catch(IllegalArgumentException ex){return ResponseEntity.badRequest().body(Map.of("error",label(error(ex),locale)));}
    }
    @GetMapping("/loan-records/{id}/attachments/{attachmentId}")
    public ResponseEntity<byte[]> attachment(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable UUID id,@PathVariable String attachmentId){var file=service.attachment(a,id,attachmentId);return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.parseMediaType(file.getContentType())).header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.attachment().filename(file.getOriginalName(),java.nio.charset.StandardCharsets.UTF_8).build().toString()).header("X-Content-Type-Options","nosniff").body(file.getContent());}
    @PostMapping("/loan-records/{id}/link-product-accounts")
    public String linkProductAccounts(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable UUID id,RedirectAttributes flash){
        try{service.linkExistingProductAccounts(a,id);flash.addFlashAttribute("recordingSaved",true);}catch(IllegalArgumentException ex){flash.addFlashAttribute("productAccountsError",error(ex));}
        return "redirect:/finance/loan-records/"+id;
    }
    @GetMapping("/member-group-loans/{id}")
    public String memberGroup(@AuthenticationPrincipal AppUserPrincipal actor,@PathVariable UUID id,Model model) {
        var group=service.memberGroupApplication(actor,id);
        var members=service.memberLoans(actor,id);
        model.addAttribute("memberGroup",group);
        model.addAttribute("memberLoans",members);
        model.addAttribute("canWithdrawGroup",group.batchId()==null&&group.recorder().equals(actor.getMemberId())
            && actor.getClaims().contains("LOAN_RECORDING_CANCEL")&&!"WITHDRAWN".equals(members.getFirst().status()));
        model.addAttribute("review",groupApprovals.memberGroupReview(actor,id));
        model.addAttribute("memberStatus",group.batchId()==null?members.getFirst().status():"DISBURSED");
        model.addAttribute("groupArrears",members.stream().map(MemberGroupLoan::arrears).filter(Objects::nonNull)
            .reduce(BigDecimal.ZERO,BigDecimal::add));
        model.addAttribute("overdueMembers",members.stream().filter(m->m.arrears()!=null&&m.arrears().signum()>0).count());
        if(!model.containsAttribute("requestKey"))model.addAttribute("requestKey",UUID.randomUUID());
        return "accounting/loans/member-group-details";
    }

    @PostMapping("/member-group-loans/{id}/submit")
    public String submitMemberGroup(@AuthenticationPrincipal AppUserPrincipal actor,@PathVariable UUID id,
            @RequestParam UUID requestKey,RedirectAttributes flash) {
        try{groupApprovals.submitMemberGroup(actor,id,requestKey);}
        catch(IllegalArgumentException ex){
            if("loanGroups.error.rule".equals(ex.getMessage()))groupApprovals.waitForLoanSetup(actor,id,true);
            flash.addFlashAttribute("groupError",error(ex));
        }
        return "redirect:/finance/member-group-loans/"+id;
    }

    @PostMapping("/member-group-loans/{id}/review")
    public String reviewMemberGroup(@AuthenticationPrincipal AppUserPrincipal actor,@PathVariable UUID id,
            @RequestParam UUID approvalRequest,@RequestParam UUID requestKey,@RequestParam String decision,
            @RequestParam String reason,RedirectAttributes flash) {
        try{groupApprovals.decideMemberGroup(actor,id,approvalRequest,requestKey,decision,reason);}
        catch(IllegalArgumentException ex){flash.addFlashAttribute("groupError",error(ex));flash.addFlashAttribute("reviewReason",reason);}
        return "redirect:/finance/member-group-loans/"+id;
    }

    @PostMapping("/member-group-loans/{id}/withdraw")
    public String withdrawMemberGroup(@AuthenticationPrincipal AppUserPrincipal actor,@PathVariable UUID id,
            @RequestParam UUID requestKey,@RequestParam String reason,RedirectAttributes flash) {
        try{service.withdrawMemberGroup(actor,id,requestKey,reason);}
        catch(IllegalArgumentException ex){flash.addFlashAttribute("groupError",error(ex));}
        return "redirect:/finance/member-group-loans/"+id;
    }

    @GetMapping("/member-group-loans/{id}/funding")
    public String memberGroupFunding(@AuthenticationPrincipal AppUserPrincipal actor,@PathVariable UUID id,Model model) {
        model.addAttribute("memberGroup",service.memberGroupApplication(actor,id));
        model.addAttribute("fundingAccounts",service.batchAccounts(actor,"",0));
        if(!model.containsAttribute("requestKey"))model.addAttribute("requestKey",UUID.randomUUID());
        return "accounting/loans/member-group-funding";
    }

    @PostMapping("/member-group-loans/{id}/funding")
    public String postMemberGroupFunding(@AuthenticationPrincipal AppUserPrincipal actor,@PathVariable UUID id,
            @RequestParam UUID requestKey,@RequestParam UUID account,@RequestParam(defaultValue="") String reference,
            @RequestParam(defaultValue="") String fingerprint,
            org.springframework.web.multipart.MultipartHttpServletRequest request,Model model) {
        try{
            if(!fingerprint.isBlank()){
                var proof=new LinkedHashMap<UUID,List<org.springframework.web.multipart.MultipartFile>>();
                for(var member:service.memberLoans(actor,id)){
                    var files=request.getFiles("proof-"+member.loanId()).stream().filter(file->!file.isEmpty()).toList();
                    if(!files.isEmpty())proof.put(member.loanId(),files);
                }
                service.confirmMemberGroupFunding(actor,id,requestKey,account,reference,fingerprint,proof);
                return "redirect:/finance/member-group-loans/"+id;
            }
            model.addAttribute("fundingPreview",service.previewMemberGroupFunding(actor,id,account,reference));
        }catch(IllegalArgumentException ex){model.addAttribute("groupError",error(ex));}
        model.addAttribute("account",account);
        model.addAttribute("reference",reference);
        model.addAttribute("requestKey",requestKey);
        return memberGroupFunding(actor,id,model);
    }

    @GetMapping("/loan-records/{id}")
    public String detail(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable UUID id,
                         @RequestParam(defaultValue="0") int schedulePage,
                         @RequestParam(defaultValue="0") int repaymentHistoryPage, Model model){
        model.addAttribute("agreement",service.penaltyAgreement(a,id));
        model.addAttribute("supportingDetails",service.supportingDetails(a,id));
        model.addAttribute("evidenceGuarantorLabels",service.supportingGuarantors(a,id));
        var page=service.detailPage(a,id,schedulePage,repaymentHistoryPage);
        var detail=page.detail();
        model.addAttribute("detail",detail);
        var fundingReturn=service.fundingReturnReason(a,id);
        model.addAttribute("fundingReturnReason",fundingReturn.orElse(null));
        model.addAttribute("canReplaceFunding",fundingReturn.isPresent() && service.canReplaceFunding(a,id));
        model.addAttribute("approvedCollectionMethods",service.fundingMethods(a,id,false));
        model.addAttribute("canEdit",service.editable(a,id));
        var memberGroup=service.memberGroupForLoan(a,id);
        model.addAttribute("memberGroupId",memberGroup.orElse(null));
        if(memberGroup.isEmpty())model.addAttribute("groupReview",groupApprovals.review(a,id));
        model.addAttribute("retiredGroupApplication",service.retiredGroup(a,id));
        model.addAttribute("reviewRequestKey",model.containsAttribute("reviewRequestKey")?model.getAttribute("reviewRequestKey"):UUID.randomUUID());
        model.addAttribute("simpleGroup",simpleGroups.contract(a,id).orElse(null));
        model.addAttribute("canWithdrawGroup",service.groupWithdrawalAvailable(a,id));
        if(a.getClaims().containsAll(Set.of("GROUP_LENDING_VIEW","LOAN_DOCUMENTS_VIEW")))model.addAttribute("hasGroupHistory",simpleGroups.hasHistory(a,id));
        model.addAttribute("productAccountsLinked",service.linkedAccounts(a,id).isPresent());
        model.addAttribute("chargeSummary",service.chargeSummary(a,id));
        model.addAttribute("chargeRequestKey",UUID.randomUUID());
        model.addAttribute("topUpPosting",service.topUp(a,id).orElse(null));
        model.addAttribute("sourceTopUp",service.sourceTopUp(a,id).orElse(null));
        model.addAttribute("topUpReverseKey",model.containsAttribute("topUpReverseKey")?model.getAttribute("topUpReverseKey"):UUID.randomUUID());
        model.addAttribute("today",clock.today());
        if(model.getAttribute("topUpPosting")==null)try{
            model.addAttribute("topUpQuote",service.recordedTopUpQuote(a,id).orElse(null));
        }catch(IllegalArgumentException e){model.addAttribute("topUpError",error(e));}
        model.addAttribute("attachments",service.attachments(a,id));
        model.addAttribute("repaymentSchedule",page.repaymentSchedule());
        model.addAttribute("scheduleTotals",ScheduleTotals.of(detail.schedule()));
        model.addAttribute("repaymentHistory",page.repaymentHistory());
        return "accounting/loans/details";
    }
    @GetMapping({"/loan-disbursements/new","/loan-repayments/new"}) public String postingForm(@AuthenticationPrincipal AppUserPrincipal actor,@RequestParam(required=false) UUID loanId,jakarta.servlet.http.HttpServletRequest request,Model model) {
        if(kind(request).equals("PAYMENT")){service.authorize(actor,"POST");if(loanId!=null)service.receiptLoan(actor,loanId);return "redirect:/finance/vouchers/receipts/new?purpose=LOAN_REPAYMENT"+(loanId==null?"":"&loanId="+loanId);}
        service.authorize(actor,"VIEW");if(loanId!=null)service.detail(actor,loanId);
        return "redirect:/disbursement/loan-applications"+(loanId==null?"":"/"+loanId);
    }
    @PostMapping({"/loan-disbursements","/loan-repayments"}) public String post(jakarta.servlet.http.HttpServletRequest request) {
        throw new org.springframework.web.server.ResponseStatusException(HttpStatus.GONE,"Use the staff disbursement review or receipt voucher form");
    }
    @GetMapping({"/loan-postings/{id}","/loan-disbursements/{id}","/loan-repayments/{id}"}) public String posting(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable UUID id,@RequestParam(defaultValue="0") int schedulePage,Model model){var receipt=service.receiptForPosting(a,id);if(receipt.isPresent())return "redirect:/finance/vouchers/receipts/"+receipt.get();postingModel(a,id,schedulePage,model);return "accounting/loans/posting";}
    private void postingModel(AppUserPrincipal a,UUID id,int schedulePage,Model model){
        if(schedulePage<0 || schedulePage>=24)throw new IllegalArgumentException("recording.error.filter");
        var p=service.posting(a,id);model.addAttribute("posting",p);model.addAttribute("chargeSummary",service.chargeSummary(a,p.loanId()));model.addAttribute("canReverse",!p.actorId().equals(a.getMemberId()));model.addAttribute("reverseKey",UUID.randomUUID());model.addAttribute("today",clock.today());
        if("DISBURSEMENT".equals(p.kind())){model.addAttribute("actualSchedule",service.actualRepaymentSchedule(a,p.loanId(),schedulePage).orElse(null));model.addAttribute("disbursementCorrection",service.disbursementCorrection(a,id));}
    }
    @PostMapping("/loan-postings/{id}/reverse") public String reverse(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable UUID id,@RequestParam UUID requestKey,@RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate effectiveDate,@RequestParam String reason,Model model){
        var receipt=service.receiptForPosting(a,id);if(receipt.isPresent())return "redirect:/finance/vouchers/receipts/"+receipt.get();
        try{return "redirect:/finance/loan-postings/"+service.reverse(a,id,requestKey,effectiveDate,reason).id();}catch(IllegalArgumentException e){model.addAttribute("reverseError",error(e));}catch(DataIntegrityViolationException e){model.addAttribute("reverseError","recording.error.duplicate");}
        postingModel(a,id,0,model);model.addAttribute("reverseKey",requestKey);model.addAttribute("reason",reason);model.addAttribute("today",effectiveDate);return "accounting/loans/posting";
    }
    @GetMapping("/loan-recording/choices/{category}") @ResponseBody public List<Choice> choices(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable String category,@RequestParam(defaultValue="") String search,@RequestParam(defaultValue="0") int page){return service.choices(a,category,search,page);}
    @GetMapping("/client-ledgers")
    public String clients(@AuthenticationPrincipal AppUserPrincipal actor,@RequestParam(defaultValue="") String search,
                          @RequestParam(defaultValue="0") int page,Model model){
        model.addAttribute("clients",service.clientLedgers(actor,search,page));
        model.addAttribute("search",search);
        return "accounting/loans/clients";
    }
    @GetMapping("/client-ledgers/{id}")
    public String statement(@AuthenticationPrincipal AppUserPrincipal actor, @PathVariable UUID id,
        @RequestParam(defaultValue="0") int page, @RequestParam(defaultValue="0") int movementPage,
        @RequestParam(defaultValue="0") int groupPage,
        @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate from,
        @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate through,
        @RequestParam(required=false) UUID loanId, @RequestParam(required=false) UUID productId, Locale locale, Model model) {
        var filter = new MovementFilter(from,through,loanId,productId);
        var movements = service.movements(actor,id,filter,movementPage);
        var statement = service.statement(actor,id,page,groupPage);
        model.addAttribute("movementFilter",filter);
        model.addAttribute("movementSelection",movements);
        model.addAttribute("movements",movements.page());
        model.addAttribute("statement",statement);
        model.addAttribute("statementTitle",clientStatementTitle(statement.client(),locale));
        model.addAttribute("clientId",id);
        return "accounting/loans/statement";
    }

    @GetMapping("/client-ledgers/{client}/choices/{category}")
    @ResponseBody
    public List<Choice> statementChoices(@AuthenticationPrincipal AppUserPrincipal actor, @PathVariable UUID client,
        @PathVariable String category, @RequestParam(defaultValue="") String search, @RequestParam(defaultValue="0") int page) {
        return service.movementChoices(actor,client,category,search,page);
    }

    @GetMapping({"/loan-records/{id}/pdf","/loan-records/{id}/print"}) public Object loanExport(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable UUID id,jakarta.servlet.http.HttpServletRequest request,Locale locale,Model model){
        var data=service.exportLoan(a,id);var document=amortizationDocument(data,locale);
        var topUp=service.topUp(a,id);if(topUp.isPresent())return output(topUpDocument(topUp.get(),data.detail(),locale,null,data.charges()),request,model);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_PDF)
            .header(HttpHeaders.CONTENT_DISPOSITION,(request.getRequestURI().endsWith("/print")?"inline":"attachment")+"; filename=loan-"+data.detail().loan().number()+".pdf")
            .header("X-Content-Type-Options","nosniff").body(pdf.renderAmortization(document));
    }
    @GetMapping({"/loan-postings/{id}/pdf","/loan-postings/{id}/print","/loan-disbursements/{id}/pdf","/loan-disbursements/{id}/print","/loan-repayments/{id}/pdf","/loan-repayments/{id}/print"})
    public Object postingExport(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable UUID id,jakarta.servlet.http.HttpServletRequest request,Locale locale,Model model){
        var receipt=service.receiptForPosting(a,id);
        if(receipt.isPresent())return "redirect:/finance/vouchers/receipts/"+receipt.get()+(request.getRequestURI().endsWith("/print")?"/print":"/pdf");
        service.authorize(a,"EXPORT");var p=service.posting(a,id);var d=service.detail(a,p.loanId());
        var topUp=Set.of("DISBURSEMENT","FUNDING_UNDO").contains(p.kind())?service.topUp(a,p.loanId()):Optional.<TopUpPosting>empty();
        if(topUp.isEmpty() && p.transactionId()!=null)topUp=service.transactionTopUp(a,p.transactionId());
        if(topUp.isPresent())return output(topUpDocument(topUp.get(),service.detail(a,topUp.get().loanId()),locale,p,service.exportLoan(a,topUp.get().loanId()).charges()),request,model);
        if(Set.of("CHARGE_ASSESS","CHARGE_UNDO").contains(p.kind())){var lines=new ArrayList<String>();lines.add(label("recording.document."+p.kind(),locale)+" | TZS "+statementMoney(p.amount(),locale));lines.add(label("loan.loanId",locale)+": "+p.loanNumber());lines.add(label("voucher.date",locale)+": "+com.sacco.mvp.service.ApplicationTimestamps.date(p.date()));lines.add(label("voucher.evidence",locale)+": "+p.evidence());lines.add(label("repayment.reason",locale)+": "+p.notes());for(var field:chargeFields(service.exportLoan(a,p.loanId()).charges(),locale))lines.add(field.label()+": "+field.value());return output(new Document(label("charges.title",locale),d.institution(),d.branch(),"loan-charge-assessment.pdf",lines),request,model);}
        byte[] logo=logos.hasLogo(a.getSaccoId())?logos.load(a.getSaccoId()).content():null;
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_PDF)
            .header(HttpHeaders.CONTENT_DISPOSITION,(request.getRequestURI().endsWith("/print")?"inline":"attachment")+"; filename=loan-posting-"+p.id()+".pdf")
            .header("X-Content-Type-Options","nosniff").body(pdf.renderPosting(postDocument(p,d,locale,logo,service.postingLines(a,id))));
    }
    @GetMapping({"/client-ledgers/{id}/pdf","/client-ledgers/{id}/print"}) public Object statementExport(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable UUID id,jakarta.servlet.http.HttpServletRequest request,Locale locale,Model model){
        var document=clientBalanceDocument(service.exportStatement(a,id),locale);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_PDF)
            .header(HttpHeaders.CONTENT_DISPOSITION,(request.getRequestURI().endsWith("/print")?"inline":"attachment")+"; filename=client-statement.pdf")
            .header("X-Content-Type-Options","nosniff").body(pdf.renderStatement(document));
    }
    @GetMapping("/client-ledgers/{client}/loans/{loan}/statement") public String loanStatement(@AuthenticationPrincipal AppUserPrincipal actor,@PathVariable UUID client,@PathVariable UUID loan,@RequestParam(defaultValue="0") int page,Locale locale,Model model){
        var source=service.loanStatement(actor,client,loan,page,false);
        model.addAttribute("document",statementDocument(source.source(),locale,source.opening()));model.addAttribute("statementPage",source);
        model.addAttribute("statementBase","/finance/client-ledgers/"+client+"/loans/"+loan+"/statement");return "accounting/loans/loan-statement";
    }
    @GetMapping({"/client-ledgers/{client}/loans/{loan}/statement/pdf","/client-ledgers/{client}/loans/{loan}/statement/print"}) public ResponseEntity<byte[]> loanStatementPdf(@AuthenticationPrincipal AppUserPrincipal actor,@PathVariable UUID client,@PathVariable UUID loan,jakarta.servlet.http.HttpServletRequest request,Locale locale){
        var source=service.loanStatement(actor,client,loan,0,true);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_PDF)
            .header(HttpHeaders.CONTENT_DISPOSITION,(request.getRequestURI().endsWith("/print")?"inline":"attachment")+"; filename=loan-statement.pdf")
            .header("X-Content-Type-Options","nosniff").body(pdf.renderStatement(statementDocument(source.source(),locale,source.opening())));
    }
    private StatementDocument clientBalanceDocument(BalanceExport source, Locale locale) {
        var identity = List.of(new StatementField(label("recording.statement.clientNumber",locale),source.client().number()),
            new StatementField(label("recording.asOf",locale),statementDate(source.asOf(),locale)));
        var columns = List.of(label("recording.statement.loan",locale),label("recording.statement.product",locale),
            label("recording.statement.outstanding",locale),label("recording.statement.dueInterest",locale),
            label("charges.outstanding",locale)+" (TZS)",label("recording.statement.arrears",locale),
            label("recording.futureInterest",locale)+" (TZS)");
        var rows = source.loans().stream().map(balance -> {
            var loan = balance.loan();
            return List.of(loan.number(),loan.product(),
                reportMoney(balance.hasLedger()?loan.outstandingPrincipal():null,locale),
                reportMoney(balance.hasLedger()?loan.dueInterest():null,locale),
                reportMoney(balance.hasLedger()?loan.charges():null,locale),
                reportMoney(balance.hasLedger()?loan.arrears():null,locale),
                reportMoney(balance.hasLedger()?loan.futureInterest():null,locale));
        }).toList();
        var section = new StatementSection(List.of(),columns,rows,List.of(70f,160f,99f,99f,99f,99f,99f),2,true);
        return new StatementDocument(clientStatementTitle(source.client(),locale),identity,List.of(section),
            label("recording.statement.noLoans",locale),label("recording.statement.balanceNote",locale));
    }

    private String clientStatementTitle(StatementClient client, Locale locale) {
        String name = client.titleName();
        return name==null || name.isBlank()?label("recording.statements",locale)
            :messages.getMessage("recording.statements.named",new Object[]{name},locale);
    }

    private StatementDocument statementDocument(LoanRecordingService.StatementExport source,Locale locale,Posting opening){
        String missing="—";
        var identity=List.of(new StatementField(label("recording.statement.clientNumber",locale),source.client().number()),
            new StatementField(label("recording.statement.name",locale),source.client().name()),
            new StatementField(label("recording.asOf",locale),statementDate(clock.today(),locale)));
        var terms=source.terms().stream().collect(java.util.stream.Collectors.toMap(StatementTerms::loanId,t->t));
        var posts=source.movements().stream().collect(java.util.stream.Collectors.groupingBy(movement -> movement.posting().loanId(),LinkedHashMap::new,java.util.stream.Collectors.toList()));
        var columns=List.of("date","description","debit","credit","interest","principalPart","balance","interestBalance")
            .stream().map(key->label("recording.statement."+key,locale)).toList();
        var sections=new ArrayList<StatementSection>();
        for(var loan:source.loans()){
            var term=terms.get(loan.id());var movements=posts.getOrDefault(loan.id(),List.of());
            var disbursement=opening!=null?opening:movements.stream().map(StatementMovement::posting).filter(p->"DISBURSEMENT".equals(p.kind())).findFirst().orElse(null);
            var fields=new ArrayList<StatementField>();
            statementField(fields,"loan",loan.number(),locale);statementField(fields,"product",loan.product(),locale);
            var imported=term==null?null:term.migration();
            boolean verified=disbursement!=null || imported!=null;
            statementField(fields,"disbursementDate",imported!=null?statementDate(imported.funded(),locale):disbursement==null?missing:statementDate(disbursement.date(),locale),locale);
            if(imported!=null){
                fields.add(new StatementField(label("migration.principalAtOpening",locale)+" · "+statementDate(imported.cutoff(),locale),
                    reportMoney(imported.principal(),locale)));
                fields.add(new StatementField(label("migration.history",locale),label("Cutoff only".equals(imported.coverage())?
                    "migration.partialHistory":"migration.completeHistory",locale)));
            }
            statementField(fields,"principal",reportMoney(loan.principal(),locale),locale);
            statementField(fields,"months",term==null?missing:("OPEN".equals(term.tenureUnit())?"":term.tenureValue()+" ")+label("recording.tenure."+term.tenureUnit(),locale),locale);
            if(term!=null && "AMOUNT".equals(term.rateBasis())){
                statementField(fields,"fixedInterest",reportMoney(term.fixedInterest(),locale),locale);
            }else{
                String rate=term==null || term.rate()==null?missing
                    :reportMoney(term.rate().movePointRight(2),locale)+"% "+label("recording.basis."+term.rateBasis(),locale);
                statementField(fields,"rateAnnual",rate,locale);
            }
            statementField(fields,"paymentDates",term==null?missing:statementDate(term.firstPaymentDate(),locale)+" / "+statementDate(term.lastPaymentDate(),locale),locale);
            statementField(fields,"installment",term==null || term.frequency()==null?missing:reportMoney(term.installment(),locale)+" / "+label("recording.frequency."+term.frequency(),locale),locale);
            statementField(fields,"disbursed",imported!=null?reportMoney(loan.principal(),locale):disbursement==null?missing:reportMoney(disbursement.amount(),locale),locale);
            statementField(fields,"outstanding",verified?reportMoney(loan.outstandingPrincipal(),locale):missing,locale);
            statementField(fields,"dueInterest",verified?reportMoney(loan.dueInterest(),locale):missing,locale);
            fields.add(new StatementField(label("charges.outstanding",locale),verified?reportMoney(loan.charges(),locale):missing));
            if(loan.penalties().signum()>0) {
                fields.add(new StatementField(label("penalty.fees",locale),reportMoney(loan.getOrdinaryFees(),locale)));
                fields.add(new StatementField(label("penalty.due",locale),reportMoney(loan.penalties(),locale)));
            }
            statementField(fields,"arrears",verified?reportMoney(loan.arrears(),locale):missing,locale);
            statementField(fields,"branch",term==null?missing:term.institution()+" / "+term.branch(),locale);
            var rows=new ArrayList<List<String>>();
            for(var movement:movements){
                var post=movement.posting();
                boolean credit=Set.of("PAYMENT","SETTLEMENT","FUNDING_UNDO","IMPORTED_RECEIPT").contains(post.kind());
                BigDecimal amount=post.principal().add(post.interest());
                String postedAmount=amount.signum()==0?"":reportMoney(amount,locale);
                String description=label(switch(post.kind()){
                    case "DISBURSEMENT" -> "recording.statement.disbursement";
                    case "PAYMENT" -> "recording.statement.repayment";
                    default -> "recording.document."+post.kind();
                },locale);
                if(post.notes()!=null && !post.notes().isBlank())description+=" / "+post.notes();
                if("IMPORTED_RECEIPT".equals(post.kind()) && post.getOrdinaryFees().signum()>0)
                    description+=" / "+messages.getMessage("migration.receivedForLoan",new Object[]{reportMoney(post.amount(),locale)},locale);
                if(post.getOrdinaryFees().signum()>0)description+=" / "+label("charges.title",locale)+": "+reportMoney(post.getOrdinaryFees(),locale);
                if(post.penalties().signum()>0)description+=" / "+label("penalty.title",locale)+": "+reportMoney(post.penalties(),locale);
                if(Set.of("CHARGE_ASSESS","CHARGE_UNDO").contains(post.kind()))description+=" / TZS "+reportMoney(post.amount(),locale);
                rows.add(List.of(statementDate(post.date(),locale),description,
                    credit?"":postedAmount,credit?postedAmount:"",
                    amount.signum()==0?"":reportMoney(post.interest(),locale),
                    amount.signum()==0?"":reportMoney(post.principal(),locale),
                    reportMoney(post.principalBalance(),locale),reportMoney(movement.outstandingInterest(),locale)));
            }
            sections.add(new StatementSection(fields,columns,rows,List.of(10f,26f,11f,11f,8f,8f,13f,13f)));
        }
        return new StatementDocument(label("recording.statement",locale).toUpperCase(locale),identity,sections,
            label("recording.statement.empty",locale),label("recording.statement.note",locale));
    }
    private void statementField(List<StatementField> fields,String key,String value,Locale locale){fields.add(new StatementField(label("recording.statement."+key,locale),value));}
    private String statementDate(LocalDate value,Locale locale){return value==null?"—":value.format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/uuuu",locale)).toUpperCase(locale);}
    private String statementMoney(BigDecimal value,Locale locale){if(value==null)return "—";var format=java.text.NumberFormat.getNumberInstance(locale);format.setMinimumFractionDigits(2);format.setMaximumFractionDigits(2);return format.format(value);}
    private String reportMoney(BigDecimal value, Locale locale) {
        if (value == null) return "—";
        var format = java.text.NumberFormat.getNumberInstance(locale);
        format.setMaximumFractionDigits(2);
        return format.format(value);
    }
    @GetMapping({"/loan-disbursements/report/pdf","/loan-disbursements/report/print","/loan-repayments/report/pdf","/loan-repayments/report/print"})
    public Object report(@AuthenticationPrincipal AppUserPrincipal a,@RequestParam(defaultValue="") String search,@RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate from,@RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate through,@RequestParam(defaultValue="") String state,@RequestParam(defaultValue="newest") String sort,@RequestParam(required=false) UUID productId,jakarta.servlet.http.HttpServletRequest request,Locale locale,Model model){
        String kind=kind(request);Choice selectedProduct=productId==null?null:service.filterProduct(a,productId);var rows=service.report(a,kind,new Filter(search,from,through,state,sort,0,null,productId));var lines=new ArrayList<String>();lines.add(label("recording.asOf",locale)+": "+com.sacco.mvp.service.ApplicationTimestamps.date(clock.today()));lines.add(label("voucher.from",locale)+": "+com.sacco.mvp.service.ApplicationTimestamps.date(from)+" | "+label("voucher.through",locale)+": "+com.sacco.mvp.service.ApplicationTimestamps.date(through));
        if(selectedProduct!=null)lines.add(label("recording.product",locale)+": "+selectedProduct.label());
        BigDecimal total=BigDecimal.ZERO;for(var p:rows){total=total.add(Set.of("REVERSAL","FUNDING_UNDO").contains(p.kind())?p.amount().negate():p.amount());lines.add(com.sacco.mvp.service.ApplicationTimestamps.date(p.date())+" | "+p.loanNumber()+" | "+p.client()+" | "+p.reference()+" | TZS "+reportMoney(Set.of("REVERSAL","FUNDING_UNDO").contains(p.kind())?p.amount().negate():p.amount(),locale)+" | "+label("recording.principal",locale)+": "+reportMoney(p.principal(),locale)+" | "+label("recording.interest",locale)+": "+reportMoney(p.interest(),locale)+" | "+label("charges.title",locale)+": "+reportMoney(p.charges(),locale)+" | "+label(Set.of("REVERSAL","FUNDING_UNDO").contains(p.kind())?"voucher.status.REVERSAL":p.reversedBy()==null?"voucher.status.POSTED":"voucher.status.REVERSED",locale));}
        lines.add(label("voucher.records",locale)+": "+rows.size()+" | "+label("voucher.total",locale)+": TZS "+reportMoney(total,locale));String institution="",branch=a.getStationId();if(!rows.isEmpty()){var d=service.detail(a,rows.getFirst().loanId());institution=d.institution();branch=d.branch();}
        return output(new Document(label("recording.register."+kind,locale),institution,branch,"loan-"+kind.toLowerCase(Locale.ROOT)+"-report.pdf",lines),request,model);
    }
    private Object output(Document doc,jakarta.servlet.http.HttpServletRequest request,Model model){if(request.getRequestURI().endsWith("/print")){model.addAttribute("document",doc);return "accounting/loans/print";}return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_PDF).header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename="+doc.filename()).header("X-Content-Type-Options","nosniff").body(pdf.render(doc));}
    private LoanAmortizationPdfDocument.Source amortizationDocument(LoanRecordingService.LoanExport export,Locale locale){
        var d=export.detail();var loan=d.loan();
        var identity=List.of(printField("recording.amortization.lender",d.institution(),locale),printField("voucher.print.branch",d.branch(),locale),
            printField("recording.client",loan.client(),locale),printField("voucher.print.clientNumber",loan.clientNumber(),locale),printField("loan.loanId",loan.number(),locale),
            printField("recording.product",loan.product(),locale),printField("recording.applicationDate",statementDate(loan.applicationDate(),locale),locale),printField("voucher.status",label("recording.status."+loan.status(),locale),locale));
        var terms=new ArrayList<Field>();terms.add(printField("recording.amortization.loanAmount",statementMoney(loan.principal(),locale),locale));
        if("AMOUNT".equals(d.interestEntry()))terms.add(printField("recording.interestEntry",label("recording.entry.AMOUNT",locale),locale));
        else {var percent=java.text.NumberFormat.getPercentInstance(locale);percent.setMaximumFractionDigits(4);
            terms.add(printField("recording.rate",percent.format(d.rate())+" "+label("CUSTOM".equals(d.loanMode())?"recording.basis."+d.interestBasis():"recording.annual",locale),locale));}
        terms.add(printField("recording.method",label("recording.method."+d.method(),locale),locale));terms.add(printField("loan.tenor.label",("OPEN".equals(d.tenureUnit())?"":d.tenureValue()+" ")+label("recording.tenure."+d.tenureUnit(),locale),locale));
        terms.add(printField("recording.frequency",label("recording.frequency."+d.frequency(),locale),locale));terms.add(printField("recording.firstPaymentDate",statementDate(d.firstPaymentDate(),locale),locale));
        if(d.monthlyPrincipalMinimum()!=null) {
            terms.add(printField("minimumLoan.principal",statementMoney(d.monthlyPrincipalMinimum(),locale),locale));
            terms.add(printField("prepayment.accrualMode",label("prepayment.accrualMode."+d.accrualMode().toLowerCase(Locale.ROOT),locale),locale));
        } else {
            terms.add(printField("recording.amortization.paymentCount",Integer.toString(d.schedule().size()),locale));
            terms.add(printField("recording.amortization.installment",statementMoney(d.installment(),locale),locale));
            terms.add(printField("recording.amortization.interestTotal",statementMoney(d.contractualInterest(),locale),locale));
        }
        terms.addAll(chargeFields(export.charges(),locale));if(!export.charges().terms().isEmpty())terms.add(printField("charges.signedEvidence",d.evidence(),locale));terms.add(printField("charges.outstanding",statementMoney(loan.charges(),locale),locale));
        if(loan.penalties().signum()>0)terms.add(printField("penalty.due",statementMoney(loan.penalties(),locale),locale));
        var payments=new ArrayList<List<String>>();
        for(var p:export.payments()){
            boolean reverse=p.reversesId()!=null;payments.add(List.of(statementDate(p.date(),locale),p.reference()+(p.charges().signum()>0?" / "+label("charges.title",locale)+": "+statementMoney(reverse?p.charges().negate():p.charges(),locale):""),statementMoney(reverse?p.principal().negate():p.principal(),locale),
                statementMoney(reverse?p.interest().negate():p.interest(),locale),statementMoney(reverse?p.amount().negate():p.amount(),locale),statementMoney(p.principalBalance(),locale),label("voucher.status."+(reverse?"REVERSAL":p.reversedBy()!=null?"REVERSED":"POSTED"),locale)));
        }
        var schedule=d.schedule().stream().map(s->List.of(Integer.toString(s.number()),s.date()==null?label("repayment.period."+d.frequency(),locale).replace("{0}",Integer.toString(s.number())):statementDate(s.date(),locale),
            statementMoney(s.beginningBalance(),locale),statementMoney(s.amount(),locale),statementMoney(s.principal(),locale),statementMoney(s.interest(),locale),statementMoney(s.endingBalance(),locale))).toList();
        return new LoanAmortizationPdfDocument.Source(label("recording.amortization.title",locale),loan.number(),identity,terms,
            new LoanAmortizationPdfDocument.Table(label("recording.amortization.payments",locale)+" (TZS)",List.of(label("voucher.date",locale),label("voucher.reference",locale),label("recording.principal",locale),label("recording.interest",locale),label("voucher.amount",locale),label("recording.balanceAfter",locale),label("voucher.status",locale)),new float[]{.12f,.22f,.12f,.12f,.13f,.16f,.13f},new boolean[]{false,false,true,true,true,true,false},payments,label("recording.amortization.noPayments",locale)),
            new LoanAmortizationPdfDocument.Table(label(d.firstPaymentDate()==null?"repayment.estimatedSchedule":"recording.schedule",locale)+" (TZS)",List.of(label("voucher.print.no",locale),label("recording.dueDate",locale),label("repayment.beginningBalance",locale),label("repayment.scheduledPayment",locale),label("recording.principal",locale),label("recording.interest",locale),label("repayment.endingBalance",locale)),new float[]{.055f,.14f,.16f,.17f,.14f,.15f,.185f},new boolean[]{false,false,true,true,true,true,true},schedule,label("recording.scheduleUnavailable",locale)),
            (d.firstPaymentDate()==null?label("recording.beforeDisbursement",locale):"")+(export.charges().terms().isEmpty()?"":" "+label("charges.notPaid",locale)+" "+label("charges.scheduleHelp",locale)),label("voucher.page",locale));
    }
    private VoucherPdfDocument.Source postDocument(Posting p,Detail d,Locale locale,byte[] logo){return postDocument(p,d,locale,logo,List.of());}
    private VoucherPdfDocument.Source postDocument(Posting p,Detail d,Locale locale,byte[] logo,List<JournalLine> actualLines){
        boolean payment="DISBURSEMENT".equals(p.kind());
        String status=label(p.reversedBy()!=null || (payment && d.loan()!=null && "DISBURSEMENT_REVERSED".equals(d.loan().status()))?"voucher.status.REVERSED":p.reversesId()!=null?"voucher.status.REVERSAL":"voucher.status.POSTED",locale);
        String date=p.date().format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/uuuu"));
        var rows=new ArrayList<List<String>>();
        String reference=label("loan.loanId",locale)+": "+p.loanNumber()+"\n"+p.reference();
        boolean moneyDebit=!payment && p.reversesId()==null;
        String amount=statementMoney(p.amount(),locale);
        rows.add(List.of("1",reference,Objects.toString(p.moneyAccount(),""),moneyDebit?amount:"",moneyDebit?"":amount,amount));
        if(p.principal().signum()!=0){String principal=statementMoney(p.principal(),locale);
            rows.add(List.of(Integer.toString(rows.size()+1),label("recording.principal",locale),Objects.toString(p.principalAccount(),""),moneyDebit?"":principal,moneyDebit?principal:"",principal));}
        if(p.interest().signum()!=0){String interest=statementMoney(p.interest(),locale);
            rows.add(List.of(Integer.toString(rows.size()+1),label("recording.interest",locale),Objects.toString(p.interestAccount(),""),moneyDebit?"":interest,moneyDebit?interest:"",interest));}
        if(!actualLines.isEmpty()){rows.clear();for(var line:actualLines)rows.add(List.of(Integer.toString(rows.size()+1),reference,line.account(),line.debit().signum()==0?"":statementMoney(line.debit(),locale),line.credit().signum()==0?"":statementMoney(line.credit(),locale),statementMoney(line.debit().add(line.credit()),locale)));}
        if(payment)rows.replaceAll(row->row.subList(0,5));
        else {rows.clear();rows.add(List.of("1",label("recording.document."+p.kind(),locale)+"\n"+reference,amount));}
        var totals=new ArrayList<Field>();
        if(payment){totals.add(printField("voucher.print.totalDebit",statementMoney(actualLines.isEmpty()?p.amount():actualLines.stream().map(JournalLine::debit).reduce(BigDecimal.ZERO,BigDecimal::add),locale),locale));totals.add(printField("voucher.print.totalCredit",statementMoney(actualLines.isEmpty()?p.amount():actualLines.stream().map(JournalLine::credit).reduce(BigDecimal.ZERO,BigDecimal::add),locale),locale));}
        totals.add(printField("voucher.print.totalAmount",statementMoney(p.amount(),locale),locale));
        var posting=new ArrayList<Field>(List.of(printField("voucher.postedBy",p.actor(),locale),printField("voucher.postedAt",
            p.recordedAt().atZoneSameInstant(java.time.ZoneId.of("Africa/Dar_es_Salaam")).format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/uuuu HH:mm:ss z")),locale),printField("voucher.status",status,locale)));
        if(p.penalties().signum()>0) {
            posting.add(printField("penalty.fees",statementMoney(p.getOrdinaryFees(),locale),locale));
            posting.add(printField("penalty.paid",statementMoney(p.penalties(),locale),locale));
        }
        if(p.reversesId()!=null)posting.add(printField("voucher.reversal",p.reversesId().toString(),locale));
        if(p.reversedBy()!=null)posting.add(printField("voucher.reversal",p.reversedBy().toString(),locale));
        var details=new ArrayList<Field>();if(payment)details.add(printField("voucher.print.moneyAccount",p.moneyAccount(),locale));details.add(printField("voucher.print.reference",p.reference(),locale));details.add(printField("voucher.date",date,locale));
        return new VoucherPdfDocument.Source(label(payment?"voucher.title.PAYMENT":"voucher.title.RECEIPT",locale),d.institution(),d.branch(),p.reference(),status,
            List.of(printField("voucher.print.number",p.reference(),locale),printField(payment?"voucher.print.paymentDate":"voucher.print.receiptDate",date,locale),printField("voucher.print.branch",d.branch(),locale)),
            label(payment?"voucher.print.payeeDetails":"voucher.print.payerDetails",locale),
            List.of(printField("voucher.print.name",p.client(),locale),printField("voucher.print.clientNumber",p.clientNumber(),locale),printField("loan.loanId",p.loanNumber(),locale),printField("voucher.print.phone","",locale),printField("voucher.print.email","",locale)),
            label(payment?"voucher.print.paymentHeading":"voucher.print.receiptDetails",locale),details,
            payment?List.of(label("voucher.print.no",locale),label("voucher.print.particulars",locale),label("voucher.print.ledger",locale),label("accounting.debit",locale)+" (TZS)",label("accounting.credit",locale)+" (TZS)"):List.of(label("voucher.print.no",locale),label("voucher.print.particulars",locale),label("voucher.amount",locale)+" (TZS)"),
            payment?new float[]{.055f,.26f,.325f,.18f,.18f}:new float[]{.06f,.74f,.20f},rows,
            label("voucher.print.amountWords",locale),VoucherPdfService.amountInWords(p.amount(),locale),totals,label("voucher.print.narration",locale),label("recording.document."+p.kind(),locale)+"\n"+Objects.toString(p.notes(),"")+"\n"+label("voucher.evidence",locale)+": "+Objects.toString(p.evidence(),"")+"\n"+label("recording.balanceAfter",locale)+": "+statementMoney(p.principalBalance(),locale)+" TZS",
            label("voucher.print.postingRecord",locale),posting,label("voucher.page",locale),label("voucher.continued",locale),logo,
            label("voucher.print.method",locale),List.of(printField("voucher.print.method.CASH","false",locale),printField("voucher.print.method.BANK","false",locale),printField("voucher.print.method.CHEQUE","false",locale),printField("voucher.print.method.MOBILE_MONEY","false",locale)));
    }
    private Field printField(String key,String value,Locale locale){return new Field(label(key,locale),Objects.toString(value,""));}
    private Document topUpDocument(TopUpPosting p,Detail d,Locale locale){
        return topUpDocument(p,d,locale,null,new com.sacco.mvp.accounting.charges.dto.LoanChargeDtos.Plan(null,"","",List.of(),true,""));
    }
    private Document topUpDocument(TopUpPosting p,Detail d,Locale locale,Posting movement,com.sacco.mvp.accounting.charges.dto.LoanChargeDtos.Plan chargePlan){
        var lines=new ArrayList<String>();lines.add(label("recording.loan",locale)+": "+p.loanNumber());lines.add(label("recording.topUp.source",locale)+": "+p.sourceNumber());
        lines.add(label("recording.client",locale)+": "+d.loan().client()+" / "+d.loan().clientNumber());lines.add(label("voucher.date",locale)+": "+com.sacco.mvp.service.ApplicationTimestamps.date(p.date()));
        lines.add(label("recording.topUp.newPrincipal",locale)+": TZS "+statementMoney(d.loan().principal(),locale));
        lines.add(label("recording.outstandingPrincipal",locale)+": TZS "+statementMoney(p.principal(),locale));lines.add(label("recording.dueInterest",locale)+": TZS "+statementMoney(p.interest(),locale));
        lines.add(label("recording.topUp.settlement",locale)+": TZS "+statementMoney(p.principal().add(p.interest()).add(p.sourceCharges()),locale));lines.add(label("recording.topUp.excluded",locale)+": TZS "+statementMoney(p.excludedInterest(),locale));
        lines.add(label("charges.sourceSettlement",locale)+": TZS "+statementMoney(p.sourceCharges(),locale));lines.add(label("charges.deductions",locale)+": TZS "+statementMoney(p.newDeductions(),locale));
        chargeFields(chargePlan,locale).forEach(f->lines.add(f.label()+": "+f.value()));
        lines.add(label("recording.topUp.cash",locale)+": TZS "+statementMoney(p.cash(),locale));lines.add(label("recording.topUp.internal",locale));
        lines.add(label("recording.topUp.agreement",locale)+": "+p.evidence());if(p.reversedBy()!=null)lines.add(label("recording.topUp.reversed",locale));
        if(movement!=null){lines.add(label("voucher.reference",locale)+": "+movement.reference());lines.add(label("recording.recordedBy",locale)+": "+movement.actor());
            if(movement.reversesId()!=null){lines.add(label("voucher.date",locale)+": "+com.sacco.mvp.service.ApplicationTimestamps.date(movement.date()));lines.add(label("repayment.reason",locale)+": "+movement.notes());lines.add(label("recording.topUp.correctionEvidence",locale)+": "+movement.evidence());}}
        lines.add(label("recording.installment",locale)+": TZS "+statementMoney(d.installment(),locale)+" / "+label("recording.frequency."+d.frequency(),locale));
        lines.add(label("recording.contractInterest",locale)+": TZS "+statementMoney(d.contractualInterest(),locale));
        if(!"AMOUNT".equals(d.interestEntry())){var percent=java.text.NumberFormat.getPercentInstance(locale);percent.setMaximumFractionDigits(4);lines.add(label("recording.rate",locale)+": "+percent.format(d.rate())+" "+label("CUSTOM".equals(d.loanMode())?"recording.basis."+d.interestBasis():"recording.annual",locale));}
        lines.add(label("recording.method",locale)+": "+label("recording.method."+d.method(),locale));lines.add(label("loan.tenor.label",locale)+": "+("OPEN".equals(d.tenureUnit())?"":d.tenureValue()+" ")+label("recording.tenure."+d.tenureUnit(),locale));
        for(var row:d.schedule())lines.add(row.number()+" | "+com.sacco.mvp.service.ApplicationTimestamps.date(row.date())+" | "+label("recording.principal",locale)+": "+row.principal()+" | "+label("recording.interest",locale)+": "+row.interest()+" | TZS "+row.amount());
        return new Document(label(movement!=null && movement.reversesId()!=null?"recording.document."+movement.kind():"recording.topUp.breakdown",locale),d.institution(),d.branch(),"loan-top-up-"+p.loanNumber()+".pdf",lines);
    }
    private List<Field> chargeFields(com.sacco.mvp.accounting.charges.dto.LoanChargeDtos.Plan plan,Locale locale){
        if(plan.terms().isEmpty())return List.of();var fields=new ArrayList<Field>();
        fields.add(printField("charges.policyReference",plan.policyReference(),locale));fields.add(printField("charges.agreementReference",plan.agreementReference(),locale));
        for(var term:plan.terms()){
            String basis=term.isPercentageRate()?term.basisValue().movePointRight(2).stripTrailingZeros().toPlainString()+"%":"TZS "+term.basisValue().toPlainString();
            fields.add(printField("charges.kind."+term.kind(),label("charges.basis."+term.basis(),locale)+" "+basis+" / TZS "+statementMoney(term.amount(),locale)+" / "+label("charges.timing."+term.timing(),locale),locale));
            if(!term.provider().isBlank())fields.add(printField("charges.provider",term.provider()+" / "+term.verification(),locale));
            if(!term.evidence().isBlank())fields.add(printField("charges.supportingEvidence",term.evidence(),locale));
        }
        fields.add(printField("charges.managementTotal",statementMoney(plan.managementTotal(),locale),locale));fields.add(printField("charges.total",statementMoney(plan.total(),locale),locale));fields.add(printField("charges.deductions",statementMoney(plan.deductions(),locale),locale));return fields;
    }
    private Map<String,Object> chargeView(ChargeQuote quote,Locale locale){
        var plan=quote.plan();return Map.of("terms",quote.fields(),"supported",plan.supported(),"error",plan.error().isBlank()?"":label(plan.error(),locale),"errorField",chargeField(plan.error()));
    }

    private String chargeField(String error){
        return switch(error){
            case "charges.error.custom"->"loanMode";
            case "charges.error.insuranceLimit","charges.error.insuranceDuplicate","charges.error.insurance"->"insurancePremium";
            default->"";
        };
    }

    private String label(String key,Locale locale){return messages.getMessage(key,null,locale);}
    private String kind(jakarta.servlet.http.HttpServletRequest r){return r.getRequestURI().contains("loan-disbursements")?"DISBURSEMENT":r.getRequestURI().contains("loan-repayments")?"PAYMENT":"LOAN";}
    private void context(String kind,Model model){model.addAttribute("kind",kind);model.addAttribute("createClaim",kind.equals("LOAN")?"LOAN_RECORDING_CREATE":kind.equals("PAYMENT")?"LOAN_RECORDING_POST":null);model.addAttribute("base",kind.equals("LOAN")?"/finance/loan-records":kind.equals("DISBURSEMENT")?"/finance/loan-disbursements":"/finance/loan-repayments");}
    private String error(RuntimeException e){return e.getMessage()!=null && (e.getMessage().startsWith("penalty.error.") || e.getMessage().startsWith("simpleGroup.error.") || e.getMessage().startsWith("loanGroups.error.") || e.getMessage().startsWith("applications.error.") || e.getMessage().startsWith("kyc.error.") || e.getMessage().startsWith("credit.error.") || e.getMessage().startsWith("recording.error.") || e.getMessage().startsWith("repayment.error.") || e.getMessage().startsWith("voucher.error.") || e.getMessage().startsWith("charges.error.") || e.getMessage().startsWith("prepayment.error."))?e.getMessage():clientExitReason(e,"recording.error.terms");}

    private static String clientExitReason(RuntimeException failure,String fallback) {
        for (Throwable cause=failure;cause!=null;cause=cause.getCause()) {
            if (cause instanceof org.postgresql.util.PSQLException pg && pg.getServerErrorMessage()!=null
                && "client_exit_lending".equals(pg.getServerErrorMessage().getConstraint())) return "clientExit.error.lending";
        }
        return fallback;
    }

    @PostMapping("/loan-records/{id}/submit-for-review") public String submitForReview(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable UUID id,@RequestParam UUID requestKey,RedirectAttributes flash){
        try{groupApprovals.submit(a,id,requestKey);flash.addFlashAttribute("reviewSubmitted",true);}catch(IllegalArgumentException e){
            if("loanGroups.error.rule".equals(e.getMessage()))groupApprovals.waitForLoanSetup(a,id,false);
            flash.addFlashAttribute("groupError",error(e));
        }
        return "redirect:/finance/loan-records/"+id;
    }
    @PostMapping("/loan-records/{id}/review") public String decideGroupReview(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable UUID id,@RequestParam UUID approvalRequest,@RequestParam UUID requestKey,@RequestParam String decision,@RequestParam String reason,RedirectAttributes flash){
        try{groupApprovals.decide(a,id,approvalRequest,requestKey,decision,reason);flash.addFlashAttribute("recordingSaved",true);}catch(IllegalArgumentException e){flash.addFlashAttribute("groupError",error(e));flash.addFlashAttribute("reviewReason",reason);flash.addFlashAttribute("reviewRequestKey",requestKey);}
        return "redirect:/finance/loan-records/"+id;
    }

}
