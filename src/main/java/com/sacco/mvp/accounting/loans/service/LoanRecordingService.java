package com.sacco.mvp.accounting.loans.service;

import com.sacco.mvp.accounting.loans.dto.LoanRecordingDtos.*;
import com.sacco.mvp.accounting.loans.service.LoanRecordingEvidenceService.FieldValidation;
import com.sacco.mvp.accounting.charges.dto.LoanChargeDtos.FeeBalance;
import com.sacco.mvp.accounting.charges.dto.LoanChargeDtos.FeePayment;
import com.sacco.mvp.accounting.charges.dto.LoanChargeDtos.RecoveryBalance;
import com.sacco.mvp.accounting.charges.dto.LoanChargeDtos.RecoveryPayment;
import com.sacco.mvp.accounting.repayment.service.RepaymentAllocationCalculator;
import com.sacco.mvp.accounting.loans.repository.LoanRecordingRepository;
import com.sacco.mvp.accounting.loans.repository.LoanRecordingRepository.PayoffPosting;
import com.sacco.mvp.accounting.repository.VoucherRepository;
import com.sacco.mvp.accounting.service.GeneralLedgerService;
import com.sacco.mvp.domain.*;
import com.sacco.mvp.repository.*;
import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.service.*;
import com.sacco.mvp.support.ResourceTableSort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.annotation.*;
import tools.jackson.databind.ObjectMapper;
import java.math.*;
import java.time.*;
import java.util.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

@Service @RequiredArgsConstructor
public class LoanRecordingService {
    @Transactional
    public String validateStaffReview(AppUserPrincipal actor,UUID id) {
        authorize(actor,"CREATE");records.groupLoan(actor,id,false);
        var loan=loans.findById(id).orElseThrow();
        if(loan.getApplicantMemberId()!=null)check(records.client(actor,loan.getApplicantMemberId()).isPresent(),"client");
        check(loan.getFinancialSnapshot()!=null&&!loan.getFinancialSnapshot().isBlank(),"terms");
        LoanAmortizationCalculator.estimate(loan.getAmount(),loan.getTenorMonths(),schedules.parseSummary(loan.getFinancialSnapshot()));
        String kyc=loans.kycError(id,actor.getSaccoId(),actor.getStationId(),clock.today());
        if(kyc!=null)throw new IllegalArgumentException(kyc);
        var documents=reviewDocuments(actor,loan);
        var files=attachments.parse(loan.getAttachmentsJson()).stream().filter(file->!Boolean.TRUE.equals(file.get("superseded"))).toList();
        if(loan.getRequiredGuarantors()!=null&&loan.getRequiredGuarantors()>0) {
            if(loan.getApplicantMemberId()==null)check(simpleGroups.simple(actor,id)?simpleGroups.guaranteesReady(actor,id):records.personalGuaranteesReady(actor,id),"personalGuarantees");
            else if(documents.guarantorConsent())check(files.stream().anyMatch(f->"GUARANTOR_CONSENT".equals(f.get("documentPurpose")))||records.signedGroupApplication(actor,id)||records.recordedGuarantees(actor,id,loan.getRequiredGuarantors()),"guarantorConsent");
        }
        if(documents.required()){
            check(!files.isEmpty(),"requiredAttachments");
            for(var requirement:documents.documents())check(files.stream().anyMatch(file->requirement.id().toString().equals(file.get("requiredAttachmentId"))
                && file.get("size") instanceof Number size && size.longValue()>0 && BigDecimal.valueOf(size.longValue()).compareTo(requirement.maxSizeMb().multiply(BigDecimal.valueOf(1024L*1024L)))<=0),"requiredAttachments");
        }
        return write(documents);
    }
    private ReviewDocuments reviewDocuments(AppUserPrincipal actor,LoanApplication loan){
        var frozen=records.reviewDocumentPolicy(actor,loan.getId());
        if(frozen.isPresent()){
            if(!schedules.parseSummary(frozen.get()).containsKey("required"))return new ReviewDocuments(false,loan.getRequiredGuarantors()!=null&&loan.getRequiredGuarantors()>0,List.of());
            var policy=read(frozen.get(),ReviewDocuments.class);check(policy.documents()!=null&&policy.documents().size()<=10,"attachments");return policy;
        }
        if(loan.getLoanType()==LoanType.CUSTOMIZED_LOAN)return new ReviewDocuments(false,false,List.of());
        var product=products.documentReviewProduct(loan.getLoanProductSettingId(),actor.getSaccoId()).orElseThrow(()->new AccessDeniedException("Product unavailable"));
        boolean required=product.isApplicantAttachmentRequired();
        var definitions=required?records.reviewDocumentDefinitions(actor,product.getId()):List.<com.sacco.mvp.clients.applications.dto.ClientApplicationDtos.Requirement>of();
        check(definitions.size()<=10,"attachments");
        return new ReviewDocuments(required,required&&loan.getRequiredGuarantors()!=null&&loan.getRequiredGuarantors()>0,definitions);
    }
    @Transactional public void withdrawGroup(AppUserPrincipal a,UUID id,UUID key,String state,String terms,String reason){
        authorize(a,"CREATE");accounting.requireActor(a,"GROUP_LENDING_UPDATE");check(key!=null,"request");text(reason,500,true);
        var loan=records.groupLoan(a,id,true);check("WITHDRAWN".equals(loan.status())||loan.status().equals(state)&&loan.termsHash().equals(terms),"changed");records.withdrawGroup(a,loan,key,reason,clock.now());event(a,id,"GROUP_APPLICATION_WITHDRAWN",Map.of("reason",reason.strip(),"request",key));
    }
    @Transactional(readOnly=true) public boolean groupWithdrawalAvailable(AppUserPrincipal a,UUID id){authorize(a,"VIEW");return records.groupWithdrawalAvailable(a,id);}
    public void requireGroupRepaymentAccess(AppUserPrincipal a){accounting.requireActor(a,"GROUP_LENDING_POST");}
    @Transactional(readOnly=true) public boolean jointGroupReceipt(AppUserPrincipal a,UUID party){authorize(a,"VIEW");return simpleGroups.partyContract(a,party);}
    @Transactional(readOnly=true) public boolean retiredGroup(AppUserPrincipal a,UUID id){authorize(a,"VIEW");return records.retiredGroup(a,id);}
    @Transactional(readOnly=true) public boolean retiredGroupForFunding(AppUserPrincipal a,UUID id){accounting.requireActor(a,"DISBURSEMENT_QUEUE_VIEW");return records.retiredGroup(a,id);}
    private final LoanRecordingRepository records;
    private final LoanApplicationRepository loans;
    private final LoanProductSettingRepository products;
    private final ApplicationNumberService numbers;
    private final RepaymentScheduleService schedules;
    private final LoanRepaymentLedgerService repayments;
    private final GeneralLedgerService accounting;
    private final VoucherRepository periods;
    private final ObjectMapper json;
    private final ApplicationClock clock;
    private final AuditService audit;
    private final LoanAttachmentService attachments;
    private final LoanDisbursementNumberService disbursementNumbers;
    private final WorkflowRoutingService routing;
    private final ManagerReviewRepository reviews;
    private final com.sacco.mvp.accounting.repayment.service.RepaymentPolicyService repaymentPolicies;
    private final com.sacco.mvp.accounting.charges.service.LoanChargeService charges;
    private final LoanProductAccountService productAccounts;
    private final com.sacco.mvp.grouplending.service.GroupSharedLoanService sharedLoans;
    private final com.sacco.mvp.grouplending.service.SharedCreditExposureService sharedCredit;
    private final com.sacco.mvp.grouplending.service.SimpleGroupLoanService simpleGroups;
    private final LoanRecordingEvidenceService evidence;
    private final LoanQualificationPolicyService qualificationPolicies;
    private final org.springframework.transaction.PlatformTransactionManager transactions;
    private final com.sacco.mvp.service.OutboxService outbox;
    private final com.sacco.mvp.accounting.penalties.service.PenaltyPolicyService penalties;

    @Transactional(readOnly=true)
    public Map<String,Object> penaltyTerms(AppUserPrincipal actor,RecordForm form,UUID editId) {
        if(editId!=null) {
            requireEditable(actor,editId);
            if(!hasPenaltyAgreement(loans.findById(editId).orElseThrow()))return Map.of();
        }
        var policy=penalties.forRecording(actor,form,false);
        if(policy==null)return Map.of();
        var terms=policy.terms();
        return Map.of("policy",Long.toString(policy.policy()),"scope",terms.scope(),"method",terms.method(),
            "value",terms.value().stripTrailingZeros().toPlainString(),"basis",Objects.toString(terms.basis(),""),
            "graceDays",terms.graceDays(),"repeat",terms.repeat(),"cap",terms.cap()==null?"":terms.cap().toPlainString());
    }

    private static final BigDecimal ZERO=new BigDecimal("0.00");
    private boolean hasPenaltyAgreement(LoanApplication loan) {
        return schedules.parseSummary(loan.getFinancialSnapshot()).containsKey("penalty");
    }
    @Transactional(readOnly=true)
    public boolean outsidePortfolio(AppUserPrincipal actor,UUID loan) {
        try { accounting.requirePortfolioLoan(actor,loan); return false; }
        catch (com.sacco.mvp.security.MissingPermissionException denied) { return true; }
    }

    public void requireFundingView(AppUserPrincipal actor, LoanApplication loan) {
        if(loan.getStatus()==LoanStatus.READY_FOR_DISBURSEMENT)
            accounting.requireActor(actor,actor.getClaims().contains("DISBURSEMENT_QUEUE_VIEW")?"DISBURSEMENT_QUEUE_VIEW":"DISBURSEMENT_QUEUE_DISBURSE");
        else accounting.requirePortfolioLoan(actor,loan.getId());
    }

    public void authorize(AppUserPrincipal actor,String action){accounting.requireActor(actor,"LOAN_RECORDING_"+action);}

    void validateDirectProduct(AppUserPrincipal actor,UUID productId) {
        check(productId!=null,"directProduct");
        var product=products.findByIdAndSaccoId(productId,actor.getSaccoId())
            .orElseThrow(()->new IllegalArgumentException("recording.error.directProduct"));
        check(product.isAvailableForApplications() && !product.isCustomRecordingConfiguration()
            && product.getLoanType()!=LoanType.CUSTOMIZED_LOAN
            && Objects.requireNonNullElse(product.getGuarantorsRequired(),0)==0
            && !product.isCollateralRequired() && !product.isApplicantAttachmentRequired()
            && !product.isDisbursementProofRequired(),"directProduct");
    }

    void validateDirectSubmission(AppUserPrincipal actor,UUID loanId,UUID productId) {
        validateDirectProduct(actor,productId);
        var loan=loans.findById(loanId).orElseThrow();
        if(loan.getApplicantMemberId()==null || loan.getTopUpSourceLoanId()!=null || records.memberGroupForLoan(actor,loanId).isPresent())
            throw new IllegalArgumentException("loanGroups.error.directLoan");
        var policy=schedules.parseSummary(loan.getPolicySnapshot());
        check(Objects.requireNonNullElse(loan.getRequiredGuarantors(),0)==0 && !Boolean.TRUE.equals(policy.get("collateralRequired"))
            && !Boolean.TRUE.equals(policy.get("disbursementProofRequired")) && charges.pending(loan).isEmpty(),"directProduct");
    }

    @Transactional(readOnly=true)
    public Map<String,String> collectionOptions(AppUserPrincipal a,UUID productId,LocalDate date) {
        authorize(a,"CREATE");
        check(date==null || !date.isAfter(clock.today()),"date");
        var product=products.findByIdAndSaccoId(productId,a.getSaccoId())
            .orElseThrow(()->new IllegalArgumentException("recording.error.product"));
        return charges.collectionOptions(a,product,date);
    }

    @Transactional(readOnly=true)
    public Optional<LocalDate> proposedInterestChange(AppUserPrincipal actor,UUID loan) {
        authorize(actor,"VIEW");
        accounting.requireActor(actor,"LOAN_INTEREST_TERMS_UPDATE");
        accounting.requirePortfolioLoan(actor,loan);
        records.record(actor,loan,false);
        return repayments.proposedInterestChange(loan,actor);
    }

    @Transactional
    public boolean recordInterestChange(AppUserPrincipal actor,UUID loan,UUID request,LocalDate effectiveDate,
                                        EarlyPayoffInterest payoff,String approval,org.springframework.web.multipart.MultipartFile agreement) {
        authorize(actor,"VIEW");
        accounting.requireActor(actor,"LOAN_INTEREST_TERMS_UPDATE");
        accounting.requirePortfolioLoan(actor,loan);
        records.record(actor,loan,true);
        check(approval!=null && !approval.isBlank() && approval.length()<=160,"input");
        if (agreement==null || agreement.isEmpty() || agreement.getSize()>10L*1024*1024) {
            throw new IllegalArgumentException("prepayment.error.signedAmendment");
        }
        String fingerprint;
        try {
            byte[] pdf=agreement.getBytes();
            if (pdf.length<5 || !"%PDF-".equals(new String(pdf,0,5,StandardCharsets.US_ASCII))) {
                throw new IllegalArgumentException("prepayment.error.signedAmendment");
            }
            fingerprint=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(pdf));
        } catch (java.io.IOException | java.security.NoSuchAlgorithmException e) {
            throw new IllegalArgumentException("prepayment.error.signedAmendment",e);
        }
        boolean applied=repayments.recordInterestChange(loan,actor,request,effectiveDate,payoff,fingerprint,approval.strip());
        if (applied) {
            var application=loans.findById(loan).orElseThrow();
            application.setAttachmentsJson(attachments.store(loan,List.of(agreement),application.getAttachmentsJson(),"STAFF_ATTACHMENT"));
        }
        return applied;
    }

    @Transactional(readOnly=true)
    public Optional<PayoffPosting> latestPayoff(AppUserPrincipal actor,UUID loan) {
        authorize(actor,"VIEW");
        accounting.requirePortfolioLoan(actor,loan);
        records.record(actor,loan,false);
        return records.latestPayoff(actor,loan);
    }

    @Transactional(readOnly=true)
    public List<Choice> payoffAccounts(AppUserPrincipal actor,String purpose,String search,int page) {
        authorize(actor,"POST");
        accounting.requireActor(actor,"ACCOUNTING_BUSINESS_CREATE");
        check(Set.of("PAYOFF_MONEY","PAYOFF_PAYABLE").contains(purpose) && search.length()<=100 && page>=0 && page<=10000,"filter");
        return records.accounts(actor,purpose,search,page);
    }

    @Transactional
    public PayoffPosting postMonthlyPayoff(AppUserPrincipal actor,UUID loan,UUID key,LocalDate date,long sequence,
            BigDecimal cash,BigDecimal refund,UUID moneyAccount,UUID payableAccount,String reference) {
        authorize(actor,"POST");
        accounting.requireActor(actor,"ACCOUNTING_BUSINESS_CREATE");
        check(key!=null && date!=null,"request");
        nonnegativeMoney(cash);nonnegativeMoney(refund);text(reference,100,cash.signum()>0);
        String evidence=reference==null?"":reference.strip();
        String requestHash=hash(Arrays.asList(loan,date,sequence,cash,refund,moneyAccount,payableAccount,reference));
        records.lockRequest(actor,key);
        records.record(actor,loan,true);
        var retry=records.payoffRequest(actor,key);
        if (retry.isPresent()) return matchPayoffRetry(retry.get(),actor,loan,requestHash);
        var quote=repayments.settlementQuote(loan,actor,date);
        check(quote.monthly() && quote.sequence()==sequence && quote.total().compareTo(cash)==0 && quote.refundDue().compareTo(refund)==0,"payoffChanged");
        check((cash.signum()>0)==(moneyAccount!=null) && (refund.signum()>0)==(payableAccount!=null),"account");
        var linked=productAccounts.required(actor,loan);
        records.account(actor,linked.principalId(),"PRINCIPAL");
        records.account(actor,linked.interestId(),"INTEREST");
        if (moneyAccount!=null) records.account(actor,moneyAccount,"PAYOFF_MONEY");
        if (payableAccount!=null) records.account(actor,payableAccount,"PAYOFF_PAYABLE");
        var chargeBalance=charges.balance(actor,loan,date);
        check(chargeBalance.outstanding().compareTo(quote.charges())==0,"payoffChanged");
        UUID period=periods.period(actor.getSaccoId(),date,actor.getMemberId(),clock.now());
        UUID source=UUID.randomUUID();
        BigDecimal returned=quote.interestCredit().add(refund);
        boolean financial=quote.principal().add(quote.interest()).add(quote.charges()).add(returned).signum()>0;
        UUID journal=financial?UUID.randomUUID():null;
        var now=clock.now();
        var lines=new ArrayList<Object[]>();
        if (journal!=null) {
            records.payoffJournal(actor,journal,source,key,date,requestHash,period,evidence,"Full loan payoff",null,now);
            lines.addAll(charges.collect(actor,loan,"COLLECT",quote.charges(),date,journal,null,evidence,"Full loan payoff"));
        }
        var movement=repayments.closeMonthlyLoan(loan,actor,source,key,date,sequence,cash,quote.charges());
        check(returned.compareTo(movement.getInterestReturned())==0 && quote.interest().compareTo(movement.getInterestAmount())==0,"payoffChanged");
        records.insertPayoff(actor,source,loan,movement.getId(),journal,date,key,requestHash,now,null,linked.principalId(),
            linked.interestId(),moneyAccount,payableAccount,cash,quote.charges(),refund);
        if (journal!=null) {
            addPayoffLine(lines,moneyAccount,cash,true);
            addPayoffLine(lines,linked.interestId(),returned,true);
            addPayoffLine(lines,linked.principalId(),movement.getPrincipalAmount(),false);
            addPayoffLine(lines,linked.interestId(),movement.getInterestAmount(),false);
            addPayoffLine(lines,payableAccount,refund,false);
            records.lines(actor,journal,lines);
            charges.recordRecoveryPayments(actor,journal,charges.allocateRecovery(actor,charges.recoveryBalances(actor,loan,date),movement.getPrincipalAmount()));
            records.postJournal(actor,journal,now);
        }
        event(actor,source,"LOAN_PAYOFF_POSTED",Map.of("loan",loan,"cash",cash,"interestReturned",returned,"refund",refund));
        return records.payoffRequest(actor,key).orElseThrow();
    }

    @Transactional
    public PayoffPosting reverseMonthlyPayoff(AppUserPrincipal actor,UUID loan,UUID originalId,UUID key,LocalDate date,String reason) {
        authorize(actor,"REVERSE");
        accounting.requireActor(actor,"ACCOUNTING_BUSINESS_REVERSE");
        check(key!=null && date!=null,"request");
        text(reason,500,true);
        String requestHash=hash(List.of(loan,originalId,date,reason));
        records.lockRequest(actor,key);
        records.record(actor,loan,true);
        var retry=records.payoffRequest(actor,key);
        if (retry.isPresent()) return matchPayoffRetry(retry.get(),actor,loan,requestHash);
        var original=records.lockPayoff(actor,loan,originalId);
        check(original.reversedBy()==null && original.reverses()==null && original.refundVoucher()==null && !original.actor().equals(actor.getMemberId()),"payoffCorrection");
        check(original.lastRefundDate()==null || !date.isBefore(original.lastRefundDate()),"date");
        UUID period=periods.period(actor.getSaccoId(),date,actor.getMemberId(),clock.now());
        UUID source=UUID.randomUUID(),journal=original.journal()==null?null:UUID.randomUUID();
        var now=clock.now();
        if (journal!=null) {
            records.payoffJournal(actor,journal,source,key,date,requestHash,period,originalId.toString(),reason,original.journal(),now);
            charges.undoCollections(actor,original.journal(),journal,null,date,originalId.toString(),reason);
            records.lines(actor,journal,records.reversedLines(original.journal()));
            charges.reverseRecovery(actor,original.journal(),journal,"RECOVER","UNDO_RECOVERY");
        }
        var movement=repayments.undoMonthlyPayoff(loan,original.transaction(),actor,source,key,date,reason,original.charges(),original.cash(),original.refund());
        records.insertPayoff(actor,source,loan,movement.getId(),journal,date,key,requestHash,now,originalId,original.principalAccount(),
            original.interestAccount(),original.moneyAccount(),original.payableAccount(),original.cash(),original.charges(),original.refund());
        if (journal!=null) records.postJournal(actor,journal,now);
        event(actor,source,"LOAN_PAYOFF_REVERSED",Map.of("loan",loan,"original",originalId,"reason",reason));
        return records.payoffRequest(actor,key).orElseThrow();
    }

    private static PayoffPosting matchPayoffRetry(PayoffPosting posting,AppUserPrincipal actor,UUID loan,String requestHash) {
        check(posting.loan().equals(loan) && posting.actor().equals(actor.getMemberId()) && posting.hash().equals(requestHash),"retry");
        return posting;
    }

    private static void addPayoffLine(List<Object[]> lines,UUID account,BigDecimal value,boolean debit) {
        if (value.signum()>0) lines.add(new Object[]{account,debit?value:ZERO,debit?ZERO:value});
    }
    @Transactional(readOnly=true)
    public List<Choice> repaymentLoans(AppUserPrincipal a,UUID client,String search,int page){
        authorize(a,"VIEW");authorize(a,"POST");check(client!=null && search!=null && search.length()<=100 && page>=0 && page<=10000,"filter");
        accounting.requirePortfolioClient(a,client);
        return records.repaymentLoans(a,client,search,page,clock.today()).stream().map(l->new Choice(l.id(),l.number()+" - "+l.product(),l.status())).toList();
    }
    @Transactional(readOnly=true) public LoanRow receiptLoan(AppUserPrincipal a,UUID id){authorize(a,"VIEW");accounting.requirePortfolioLoan(a,id);return records.loan(a,id,clock.today());}
    @Transactional(readOnly=true)
    public Optional<LoanProductAccountService.Accounts> linkedAccounts(AppUserPrincipal a,UUID loan){authorize(a,"VIEW");accounting.requirePortfolioLoan(a,loan);records.record(a,loan,false);return productAccounts.find(a,loan);}
    @Transactional
    public void linkExistingProductAccounts(AppUserPrincipal a,UUID loan){
        authorize(a,"POST");records.record(a,loan,true);var application=loans.findById(loan).orElseThrow();
        check(Set.of(LoanStatus.DISBURSED,LoanStatus.PAR,LoanStatus.DEFAULTED).contains(application.getStatus()),"state");
        productAccounts.bind(a,loan,application.getLoanProductSettingId(),records.principalAccount(loan),"EXISTING_LOAN");
    }
    @Transactional(readOnly=true) public Optional<UUID> receiptForPosting(AppUserPrincipal a,UUID id){authorize(a,"VIEW");return records.receiptForPosting(a,id);}
    @Transactional(readOnly=true) public Choice receiptClient(AppUserPrincipal a,UUID id){
        authorize(a,"VIEW");
        accounting.requirePortfolioClient(a,id);
        var client=statementClient(a,id);
        return new Choice(id,client.number()+" - "+client.name(),client.kind());
    }
    @Transactional(readOnly=true) public Choice receiptInterestAccount(AppUserPrincipal a,UUID id){authorize(a,"VIEW");return records.account(a,id,"INTEREST",false);}
    @Transactional(readOnly=true) public Choice receiptPrincipalAccount(AppUserPrincipal a,UUID loan){authorize(a,"VIEW");accounting.requirePortfolioLoan(a,loan);records.loan(a,loan,clock.today());return records.account(a,records.principalAccount(loan),"PRINCIPAL",false);}
    @Transactional(readOnly=true) public Choice receiptMoneyAccount(AppUserPrincipal a,UUID id){authorize(a,"VIEW");return records.account(a,id,"MONEY",false);}
    @Transactional(readOnly=true)
    public List<Choice> memberReceiptAccounts(AppUserPrincipal a,String search,int page) {
        authorizeMemberGroup(a,"LOAN_RECORDING_POST");
        accounting.requireActor(a,"GROUP_LENDING_POST");
        check(search!=null && search.length()<=100 && page>=0 && page<=10000,"filter");
        return records.accounts(a,"MONEY",search.strip(),page);
    }
    @Transactional(readOnly=true)
    public com.sacco.mvp.accounting.repayment.dto.RepaymentPolicyDtos.Policy receiptDefaults(AppUserPrincipal a,com.sacco.mvp.accounting.dto.VoucherDtos.Form form){authorize(a,"POST");var policy=repaymentPolicies.effective(a,form.getEffectiveDate()==null?clock.today():form.getEffectiveDate(),false);form.setInterestAccountId(null);return policy;}
    @Transactional(propagation=Propagation.MANDATORY)
    public void lockReceiptLoans(AppUserPrincipal a,List<UUID> ids,UUID client){authorize(a,"VIEW");check(ids!=null && !ids.isEmpty() && ids.size()<=50 && new HashSet<>(ids).size()==ids.size(),"request");check(records.lockReceiptLoans(a,ids,client).size()==ids.size(),"client");}
    @Transactional(readOnly=true)
    public Map<UUID,ReceiptInstalment> receiptInstalments(AppUserPrincipal actor, List<UUID> ids,Map<UUID,ReceiptInstalment> expected) {
        authorize(actor, "VIEW");
        check(!ids.isEmpty() && ids.size() <= 1000, "request");
        check(expected!=null && expected.size()<=ids.size(),"request");
        return records.receiptInstalments(actor,ids,expected,accounting.portfolioOfficer(actor));
    }
    @Transactional(readOnly=true)
    public List<ReceiptEntryLoan> receiptEntryLoans(AppUserPrincipal actor, String search, List<String> numbers) {
        authorize(actor, "VIEW");
        check(search != null && search.length() <= 100 && numbers.size() <= 1000, "request");
        if(actor.getClaims().contains("GROUP_LENDING_POST"))requireGroupRepaymentAccess(actor);
        return records.receiptEntryLoans(actor, search.strip(), numbers, clock.today(),accounting.portfolioOfficer(actor));
    }

    @Transactional(readOnly=true)
    public List<ReceiptLoan> receiptLoans(AppUserPrincipal a,List<UUID> ids,LocalDate date){authorize(a,"VIEW");check(ids!=null && ids.size()<=50 && date!=null,"request");if(ids.isEmpty())return List.of();var found=records.receiptLoans(a,ids,date,accounting.portfolioOfficer(a));if(found.size()!=new HashSet<>(ids).size())throw new AccessDeniedException("Loan unavailable");return found;}
    @Transactional(readOnly=true)
    public List<AllocationPreview> receiptPreview(AppUserPrincipal a,com.sacco.mvp.accounting.dto.VoucherDtos.Form f){
        return previewCollections(a,f.getRows().stream().map(r->new CollectionAmount(r.getLoanId(),f.getClientId(),r.getAmount())).toList(),f.getEffectiveDate(),f.getMoneyAccountId());
    }
    /** Each request supplies its expected borrower; group orchestration verifies cycle ownership separately. */
    @Transactional(readOnly=true)
    public List<AllocationPreview> previewCollections(AppUserPrincipal a,List<CollectionAmount> amounts,LocalDate date,UUID moneyAccount){
        authorize(a,"POST");check(amounts!=null && !amounts.isEmpty() && amounts.size()<=50 && date!=null && !date.isAfter(clock.today()),"request");
        check(amounts.stream().allMatch(r->r!=null && r.loanId()!=null && r.clientId()!=null) && amounts.stream().map(CollectionAmount::loanId).distinct().count()==amounts.size(),"request");
        amounts.forEach(r->money(r.amount()));
        var contexts=receiptLoans(a,amounts.stream().map(CollectionAmount::loanId).toList(),date).stream().collect(java.util.stream.Collectors.toMap(ReceiptLoan::id,java.util.function.Function.identity()));
        records.account(a,moneyAccount,"MONEY",false);var result=new ArrayList<AllocationPreview>();repaymentPolicies.effective(a,date,false);
        for(var row:amounts){var loan=contexts.get(row.loanId());
            check(loan.principalAccountId()!=null && loan.interestAccountId()!=null,"loanAccountsMissing");check(loan.principalAccount()!=null && loan.interestAccount()!=null,"productAccountsInvalid");
            check(loan.clientId()!=null && loan.clientId().equals(row.clientId()),"client");check(Set.of("DISBURSED","PAR","DEFAULTED").contains(loan.status()),"state");
            check(loan.disbursed()!=null && !date.isBefore(loan.disbursed()) && (loan.lastPayment()==null || !date.isBefore(loan.lastPayment())),"date");
            if (row.amount().compareTo(loan.outstandingPrincipal().add(loan.dueInterest()).add(loan.charges()))>=0) {
                repayments.previewPayment(loan.id(),a,date,row.amount(),List.of(),loan.charges());
            }
            var allocation=chargeAllocation(row.amount(),loan.dueInterest(),loan.outstandingPrincipal(),loan.charges());
            var recovered=charges.allocateRecovery(a,charges.recoveryBalances(a,loan.id(),date),allocation.principal()).stream()
                .map(RecoveryPayment::amount).reduce(ZERO,BigDecimal::add);
            result.add(new AllocationPreview(allocation.principal(),allocation.interest(),allocation.principalBalance(),allocation.charges(),recovered,
                allocation.charges().subtract(loan.charges().subtract(loan.penalties())).max(ZERO)));
        }
        return result;
    }
    @Transactional(readOnly=true)
    public List<com.sacco.mvp.accounting.dto.VoucherDtos.LoanReceiptRow> sharedReceiptRows(AppUserPrincipal a,List<com.sacco.mvp.accounting.dto.VoucherDtos.LoanReceiptRow> rows,boolean preview,String payer){authorize(a,preview?"POST":"VIEW");return sharedLoans.receiptRows(a,rows,preview,payer);}
    public List<com.sacco.mvp.accounting.dto.VoucherDtos.LoanReceiptRow> postedReceiptRecoveries(AppUserPrincipal a,
            List<com.sacco.mvp.accounting.dto.VoucherDtos.LoanReceiptRow> rows){
        var amounts=charges.recoveredAmounts(a,rows.stream().map(r->r.postingId()).filter(Objects::nonNull).distinct().toList());
        return rows.stream().map(row->row.withRecoveredFees(row.postingId()==null?ZERO:amounts.getOrDefault(row.postingId(),ZERO))).toList();
    }

    public record StagedReceipt(LoanRepaymentLedgerService.PaymentPreview debt,List<FeeBalance> feesBefore,List<FeePayment> feePayments,
                                List<RecoveryBalance> recoveryBefore,List<RecoveryPayment> recoveries) {}

    @Transactional(readOnly=true)
    public StagedReceipt stagedReceiptPreview(AppUserPrincipal actor,UUID loan,LocalDate date,BigDecimal amount,
            List<LoanRepaymentLedgerService.StagedPayment> prior,List<FeePayment> priorFees,List<RecoveryPayment> priorRecovery){
        authorize(actor,"POST");
        var stagedByTerm=new HashMap<UUID,BigDecimal>();
        priorFees.forEach(payment->stagedByTerm.merge(payment.termId(),payment.amount(),BigDecimal::add));
        List<FeeBalance> balances=charges.collectionBalances(actor,loan,date).stream()
            .map(fee->new FeeBalance(fee.termId(),fee.accountId(),fee.outstanding().subtract(stagedByTerm.getOrDefault(fee.termId(),ZERO)).setScale(2)))
            .toList();
        check(balances.stream().noneMatch(fee->fee.outstanding().signum()<0),"state");
        var outstanding=balances.stream().map(FeeBalance::outstanding).reduce(ZERO,BigDecimal::add);
        var split=repayments.previewPayment(loan,actor,date,amount,prior,outstanding);
        var remaining=split.charges();
        var payments=new ArrayList<FeePayment>();
        for(var balance:balances){
            var paid=remaining.min(balance.outstanding()).setScale(2);
            if(paid.signum()>0)payments.add(new FeePayment(balance.termId(),balance.accountId(),paid));
            remaining=remaining.subtract(paid);
        }
        var stagedRecoveryByTerm=new HashMap<UUID,BigDecimal>();
        priorRecovery.forEach(payment->stagedRecoveryByTerm.merge(payment.termId(),payment.amount(),BigDecimal::add));
        var recovery=charges.recoveryBalances(actor,loan,date).stream().map(balance->new RecoveryBalance(balance.termId(),balance.kind(),balance.accountId(),
            balance.holdingAccountId(),balance.outstanding().subtract(stagedRecoveryByTerm.getOrDefault(balance.termId(),ZERO)).setScale(2),balance.startsOn())).toList();
        check(recovery.stream().noneMatch(balance->balance.outstanding().signum()<0),"state");
        return new StagedReceipt(split,balances,List.copyOf(payments),recovery,charges.allocateRecovery(actor,recovery,split.principal()));
    }
    @Transactional(readOnly=true)
    public Page<BranchLoan> branchLoans(com.sacco.mvp.branches.service.BranchService.ReadScope scope,String search,String sort,int page) {
        scope.require(com.sacco.mvp.domain.UserClaim.LOAN_RECORDING_VIEW);
        if(search==null || search.length()>100 || page<0 || page>10000) throw new IllegalArgumentException("branches.error.filter");
        var rows=records.branchLoans(scope.institution(),scope.branch().id(),search.strip().toLowerCase(java.util.Locale.ROOT),sort,page,scope.portfolioOfficer());
        return new Page<>(rows.stream().limit(25).toList(),page,rows.size()>25);
    }

    @Transactional(readOnly=true)
    public BranchLoan branchLoan(com.sacco.mvp.branches.service.BranchService.ReadScope scope,UUID id) {
        scope.require(com.sacco.mvp.domain.UserClaim.LOAN_RECORDING_VIEW);
        accounting.requirePortfolioLoan(scope,id);
        return records.branchLoan(scope.institution(),scope.branch().id(),id)
            .orElseThrow(() -> new org.springframework.security.access.AccessDeniedException("Loan unavailable"));
    }

    @Transactional(readOnly=true)
    public Page<LoanRow> list(AppUserPrincipal a,Filter f){authorize(a,"VIEW");filter(f,false);var rows=records.registerLoans(a,f,clock.today(),26,f.page()*25,accounting.portfolioOfficer(a));return new Page<>(rows.stream().limit(25).toList(),f.page(),rows.size()>25);}
    @Transactional(readOnly=true)
    public Page<Posting> register(AppUserPrincipal a,String kind,Filter f){authorize(a,"VIEW");filter(f,true);kind(kind);var rows=records.posts(a,kind,f,26,f.page()*25,accounting.portfolioOfficer(a));return new Page<>(rows.stream().limit(25).toList(),f.page(),rows.size()>25);}
    @Transactional(readOnly=true)
    public Page<LedgerClient> clientLedgers(AppUserPrincipal actor,String search,int page){
        authorize(actor,"VIEW");
        check(search!=null && search.length()<=100 && page>=0 && page<=10000,"filter");
        var rows=records.clientLedgers(actor,search,page,clock.today(),accounting.portfolioOfficer(actor));
        return new Page<>(rows.stream().limit(25).toList(),page,rows.size()>25);
    }
    @Transactional(readOnly=true)
    public List<Choice> choices(AppUserPrincipal a,String category,String search,int page){authorize(a,"VIEW");check(search!=null && search.length()<=100 && page>=0 && page<=10000,"filter");return switch(category){
        case "clients"->records.clients(a,search,page,accounting.portfolioOfficer(a));case "ledger-clients"->records.ledgerClients(a,search,page,accounting.portfolioOfficer(a));case "products"->records.products(a,search,page,false);
        case "top-up-products"->{
            authorize(a,"CREATE");
            yield records.topUpEnabled(a.getSaccoId()) ? records.products(a,search,page,true) : List.of();
        }
        case "filter-products"->records.filterProducts(a,search,page);
        case "money"->records.accounts(a,"MONEY",search,page);case "principal"->records.accounts(a,"PRINCIPAL",search,page);case "interest"->records.accounts(a,"INTEREST",search,page);
        case "disbursement-clients"->records.loans(a,new Filter(search,null,null,"READY_FOR_DISBURSEMENT","newest",page,null),clock.today(),26,page*25,accounting.portfolioOfficer(a)).stream().map(l->new Choice(l.id(),l.clientNumber()+" - "+l.client()+" ("+l.number()+")",l.status())).toList();
        case "loans"->records.loans(a,new Filter(search,null,null,"","newest",page,null),clock.today(),26,page*25,accounting.portfolioOfficer(a)).stream().map(l->new Choice(l.id(),l.number()+" - "+l.product(),l.status())).toList();
        default->throw new IllegalArgumentException("recording.error.filter");};}
    @Transactional(readOnly=true)
    public Choice filterProduct(AppUserPrincipal a,UUID id){authorize(a,"VIEW");return records.filterProduct(a,id).orElseThrow(()->new IllegalArgumentException("recording.error.filter"));}
    @Transactional(readOnly=true)
    public Choice recordClient(AppUserPrincipal actor,UUID id) {
        authorize(actor,"CREATE");accounting.requirePortfolioClient(actor,id);return records.client(actor,id).orElseThrow(()->new AccessDeniedException("Client unavailable"));
    }
    @Transactional(readOnly=true)
    public Choice recordProduct(AppUserPrincipal a,UUID id){authorize(a,"CREATE");return records.filterProduct(a,id).orElseThrow(()->new IllegalArgumentException("recording.error.product"));}
    @Transactional(readOnly=true)
    public TopUpQuote topUpQuote(AppUserPrincipal a,UUID source,LocalDate date,UUID excluded){
        authorize(a,"VIEW");
        accounting.requirePortfolioLoan(a,source);
        return calculateTopUpQuote(a,source,date,excluded);
    }

    private TopUpQuote calculateTopUpQuote(AppUserPrincipal a,UUID source,LocalDate date,UUID excluded) {
        check(date!=null && !date.isAfter(clock.today()),"date");check(records.topUpEnabled(a.getSaccoId()),"topUpDisabled");
        var quote=records.topUpQuote(a,source,date,excluded==null);
        check(!repayments.monthlyPayoffRequired(source,a,date),"monthlyTopUp");
        charges.requireNoUnrecoveredFees(a,source);check(quote.principal().signum()>0,"topUpUnavailable");check(!records.pendingTopUp(source,excluded),"topUpPending");var b=charges.balance(a,source,LocalDate.MAX);check(b.lastDate()==null || !b.lastDate().isAfter(date),"date");return new TopUpQuote(quote.sourceId(),quote.sourceNumber(),quote.clientId(),quote.client(),date,quote.principal(),quote.interest(),quote.excludedInterest(),quote.sequence(),b.outstanding(),b.sequence());
    }
    @Transactional(readOnly=true)
    public Optional<TopUpQuote> disbursementTopUp(AppUserPrincipal a,UUID loan,LocalDate date){
        accounting.requireActor(a,"DISBURSEMENT_QUEUE_DISBURSE");records.record(a,loan,false);return records.topUpSource(a,loan).map(id->calculateTopUpQuote(a,id,date==null?clock.today():date,loan));
    }
    @Transactional(readOnly=true) public Optional<TopUpPosting> topUp(AppUserPrincipal a,UUID loan){authorize(a,"VIEW");accounting.requirePortfolioLoan(a,loan);records.record(a,loan,false);return records.topUp(a,loan);}
    @Transactional(readOnly=true) public Optional<TopUpPosting> sourceTopUp(AppUserPrincipal a,UUID loan){authorize(a,"VIEW");accounting.requirePortfolioLoan(a,loan);records.record(a,loan,false);return records.sourceTopUp(a,loan);}
    @Transactional(readOnly=true) public Optional<TopUpPosting> transactionTopUp(AppUserPrincipal a,UUID transaction){authorize(a,"VIEW");return records.transactionTopUp(a,transaction);}
    @Transactional(readOnly=true) public Optional<TopUpQuote> recordedTopUpQuote(AppUserPrincipal a,UUID loan){authorize(a,"VIEW");accounting.requirePortfolioLoan(a,loan);records.record(a,loan,false);return records.topUpSource(a,loan).map(id->topUpQuote(a,id,clock.today(),loan));}
    @Transactional
    public TopUpPosting reverseTopUp(AppUserPrincipal a,UUID loan,UUID key,LocalDate date,String reason,String evidence){
        authorize(a,"REVERSE");text(reason,500,true);text(evidence,500,true);check(key!=null && date!=null && !date.isAfter(clock.today()),"date");
        var original=records.topUp(a,loan).orElseThrow(()->new IllegalArgumentException("recording.error.topUpUnavailable"));
        var f=new PostForm();f.setLoanId(loan);f.setRequestKey(key);f.setEffectiveDate(date);f.setNotes(reason);f.setEvidence(evidence);f.setAmount(original.principal().add(original.interest()).add(original.cash()).add(original.sourceCharges()).add(original.newDeductions()));
        String hash=hash(f);records.lockRequest(a,key);var prior=records.topUpRequest(a,key,hash);if(prior.isPresent())return prior.get();
        records.lockTopUpPair(a,original.sourceId(),loan);original=records.topUp(a,loan).orElseThrow();
        check(original.reversedBy()==null,"reversal");check(!original.actorId().equals(a.getMemberId()),"checker");check(!date.isBefore(original.date()),"date");
        long sequence=records.topUpCorrectionSequence(a,original);UUID period=periods.period(a.getSaccoId(),date,a.getMemberId(),clock.now());
        UUID id=UUID.randomUUID(),journal=UUID.randomUUID();var now=clock.now();
        records.topUpJournal(a,id,journal,f,hash,period,original.journalId(),now);
        charges.undoCollections(a,original.journalId(),journal,original.id(),date,evidence,reason);
        charges.reverseAssessmentsForFunding(a,loan,key,date,evidence,reason);
        UUID transaction=repayments.undoRecordedTopUp(original.sourceId(),original.transactionId(),a,key,id,date,reason);
        var quote=new TopUpQuote(original.sourceId(),original.sourceNumber(),null,"",date,original.principal(),original.interest(),original.excludedInterest(),sequence,original.sourceCharges(),0);
        records.insertTopUp(a,id,original.sourceId(),original.id(),transaction,journal,f,hash,quote,original.id(),now,original.newDeductions());
        records.lines(a,journal,records.reversedLines(original.journalId()));
        var replacement=loans.findForDisbursement(loan).orElseThrow();replacement.setStatus(LoanStatus.DISBURSEMENT_REVERSED);replacement.setUpdatedAt(now);loans.saveAndFlush(replacement);
        repayments.refreshCancelledTopUp(loan,a);
        records.postJournal(a,journal,now);event(a,id,"LOAN_TOPUP_REVERSED",Map.of("loan",loan,"source",original.sourceId(),"reason",reason));
        return records.topUpRequest(a,key,hash).orElseThrow();
    }
    public record Quote(String product,BigDecimal rate,String method,String frequency,BigDecimal installment,BigDecimal interest,List<ScheduleRow> schedule,String tenureUnit,int tenureValue) {}
    public record TopUpPricing(Quote interest,ChargeQuote charges,LoanProductSetting.TopUpPercentageBasis basis) {}
    private AllocationPreview chargeAllocation(BigDecimal amount,BigDecimal interest,BigDecimal balance,BigDecimal fees){
        var fee=RepaymentAllocationCalculator.chargePortion(amount,interest,balance,fees);
        var i=amount.min(interest);var p=amount.subtract(i).subtract(fee);return new AllocationPreview(p,i,balance.subtract(p),fee);
    }
    @Transactional
    public UUID saveGroupDraft(AppUserPrincipal actor, RecordForm form,
                               List<org.springframework.web.multipart.MultipartFile> files,
                               org.springframework.web.multipart.MultipartFile agreement) {
        authorize(actor,"CREATE");
        check("GROUP".equals(form.getLoanFor()) && form.getRequestKey()!=null,"request");
        records.lockRequest(actor, form.getRequestKey());
        check(records.completedGroupLoanType(actor, form.getRequestKey()).isEmpty(), "state");
        if(resolveGroupLoanModel(actor, form, true, false)==GroupLoanModel.MEMBER) {
            check("CONFIGURED".equals(form.getLoanMode()),"memberGroupProduct");
        }
        if ("CONFIGURED".equals(form.getLoanMode()) && form.getProductId()!=null) {
            var product=products.findByIdAndSaccoId(form.getProductId(),actor.getSaccoId())
                .filter(LoanProductSetting::isAvailableForApplications)
                .orElseThrow(()->new IllegalArgumentException("recording.error.product"));
            try {
                if(form.getTenureValue()!=null)
                    LoanTenure.forProduct(product,form.getTenureUnit(),form.getTenureValue());
                form.setTenureUnit(product.getResolvedTenureUnit());
            } catch (IllegalArgumentException e) {
                throw new FieldValidation("tenureValue",e.getMessage());
            }
        } else {
            var required = RepaymentFrequency.forTenureUnit(form.getTenureUnit());
            if (required != null && form.getCustomFrequency() != required)
                throw new FieldValidation("tenureValue", required == RepaymentFrequency.WEEKLY
                    ? "recording.error.weeklyFrequency" : "recording.error.biweeklyFrequency");
        }
        return simpleGroups.saveDraft(actor,form,files,agreement);
    }
    @Transactional(readOnly=true) public ChargeQuote chargeQuote(AppUserPrincipal a,RecordForm f){
        authorize(a,"CREATE");
        if(f.getTopUpSourceLoanId()!=null)deriveTopUp(a,f);
        var quote=charges.quoteView(a,f,product(a,f));
        var plan=quote.plan();
        return charges.canRecordWithPendingCharges(f,plan)
            ?new ChargeQuote(new com.sacco.mvp.accounting.charges.dto.LoanChargeDtos.Plan(plan.policyId(),plan.policyReference(),plan.agreementReference(),plan.terms(),false,""),quote.fields())
            :quote;
    }
    @Transactional(readOnly=true) public com.sacco.mvp.accounting.charges.dto.LoanChargeDtos.Summary chargeSummary(AppUserPrincipal a,UUID loan){authorize(a,"VIEW");accounting.requirePortfolioLoan(a,loan);records.record(a,loan,false);return charges.summary(a,loan);}
    @Transactional(readOnly=true) public com.sacco.mvp.accounting.charges.dto.LoanChargeDtos.Summary fundingCharges(AppUserPrincipal a,UUID loan){accounting.requireActor(a,"DISBURSEMENT_QUEUE_DISBURSE");return charges.summary(a,loan);}
    @Transactional(readOnly=true) public Choice fundingAccount(AppUserPrincipal actor,UUID account){
        accounting.requireActor(actor,"DISBURSEMENT_QUEUE_DISBURSE");
        try{return records.account(actor,account,"MONEY",false);}catch(IllegalArgumentException invalid){return null;}
    }
    @Transactional(readOnly=true) public BigDecimal fundingCash(AppUserPrincipal a,UUID id,LocalDate date){
        return fundingQuote(a,id,date,List.of()).cash();
    }
    @Transactional(readOnly=true) public FundingQuote fundingQuote(AppUserPrincipal a,UUID id,LocalDate date,List<UUID> selected){
        accounting.requireActor(a,"DISBURSEMENT_QUEUE_DISBURSE");var loan=records.loan(a,id,clock.today());var source=disbursementTopUp(a,id,date);
        var plan=charges.quotedTerms(a,id);
        var methods=collectionMethods(loans.findById(id).orElseThrow());
        var deductions=charges.fundingDeductions(plan,methods.isEmpty()?selected:plannedDeductions(plan,methods));
        var cash=loan.principal().subtract(source.map(TopUpQuote::total).orElse(ZERO)).subtract(deductions);
        check(cash.signum()>0,"disbursementAmount");
        var recoveryFees=source.isEmpty() && "INDIVIDUAL".equals(loan.loanFor()) && charges.fundingRecoveryAccount(a,id,date).isPresent()?plan.managementTotal():ZERO;
        return new FundingQuote(cash,deductions,plan.total().subtract(deductions),source.orElse(null),recoveryFees,
            recoveryFees.signum()>0?cash.subtract(recoveryFees):null);
    }

    @Transactional(readOnly=true)
    public Map<?,?> fundingMethods(AppUserPrincipal a,UUID loan,boolean funding) {
        if(funding)accounting.requireActor(a,"DISBURSEMENT_QUEUE_DISBURSE");
        else { authorize(a,"VIEW"); accounting.requirePortfolioLoan(a,loan); }
        records.record(a,loan,false);
        return collectionMethods(loans.findById(loan).orElseThrow());
    }

    @Transactional(readOnly=true)
    public boolean canFund(AppUserPrincipal a,LoanApplication loan) {
        accounting.requireActor(a,"DISBURSEMENT_QUEUE_DISBURSE");
        records.record(a,loan.getId(),false);
        return fundingActor(a,loan) && fundingFeesReady(a,loan);
    }
    @Transactional(readOnly=true)
    public Quote interestQuote(AppUserPrincipal a,RecordForm f){
        authorize(a,"CREATE");if(f.getTopUpSourceLoanId()!=null)deriveTopUp(a,f);
        return interestQuote(f,quoteProduct(a,f));
    }
    @Transactional(readOnly=true)
    public TopUpPricing topUpPricing(AppUserPrincipal a,RecordForm f){
        authorize(a,"CREATE");
        deriveTopUp(a,f);
        var product=quoteProduct(a,f);
        return new TopUpPricing(interestQuote(f,product),charges.quoteView(a,f,product),product.getTopUpPercentageBasis());
    }
    private LoanProductSetting quoteProduct(AppUserPrincipal a,RecordForm f){
        money(f.getPrincipal());check(Set.of("CONFIGURED","CUSTOM").contains(f.getLoanMode()),"terms");
        if("CONFIGURED".equals(f.getLoanMode()) && f.getTenureValue()==null){
            check(f.getProductId()!=null,"product");var p=products.findByIdAndSaccoId(f.getProductId(),a.getSaccoId()).orElseThrow(()->new IllegalArgumentException("recording.error.product"));
            if(p.isMonthlyMinimum())return product(a,f);
            f.setTenureUnit(p.getResolvedTenureUnit());f.setTenureValue(p.getResolvedMinimumTenure());
        }
        if(f.getTenureValue()==null){check(f.getCustomMethod()!=InterestMethod.REDUCING_BALANCE && (!"ANNUAL".equals(f.getInterestBasis()) || "AMOUNT".equals(f.getInterestEntry())),"terms");f.setTenureUnit("MONTHS");f.setTenureValue(1);}
        return product(a,f);
    }
    private Quote interestQuote(RecordForm f,LoanProductSetting p){
        var result=calculate(f,p);
        return new Quote(p.getDisplayName(),p.getInterestRate(),p.getInterestMethod().name(),p.getResolvedRepaymentFrequency().name(),result.installment(),result.totalInterest(),scheduleRows(result,null),p.isMonthlyMinimum()?"OPEN":tenure(f).unit(),p.isMonthlyMinimum()?0:tenure(f).value());
    }
    @Transactional(readOnly=true)
    public Quote preview(AppUserPrincipal a,RecordForm f){authorize(a,"CREATE");if(f.getTopUpSourceLoanId()!=null)deriveTopUp(a,f);boolean group="GROUP".equals(f.getLoanFor());
        if(group && resolveGroupLoanModel(a,f,false,false)==GroupLoanModel.MEMBER) {
            var terms=memberTerms(a,f,false);
            var selected=terms.amounts().values().stream().filter(row->f.getPrincipal()!=null && f.getPrincipal().compareTo(row.getPrincipal())==0 && (f.getMonthlyPrincipalMinimum()==null || row.getMonthlyPrincipalMinimum()!=null && f.getMonthlyPrincipalMinimum().compareTo(row.getMonthlyPrincipalMinimum())==0))
                .findFirst().orElse(terms.amounts().values().iterator().next());
            var child=memberForm(f,selected);
            return interestQuote(child,product(a,child));
        }
        validateRecord(f,group);check(group||records.client(a,f.getClientId()).isPresent(),"client");var product=product(a,f);var result=calculate(f,product);if(group)simpleGroups.prepare(a,f,product,false);
        return new Quote(product.getDisplayName(),product.getInterestRate(),product.getInterestMethod().name(),product.getResolvedRepaymentFrequency().name(),result.installment(),result.totalInterest(),List.of(),product.isMonthlyMinimum()?"OPEN":tenure(f).unit(),product.isMonthlyMinimum()?0:tenure(f).value());}

    @Transactional(readOnly=true)
    public void validateStep(AppUserPrincipal actor,RecordForm form,String step,List<org.springframework.web.multipart.MultipartFile> files,
                             org.springframework.web.multipart.MultipartFile agreement) {
        validateStep(actor,form,step,files,agreement,null);
    }

    @Transactional(readOnly=true)
    public void validateStep(AppUserPrincipal actor,RecordForm form,String step,List<org.springframework.web.multipart.MultipartFile> files,
                             org.springframework.web.multipart.MultipartFile agreement,UUID editingId) {
        authorize(actor,"CREATE");
        if (editingId == null && "GROUP".equals(form.getLoanFor())) {
            resolveGroupLoanModel(actor, form, false, false);
        }
        if(memberGroup(form)){
            check(editingId==null,"state");
            var terms=memberTerms(actor,form,false);
            if("loan".equals(step))for(var row:terms.amounts().values()){
                var child=memberForm(form,row);
                try{
                    validateRecord(child);
                    var product=product(actor,child);
                    calculate(child,product);
                }catch(IllegalArgumentException ex){
                    int index=form.getGroupApplication().getMembers().indexOf(row);
                    String field="minimumLoan.error.minimum".equals(ex.getMessage())?"monthlyPrincipalMinimum":"principal";
                    throw new FieldValidation("groupApplication.members["+index+"]."+field,ex.getMessage());
                }
            }
            return;
        }
        if(form.getApplicationDetails()==null)form.setApplicationDetails(new ApplicationDetails());
        boolean group="GROUP".equals(form.getLoanFor());
        if(editingId!=null){
            authorize(actor,"VIEW");
            requireEditable(actor,editingId);
            if(group)requireSameGroupEdit(actor,editingId,form);
        }
        switch(step){
            case "loan" -> validateLoanStep(actor,form,group,editingId);
            case "guarantors" -> evidence.validateGuarantors(actor,form);
            case "collateral" -> {
                evidence.validateCollateral(form.getApplicationDetails());
                evidence.validateCollateralFields(actor,form);
                if(group && !form.getGroupApplication().isChecked())
                    throw new FieldValidation("groupApplication.checked","simpleGroup.error.signatures");
            }
            case "attachments" -> validateRecordingUploads(actor,form,group,files,agreement,editingId);
            default -> throw new IllegalArgumentException("recording.error.request");
        }
    }

    private void validateLoanStep(AppUserPrincipal actor,RecordForm form,boolean group,UUID editingId) {
        var settlement=form.getTopUpSourceLoanId()==null?null:deriveTopUp(actor,form);
        validateRecord(form,group);
        var selected=product(actor,form);
        calculate(form,selected);
        if(group){
            if(form.getGroupApplication().getGroupId()==null)throw new FieldValidation("groupApplication.groupId","recording.validation.chooseGroup");
            simpleGroups.validateSigningDate(form);
            simpleGroups.prepare(actor,form,selected,false,editingId);
        }else{
            check(records.client(actor,form.getClientId()).isPresent(),"client");
            String kyc=records.clientKycError(actor,form.getClientId(),clock.today());
            if(kyc!=null)throw new IllegalArgumentException(kyc);
            evidence.applyClientProfile(actor,form);
            var shared=sharedCredit.summary(actor.getSaccoId(),form.getClientId(),actor.getStationId());
            check(shared.known(),"sharedCreditHistory");check(shared.pending()==0,"sharedApplicationPending");
            validateActiveSharedLoans(actor,form,selected,shared);
        }
        evidence.validateProductFields(actor,form,false);
        if(editingId==null || hasPenaltyAgreement(loans.findById(editingId).orElseThrow()))
            penalties.agreement(actor,form,selected.getResolvedRepaymentFrequency(),false);
        var plan=charges.validateRecordingQuote(actor,form,selected,!group);
        if(group && !plan.supported())throw new IllegalArgumentException("simpleGroup.error.charges");
        if(settlement!=null)
            check(form.getPrincipal().subtract(plan.deductions()).compareTo(settlement.total())>0,"topUpCash");
    }

    private void validateRecordingUploads(AppUserPrincipal actor,RecordForm form,boolean group,
                                          List<org.springframework.web.multipart.MultipartFile> files,org.springframework.web.multipart.MultipartFile agreement,
                                          UUID editingId) {
        validateFiles(files);
        var uploads=evidence.documentUploads(form,files);
        attachments.validateUploads(files);
        if(group){
            var recovered=simpleGroups.draftFiles(actor,form,files,agreement);
            simpleGroups.validatePaper(actor,recovered.agreement());
            if(recovered.files().size()>files.size()){
                validateFiles(recovered.files());
                try{uploads=evidence.documentUploads(form,recovered.files());}
                catch(FieldValidation e){throw new IllegalArgumentException("recording.error.attachments",e);}
            }
            boolean savedConsent=editingId!=null && hasGroupConsent(loans.findById(editingId).orElseThrow().getAttachmentsJson());
            validateGroupConsent(form,uploads,savedConsent);
            if(!form.getApplicationDetails().getGuarantors().isEmpty()){
                var selected=product(actor,form);
                var plan=charges.validateRecordingQuote(actor,form,selected,false);
                var calculation=calculate(form,selected);
                var cap=calculation.totalRepayment()==null?null:calculation.totalRepayment().add(plan.total());
                simpleGroups.validateGuarantors(actor,form,cap,editingId);
            }
        }
    }

    private boolean hasGroupConsent(String savedFiles){
        return attachments.parse(savedFiles).stream().anyMatch(file->"GUARANTOR_CONSENT".equals(file.get("documentPurpose"))
            && !Boolean.TRUE.equals(file.get("superseded")));
    }
    private boolean hasNewGroupConsent(List<LoanAttachmentService.NamedUpload> uploads){
        return uploads!=null && uploads.stream().anyMatch(upload->"GUARANTOR_CONSENT".equals(upload.purpose()));
    }
    private void validateGroupConsent(RecordForm form,List<LoanAttachmentService.NamedUpload> uploads,boolean savedConsent) {
        if(form.getApplicationDetails()!=null && !form.getApplicationDetails().getGuarantors().isEmpty())
            check(savedConsent || hasNewGroupConsent(uploads),"guarantorConsentAttachment");
    }
    @Transactional
    public UUID save(AppUserPrincipal a,RecordForm f){return save(a,f,List.of());}
    @Transactional
    public UUID save(AppUserPrincipal a,RecordForm f,List<org.springframework.web.multipart.MultipartFile> files){
        check("INDIVIDUAL".equals(f.getLoanFor()),"request");
        return saveInternal(a,f,files,null,null);
    }

    public static boolean memberGroup(RecordForm form) {
        return "GROUP".equals(form.getLoanFor()) && form.getGroupApplication()!=null
            && "MEMBER".equals(form.getGroupApplication().getLoanType());
    }

    @Transactional(readOnly = true)
    public GroupLoanModel branchGroupLoanModel(AppUserPrincipal actor) {
        authorize(actor, "CREATE");
        return qualificationPolicies.groupLoanModel(actor.getSaccoId(), actor.getStationId());
    }

    @Transactional(readOnly = true)
    public GroupLoanModel groupModelForRecording(AppUserPrincipal actor, RecordForm form) {
        authorize(actor, "CREATE");
        return resolveGroupLoanModel(actor, form, false, true);
    }

    @Transactional(readOnly = true)
    public void checkGroupModelForPreview(AppUserPrincipal actor, RecordForm form, UUID editingId) {
        authorize(actor, "CREATE");
        if (!"GROUP".equals(form.getLoanFor())) {
            return;
        }
        if (editingId != null) {
            authorize(actor, "VIEW");
            requireEditable(actor, editingId);
            requireSameGroupEdit(actor, editingId, form);
            return;
        }
        if (resolveGroupLoanModel(actor, form, false, false) == GroupLoanModel.MEMBER) {
            check("CONFIGURED".equals(form.getLoanMode()), "memberGroupProduct");
        }
    }

    private GroupLoanModel resolveGroupLoanModel(AppUserPrincipal actor, RecordForm form, boolean lockPolicy, boolean checkCompleted) {
        check(form.getOfficerChange()==null,"officer");
        check("GROUP".equals(form.getLoanFor()) && form.getGroupApplication()!=null,"request");
        Optional<String> recorded = checkCompleted && form.getRequestKey()!=null
            ? records.completedGroupLoanType(actor, form.getRequestKey()) : Optional.empty();
        if (recorded.isEmpty() && (form.getApplicationId()!=null || lockPolicy || checkCompleted)) {
            recorded = simpleGroups.draftLoanType(actor, form.getApplicationId(), lockPolicy || checkCompleted ? form.getRequestKey() : null);
        }
        if (recorded.isPresent()) {
            var type = recorded.get();
            // Keep the original representation for retries of older shared loans and drafts.
            form.getGroupApplication().setLoanType(type.isEmpty() ? null : type);
            return memberGroup(form) ? GroupLoanModel.MEMBER : GroupLoanModel.SHARED;
        }
        var model = lockPolicy ? qualificationPolicies.lockGroupLoanModel(actor.getSaccoId(), actor.getStationId())
            : qualificationPolicies.groupLoanModel(actor.getSaccoId(), actor.getStationId());
        if (form.getExpectedGroupLoanModel() != model) {
            throw new IllegalArgumentException("recording.error.groupModelChanged");
        }
        form.getGroupApplication().setLoanType(model.name());
        return model;
    }

    @Transactional(readOnly=true)
    public MemberGroupApplication memberGroupApplication(AppUserPrincipal actor,UUID id) {
        authorizeMemberGroup(actor,"LOAN_RECORDING_VIEW");
        return requiredMemberGroup(actor,id,false);
    }

    @Transactional(readOnly=true)
    public Optional<UUID> memberGroupForLoan(AppUserPrincipal actor,UUID loan) {
        authorize(actor,"VIEW");
        return records.memberGroupForLoan(actor,loan);
    }

    @Transactional(readOnly=true)
    public Optional<UUID> memberGroupForFunding(AppUserPrincipal actor,UUID loan) {
        accounting.requireActor(actor,"DISBURSEMENT_QUEUE_VIEW");
        return records.memberGroupForLoan(actor,loan);
    }

    @Transactional(readOnly=true)
    public List<MemberGroupLoan> memberLoans(AppUserPrincipal actor,UUID id) {
        authorizeMemberGroup(actor,"LOAN_RECORDING_VIEW");
        return records.memberGroupLoans(actor,id,clock.today());
    }

    private void authorizeMemberGroup(AppUserPrincipal actor,String claim) {
        accounting.requireActor(actor,"GROUP_LENDING_VIEW");
        accounting.requireActor(actor,claim);
    }

    private MemberGroupApplication requiredMemberGroup(AppUserPrincipal actor,UUID id,boolean lock) {
        return records.memberGroup(actor,id,lock).orElseThrow(()->new AccessDeniedException("Group loan unavailable"));
    }

    void validateMemberGroupRoster(AppUserPrincipal actor,MemberGroupApplication group) {
        simpleGroups.memberLoanRoster(actor,group.groupId(),group.groupVersion(),true);
    }

    @Transactional(timeout=60)
    public void withdrawMemberGroup(AppUserPrincipal actor,UUID id,UUID key,String reason) {
        authorizeMemberGroup(actor,"LOAN_RECORDING_CANCEL");
        check(key!=null,"request");
        text(reason,500,true);
        var group=requiredMemberGroup(actor,id,true);
        check(group.batchId()==null,"state");
        if(!group.recorder().equals(actor.getMemberId()))throw new AccessDeniedException("Only the recorder may withdraw this group loan");
        for(var member:records.memberGroupLoans(actor,id,clock.today())){
            var loan=records.groupLoan(actor,member.loanId(),true);
            check(Set.of("RECORDED","SUBMITTED","REJECTED","READY_FOR_DISBURSEMENT","WITHDRAWN").contains(loan.status()),"state");
            records.withdrawGroup(actor,loan,memberCommandKey(key,loan.id(),"WITHDRAW"),reason,clock.now());
        }
        event(actor,id,"MEMBER_GROUP_LOAN_WITHDRAWN",Map.of("reason",reason.strip()));
    }

    private record MemberTerms(com.sacco.mvp.grouplending.dto.SimpleGroupLoanDtos.Setup roster,
        Map<UUID,com.sacco.mvp.grouplending.dto.SimpleGroupLoanDtos.MemberAmount> amounts,BigDecimal total) {}

    private MemberTerms memberTerms(AppUserPrincipal actor,RecordForm form,boolean lock) {
        check(memberGroup(form) && "CONFIGURED".equals(form.getLoanMode()) && form.getProductId()!=null
            && form.getClientId()==null && form.getTopUpSourceLoanId()==null && form.getCorrectionOf()==null,"memberGroupProduct");
        var group=form.getGroupApplication();
        var roster=simpleGroups.memberLoanRoster(actor,group.getGroupId(),group.getExpectedVersion(),lock);
        var rows=group.getMembers();
        var ids=roster.people().stream().map(person->person.id()).collect(java.util.stream.Collectors.toSet());
        check(rows!=null && rows.size()==ids.size(),"memberGroupAmounts");
        var amounts=new LinkedHashMap<UUID,com.sacco.mvp.grouplending.dto.SimpleGroupLoanDtos.MemberAmount>();
        BigDecimal total=ZERO;
        for(int index=0;index<rows.size();index++){
            var row=rows.get(index);
            check(row!=null && ids.contains(row.getClientId()) && amounts.putIfAbsent(row.getClientId(),row)==null,"memberGroupAmounts");
            try{money(row.getPrincipal());}catch(IllegalArgumentException ex){
                throw new FieldValidation("groupApplication.members["+index+"].principal","recording.error.amount");
            }
            total=total.add(row.getPrincipal());
        }
        money(total);
        return new MemberTerms(roster,amounts,total);
    }

    private RecordForm memberForm(RecordForm form,com.sacco.mvp.grouplending.dto.SimpleGroupLoanDtos.MemberAmount row) {
        var child=json.convertValue(form,RecordForm.class);
        child.setLoanFor("INDIVIDUAL");child.setGroupApplication(new com.sacco.mvp.grouplending.dto.SimpleGroupLoanDtos.ApplicationForm());
        child.setGroupRequestHash(null);child.setGroupAgreementChecksum(null);
        child.setApplicationId(null);child.setExpectedVersion(0);child.setClientId(row.getClientId());
        child.setFirstPaymentDate(null);
        child.setMonthlyPrincipalMinimum(row.getMonthlyPrincipalMinimum());
        child.setPrincipal(row.getPrincipal());child.setRequestedPrincipal(row.getPrincipal());
        child.setApplicationDetails(json.convertValue(row.getDetails(),ApplicationDetails.class));
        child.setRequestKey(memberCommandKey(form.getRequestKey(),row.getClientId(),"RECORD"));
        return child;
    }

    static UUID memberCommandKey(UUID key,UUID subject,String action) {
        return UUID.nameUUIDFromBytes(("MEMBER_GROUP/"+action+"/"+key+"/"+subject).getBytes(StandardCharsets.UTF_8));
    }

    @Transactional(timeout=60)
    public UUID saveMemberGroup(AppUserPrincipal actor,RecordForm form) {
        authorizeMemberGroup(actor,"LOAN_RECORDING_CREATE");
        check("GROUP".equals(form.getLoanFor()) && form.getRequestKey()!=null,"request");
        var rows=form.getGroupApplication().getMembers();
        check(rows!=null && rows.size()>=2 && rows.size()<=50 && rows.stream().noneMatch(Objects::isNull),"memberGroupAmounts");
        long bytes=0;
        var uploadHashes=new ArrayList<String>();
        for(var row:rows){
            check(row.getFiles()!=null && row.getFiles().size()<=10,"attachments");
            var files=row.getFiles().stream().filter(Objects::nonNull).toList();
            validateFiles(files);
            bytes+=files.stream().mapToLong(org.springframework.web.multipart.MultipartFile::getSize).sum();
            check(bytes<=30L*1024*1024,"attachments");
            uploadHashes.add(uploadHash(row.getClientId()==null?"":row.getClientId(),files));
        }
        UUID id=form.getRequestKey();
        records.lockRequest(actor,id);
        check(resolveGroupLoanModel(actor,form,true,true)==GroupLoanModel.MEMBER,"memberGroup");
        var payload=hash(List.of(form,uploadHashes));
        var previous=records.memberGroup(actor,id,false);
        if(previous.isPresent()){
            check(previous.get().recorder().equals(actor.getMemberId()) && previous.get().payloadHash().equals(payload),"retry");
            return id;
        }
        var terms=memberTerms(actor,form,true);
        if(form.getApplicationId()!=null){
            var draft=simpleGroups.draft(actor,form.getApplicationId());
            check(memberGroup(draft) && Objects.equals(draft.getGroupApplication().getGroupId(),terms.roster().groupId())
                && draft.getExpectedVersion()==form.getExpectedVersion(),"changed");
            simpleGroups.restoreMemberDraftFiles(actor,form);
        }
        records.insertMemberGroup(actor,form,terms.roster().name(),terms.amounts().size(),terms.total(),payload,clock.now());
        var linked=new ArrayList<Object[]>();
        var memberIds=terms.amounts().keySet();
        for(var person:terms.roster().people()){
            var row=terms.amounts().get(person.id());
            var child=memberForm(form,row);
            check(child.getApplicationDetails()!=null,"memberGroupEvidence");
            var guarantors=child.getApplicationDetails().getGuarantors();
            check(guarantors!=null && guarantors.stream().noneMatch(guarantor->guarantor==null
                || memberIds.contains(guarantor.getClientId()) || terms.roster().people().stream().anyMatch(p->
                    p.name().equalsIgnoreCase(Objects.toString(guarantor.getFullName(),"").strip()))),"memberGroupGuarantee");
            var files=new ArrayList<org.springframework.web.multipart.MultipartFile>();
            var details=child.getApplicationDetails();
            var names=new ArrayList<String>();var types=new ArrayList<String>();var requirements=new ArrayList<String>();
            for(int index=0;index<row.getFiles().size();index++){
                var file=row.getFiles().get(index);
                if(file==null||file.isEmpty())continue;
                files.add(file);
                names.add(memberUploadValue(details.getDocumentNames(),index));
                types.add(memberUploadValue(details.getDocumentTypes(),index));
                requirements.add(memberUploadValue(details.getRequiredAttachmentIds(),index));
            }
            details.setDocumentNames(names);details.setDocumentTypes(types);details.setRequiredAttachmentIds(requirements);
            var loan=saveInternal(actor,child,files,null,null);
            linked.add(new Object[]{linked.size()+1,person.id(),person.number(),person.name(),row.getPrincipal(),loan});
        }
        records.insertMemberGroupLoans(actor,id,linked);
        simpleGroups.consumeDraft(actor,form);
        event(actor,id,"MEMBER_GROUP_LOAN_RECORDED",Map.of("principal",terms.total(),"members",linked.size()));
        return id;
    }

    private static String memberUploadValue(List<String> values,int index) {
        return values!=null && index<values.size()?Objects.toString(values.get(index),""):"";
    }
    @Transactional(readOnly=true)
    public boolean editable(AppUserPrincipal a,UUID id){authorize(a,"VIEW");return a.getClaims().contains("LOAN_RECORDING_CREATE")&&records.editable(a,id)&&records.memberGroupForLoan(a,id).isEmpty();}
    @Transactional(readOnly=true)
    public RecordForm editForm(AppUserPrincipal a,UUID id){
        authorize(a,"CREATE");authorize(a,"VIEW");requireEditable(a,id);
        var loan=loans.findById(id).orElseThrow();var form=read(records.record(a,id,false).get("metadata").toString(),RecordForm.class);
        form.setOfficerChange(null);
        form.setApplicationId(null);form.setExpectedVersion(loan.getVersion());form.setRequestKey(UUID.randomUUID());
        if("GROUP".equals(form.getLoanFor())){
            var group=form.getGroupApplication();
            group.setExpectedVersion(simpleGroups.setup(a,group.getGroupId()).version());
            group.setChecked(false);
            group.setRemoveAgreement(false);
            if(group.getSignedOn()==null){
                var dates=simpleGroups.contract(a,id).orElseThrow().borrowers().stream().map(b->b.signedOn()).distinct().toList();
                if(dates.size()==1)group.setSignedOn(dates.getFirst());
            }
        }
        if(form.getApplicationDetails()!=null){form.getApplicationDetails().setDocumentNames(new ArrayList<>());form.getApplicationDetails().setDocumentTypes(new ArrayList<>());form.getApplicationDetails().setRequiredAttachmentIds(new ArrayList<>());}
        return form;
    }
    private void requireEditable(AppUserPrincipal a,UUID id){accounting.requirePortfolioLoan(a,id);if(!records.editable(a,id)||records.memberGroupForLoan(a,id).isPresent())throw new AccessDeniedException("Only the recorder may edit this loan before its first review");}
    private RecordForm requireSameGroupEdit(AppUserPrincipal a,UUID id,RecordForm form){
        var original=read(records.record(a,id,false).get("metadata").toString(),RecordForm.class);
        check("GROUP".equals(original.getLoanFor()) && form.getApplicationId()==null && form.getGroupApplication()!=null
            && Objects.equals(original.getGroupApplication().getGroupId(),form.getGroupApplication().getGroupId()),"state");
        return original;
    }
    @Transactional
    public UUID edit(AppUserPrincipal a,UUID id,RecordForm f,List<org.springframework.web.multipart.MultipartFile> files){
        authorize(a,"CREATE");authorize(a,"VIEW");validateFiles(files);check(f.getApplicationId()==null&&"INDIVIDUAL".equals(f.getLoanFor()),"state");
        String payload=uploadHash(f,files);records.lockRequest(a,f.getRequestKey());var retry=records.editRetry(a,id,f.getRequestKey(),payload);if(retry.isPresent())return retry.get();
        records.groupLoan(a,id,true);requireEditable(a,id);var previous=loans.findById(id).orElseThrow();if(!Objects.equals(previous.getVersion(),f.getExpectedVersion()))throw new IllegalArgumentException("loanGroups.error.changed");
        check(previous.getApplicantMemberId()!=null && Objects.equals(previous.getTopUpSourceLoanId(),f.getTopUpSourceLoanId()),"state");
        records.beginEdit(a,id,f,payload);charges.clearUnpostedForEdit(a,id);
        return saveInternal(a,f,files,null,null,previous,false);
    }
    @Transactional(propagation=Propagation.NOT_SUPPORTED)
    public UUID editGroup(AppUserPrincipal actor,UUID id,RecordForm input,List<org.springframework.web.multipart.MultipartFile> files,
                          org.springframework.web.multipart.MultipartFile agreement){
        authorize(actor,"CREATE");authorize(actor,"VIEW");
        check(input!=null && "GROUP".equals(input.getLoanFor()) && input.getApplicationId()==null,"state");
        var form=json.convertValue(input,RecordForm.class);
        form.setGroupRequestHash(null);
        form.setGroupAgreementChecksum(null);
        validateRecord(form,true);
        validateFiles(files);
        var paper=simpleGroups.validatePaper(actor,agreement);
        if(paper!=null)form.setGroupAgreementChecksum(paper.checksum());
        String payload=hash(Map.of("formAndUploads",uploadHash(form,files),"agreementName",paper==null?"":paper.filename()));
        var tx=new org.springframework.transaction.support.TransactionTemplate(transactions);
        tx.setTimeout(30);
        return tx.execute(status->{
            records.lockRequest(actor,form.getRequestKey());
            var retry=records.editRetry(actor,id,form.getRequestKey(),payload);
            if(retry.isPresent())return retry.get();
            records.groupLoan(actor,id,true);
            requireEditable(actor,id);
            var previous=loans.findById(id).orElseThrow();
            if(!Objects.equals(previous.getVersion(),form.getExpectedVersion()))throw new IllegalArgumentException("loanGroups.error.changed");
            var original=requireSameGroupEdit(actor,id,form);
            form.getGroupApplication().setLoanType(original.getGroupApplication().getLoanType());
            boolean keepAgreement=original.getGroupAgreementChecksum()!=null && (paper==null
                ? !form.getGroupApplication().isRemoveAgreement()
                : original.getGroupAgreementChecksum().equals(paper.checksum()));
            if(keepAgreement)form.setGroupAgreementChecksum(original.getGroupAgreementChecksum());
            form.setGroupRequestHash(original.getGroupRequestHash());
            form.getGroupApplication().setRemoveAgreement(false);
            var product=product(actor,form);
            var prepared=simpleGroups.prepare(actor,form,product,true,id);
            check(previous.getBorrowerPartyId().equals(prepared.party()),"state");
            boolean keepConsent=!form.getApplicationDetails().getGuarantors().isEmpty()
                && hasGroupConsent(previous.getAttachmentsJson()) && !hasNewGroupConsent(evidence.documentUploads(form,files));
            records.beginEdit(actor,id,form,payload);
            charges.clearUnpostedForEdit(actor,id);
            saveInternal(actor,form,files,prepared.party(),prepared.destination(),previous,keepConsent);
            simpleGroups.revise(actor,id,prepared,form,paper,keepAgreement,keepConsent);
            return id;
        });
    }
    @Transactional(propagation=Propagation.NOT_SUPPORTED)
    public UUID saveGroup(AppUserPrincipal a,RecordForm input,List<org.springframework.web.multipart.MultipartFile> files,org.springframework.web.multipart.MultipartFile agreement){
        authorize(a,"CREATE");check(input!=null&&"GROUP".equals(input.getLoanFor())&&input.getRequestKey()!=null,"request");
        var f=json.convertValue(input,RecordForm.class);
        f.setExpectedGroupLoanModel(input.getExpectedGroupLoanModel());
        check(resolveGroupLoanModel(a,f,false,true)==GroupLoanModel.SHARED,"memberGroup");
        // Match retained evidence against the submitted terms before deriving recording fields.
        var draftTerms=f.getApplicationId()==null?f:json.convertValue(f,RecordForm.class);
        f.setGroupAgreementChecksum(null);f.setGroupRequestHash(null);validateRecord(f,true);validateFiles(files);
        var fingerprints=new ArrayList<String>();
        try{for(var file:files)if(!file.isEmpty())fingerprints.add("ATTACHMENT/"+file.getOriginalFilename()+"/"+HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(file.getBytes())));
            if(agreement!=null&&!agreement.isEmpty()){check(agreement.getSize()<=10*1024*1024,"attachments");fingerprints.add("AGREEMENT/"+agreement.getOriginalFilename()+"/"+HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(agreement.getBytes())));}
        }catch(java.io.IOException|java.security.NoSuchAlgorithmException e){throw new IllegalArgumentException("simpleGroup.error.document",e);}
        f.setGroupRequestHash(simpleGroups.fingerprint(a,f,fingerprints));var prior=simpleGroups.completedRetry(a,f);if(prior.isPresent())return prior.get();
        var recovered=simpleGroups.draftFiles(a,draftTerms,files,agreement);
        f.setApplicationDetails(draftTerms.getApplicationDetails());
        var paper=simpleGroups.validatePaper(a,recovered.agreement());
        if(paper!=null)f.setGroupAgreementChecksum(paper.checksum());
        var tx=new org.springframework.transaction.support.TransactionTemplate(transactions);tx.setTimeout(30);
        return tx.execute(status->{
            records.lockRequest(a,f.getRequestKey());
            check(resolveGroupLoanModel(a,f,true,true)==GroupLoanModel.SHARED,"memberGroup");
            var retry=simpleGroups.retry(a,f);if(retry.isPresent())return retry.get();
            var p=product(a,f);var prepared=simpleGroups.prepare(a,f,p,true);UUID draft=f.getApplicationId();int version=f.getExpectedVersion();f.setApplicationId(null);
            UUID id=saveInternal(a,f,recovered.files(),prepared.party(),prepared.destination());simpleGroups.record(a,id,prepared,f,paper);simpleGroups.recordGuarantors(a,id,f);
            if(draft!=null){f.setApplicationId(draft);f.setExpectedVersion(version);simpleGroups.consumeDraft(a,f);}return id;});
    }
    private UUID saveInternal(AppUserPrincipal a,RecordForm f,List<org.springframework.web.multipart.MultipartFile> files,UUID borrowerParty,String payoutSnapshot){
        return saveInternal(a,f,files,borrowerParty,payoutSnapshot,null,false);
    }
    private UUID saveInternal(AppUserPrincipal a,RecordForm f,List<org.springframework.web.multipart.MultipartFile> files,UUID borrowerParty,String payoutSnapshot,LoanApplication editing,boolean keepGroupConsent){
        validateFiles(files);
        authorize(a,"CREATE");
        if(f.getTopUpSourceLoanId()!=null && f.getTopUpAdditionalAmount()!=null)f.setPrincipal(null);
        validateRecord(f,borrowerParty!=null);
        if(editing!=null && "GROUP".equals(f.getLoanFor()))f.setFirstPaymentDate(editing.getFirstRepaymentDate());
        f.setExpenses(null);
        if(borrowerParty==null){
            f.setOtherDebt(null);
            evidence.applyClientProfile(a,f);
        }
        if(f.getApplicationDetails()!=null){f.getApplicationDetails().setFieldLabels(new LinkedHashMap<>());f.getApplicationDetails().setLoanOfficerId(null);f.getApplicationDetails().setLoanOfficerLabel("");}String hash=borrowerParty==null?uploadHash(f,files):hash(Map.of("form",f,"borrowerParty",borrowerParty,"payout",payoutSnapshot));records.lockRequest(a,f.getRequestKey());if(records.intakeRequest(a,f.getRequestKey()))throw new IllegalArgumentException("applications.error.retry");var previous=records.recordRequest(a,f.getRequestKey(),hash);if(previous.isPresent())return previous.get();
        if(f.getCorrectionOf()!=null){
            var returned=fundingCorrectionSource(a,f.getCorrectionOf(),true);
            check(borrowerParty==null && editing==null && f.getApplicationId()==null && f.getTopUpSourceLoanId()==null
                && Objects.equals(f.getClientId(),returned.getApplicantMemberId()),"state");
        }
        com.sacco.mvp.domain.LoanApplication existingDraft=null;
        if(f.getApplicationId()!=null){
            var current=records.groupLoan(a,f.getApplicationId(),true);
            check("DRAFT".equals(current.status())&&current.recorder()==null&&Objects.equals(current.client(),f.getClientId()),"state");
            check(records.draftVersion(a,f.getApplicationId())==f.getExpectedVersion(),"changed");
            existingDraft=loans.findById(f.getApplicationId()).orElseThrow();
            var draftData=schedules.parseSummary(existingDraft.getFormData());
            Object source=null;
            if(draftData.get("recordingDetails") instanceof Map<?,?> details
                && details.get("recordingDraft") instanceof Map<?,?> draftRecord)source=draftRecord.get("topUpSourceLoanId");
            check(Objects.equals(source,Objects.toString(f.getTopUpSourceLoanId(),null)),"topUpUnavailable");
        }
        var namedUploads=f.getApplicationDetails()==null?null:evidence.prepare(a,f,files);
        if(borrowerParty==null)accounting.requirePortfolioClient(a,f.getClientId());
        check(borrowerParty!=null || records.client(a,f.getClientId()).isPresent(),"client");
        if("GROUP".equals(f.getLoanFor()))validateGroupConsent(f,namedUploads,keepGroupConsent);
        var shared=borrowerParty==null?sharedCredit.lockForRecording(a,f.getClientId()):com.sacco.mvp.grouplending.dto.SharedCreditExposure.NONE;
        TopUpQuote settlement=null;
        if(f.getTopUpSourceLoanId()!=null){
            check(records.lockReceiptLoans(a,List.of(f.getTopUpSourceLoanId()),f.getClientId()).size()==1,"topUpUnavailable");
            settlement=deriveTopUp(a,f);
            money(f.getPrincipal());
            f.setRequestedPrincipal(f.getPrincipal());
        }
        var product=product(a,f);
        if(RepaymentFrequency.forTenureUnit(f.getTenureUnit()) != null)f.setFirstPaymentDate(null);
        var calculation=calculate(f,product);
        if(borrowerParty==null)validateActiveSharedLoans(a,f,product,shared);
        var chargePlan=charges.recordingQuote(a,f,product,borrowerParty==null);
        var collection=collectionMethods(f,chargePlan);
        if(!collection.isEmpty() && "CONFIGURED".equals(f.getLoanMode()) && f.getChargeMethods().values().stream().anyMatch(value->value!=null&&!value.isBlank())){
            var options=charges.collectionOptions(a,product,f.getApplicationDate());
            check(f.getChargeMethods().entrySet().stream().filter(entry->entry.getValue()!=null&&!entry.getValue().isBlank()).allMatch(entry->{
                String option=options.get(entry.getKey());
                return Objects.equals(option,entry.getValue()) || "UPFRONT".equals(option)
                    || "CHOICE".equals(option) && !"UPFRONT".equals(entry.getValue());
            }),"collection");
        }
        if("GROUP".equals(f.getLoanFor())&&!chargePlan.supported())throw new IllegalArgumentException("simpleGroup.error.charges");
        var now=clock.now();
        var storedForm=json.convertValue(f,RecordForm.class);
        var insuranceTerm=chargePlan.terms().stream().filter(t->t.kind().equals("INSURANCE")).findFirst();
        storedForm.setInsurancePremium(insuranceTerm.map(t->t.amount()).orElse(ZERO));
        storedForm.setInsuranceEvidence(insuranceTerm.map(t->t.evidence()).orElse(null));
        if("CUSTOM".equals(f.getLoanMode())){
            storedForm.setCustomApplicationCharge(chargePlan.terms().stream().filter(t->t.kind().equals("APPLICATION")).map(t->t.amount()).findFirst().orElse(ZERO));
            storedForm.setCustomProcessingCharge(chargePlan.terms().stream().filter(t->t.kind().equals("PROCESSING")).map(t->t.amount()).findFirst().orElse(ZERO));
        }else{
            storedForm.setCustomApplicationCharge(null);storedForm.setCustomProcessingCharge(null);
            storedForm.setCustomProcessingPercent(null);storedForm.setCustomInsurancePercent(null);storedForm.setCustomProcessingBasis(null);storedForm.setCustomInsuranceBasis(null);
        }
        if(settlement!=null)
            check(f.getPrincipal().subtract(chargePlan.deductions()).compareTo(settlement.total())>0,"topUpCash");
        var snapshot=new LinkedHashMap<String,Object>();snapshot.put("calculationVersion",LoanAmortizationCalculator.VERSION);snapshot.put("principalAmount",f.getPrincipal());
        snapshot.put("interestRate",product.getInterestRate());snapshot.put("interestMethod",product.getInterestMethod().name());snapshot.put("repaymentFrequency",product.getResolvedRepaymentFrequency().name());
        var penalty=editing!=null && !hasPenaltyAgreement(editing)?null:
            penalties.agreement(a,f,product.getResolvedRepaymentFrequency(),true);
        if(penalty!=null)snapshot.put("penalty",penalty);
        if (product.isMonthlyMinimum()) {
            snapshot.putAll(LoanAmortizationCalculator.monthlyMinimumTerms(product,f.getPrincipal(),f.getMonthlyPrincipalMinimum()));
        } else tenure(f).snapshot(snapshot);
        snapshot.put("interestEntry",f.getInterestEntry());snapshot.put("interestBasis",f.getInterestBasis());snapshot.put("interestPercent",f.getInterestPercent());snapshot.put("loanMode",f.getLoanMode());snapshot.put("tenorMonths",f.getMonths());if(!product.isMonthlyMinimum())snapshot.put("numberOfPayments",calculation.rows().size());snapshot.put("periodicRepaymentAmount",calculation.installment());
        snapshot.put("maximumInstallmentAmount",calculation.maximumInstallment());snapshot.put("interestAmount",calculation.totalInterest());snapshot.put("recordingSource","ACCOUNTANT_DIRECT");
        var selectedProduct=products.findByIdAndSaccoId(product.getId(),a.getSaccoId()).orElseThrow();
        if (!product.isMonthlyMinimum()) snapshot.put("prepaymentTerms","GROUP".equals(f.getLoanFor())?LoanPrepaymentTerms.defaults().snapshot():repayments.contractInterestTerms(product,tenure(f)));
        if(f.getGroupDisclosure()!=null)snapshot.put("groupDisclosure",f.getGroupDisclosure());
        if(settlement!=null){snapshot.put("topUpSourceLoanId",settlement.sourceId().toString());snapshot.put("topUpSourceLoanNumber",settlement.sourceNumber());snapshot.put("topUpSettlementAmount",settlement.total());snapshot.put("topUpRequestedAmount",f.getPrincipal().subtract(settlement.total()).subtract(chargePlan.deductions()));snapshot.put("topUpAdditionalAmount",f.getPrincipal().subtract(settlement.total()));snapshot.put("topUpSettlementCharges",settlement.charges());snapshot.put("topUpChargeSequence",settlement.chargeSequence());snapshot.put("topUpSettlementPrincipal",settlement.principal());snapshot.put("topUpSettlementInterest",settlement.interest());snapshot.put("topUpQuoteDate",settlement.date().toString());}
        boolean group="GROUP".equals(f.getLoanFor());
        int requiredGuarantors=group?0:Objects.requireNonNullElse(product.getGuarantorsRequired(),0);
        var policy=recordedPolicy(selectedProduct,product.getDisplayName(),requiredGuarantors);
        if(editing!=null){
            var prior=schedules.parseSummary(editing.getPolicySnapshot());
            for(String key:List.of("collateralPolicySource","collateralRequired","collateralCoverageRatio")){
                if(prior.containsKey(key))policy.put(key,prior.get(key));
                else policy.remove(key);
            }
        }
        if(shared.active()>0)policy.put("sharedCredit",Map.of("active",shared.active(),"maximumLiability",shared.liability(),"monthlyPayment",shared.monthlyPayment(),"assessedAt",now));
        if(!collection.isEmpty())snapshot.put("chargeCollection",collection);
        var plannedDeductions=charges.fundingDeductions(chargePlan,plannedDeductions(chargePlan,collection));
        check(f.getPrincipal().compareTo(plannedDeductions)>0,"disbursementAmount");
        snapshot.put("recordedCharges",chargePlan);snapshot.put("recordedChargeTotal",chargePlan.total());snapshot.put("recordedChargeDeductions",plannedDeductions);snapshot.put("recordedNetCashEstimate",f.getPrincipal().subtract(settlement==null?ZERO:settlement.total()).subtract(plannedDeductions));if(calculation.totalInterest()!=null)snapshot.put("recordedTotalPayable",f.getPrincipal().add(calculation.totalInterest()).add(chargePlan.total()));policy.put("recordedChargePolicy",Objects.toString(chargePlan.policyId(),""));
        var existing=editing==null?existingDraft:editing;
        long number=existing==null?numbers.nextFor(a.getSaccoId()):existing.getApplicationNumber();
        var loan=LoanApplication.builder().id(existing==null?UUID.randomUUID():existing.getId()).applicationNumber(number).saccoId(a.getSaccoId()).stationId(a.getStationId())
            .applicantMemberId(f.getClientId()).borrowerPartyId(borrowerParty).paymentDetailsSnapshot(payoutSnapshot).topUpSourceLoanId(f.getTopUpSourceLoanId()).loanType(product.getLoanType()).loanProductSettingId(product.getId()).amount(f.getPrincipal().setScale(2))
            .tenorMonths(f.getMonths()).status(LoanStatus.RECORDED).requiredGuarantors(requiredGuarantors).formData(write(storedForm))
            .policySnapshot(write(policy))
            .financialSnapshot(write(snapshot)).repaymentFrequency(product.getResolvedRepaymentFrequency()).firstRepaymentDate(f.getFirstPaymentDate())
            .installmentAmount(calculation.installment()).createdAt(existing==null?now:existing.getCreatedAt()).updatedAt(now).build();
        loan.setVersion(existing==null?null:existing.getVersion());
        String retained=existing==null?null:existing.getAttachmentsJson();
        if(editing!=null){
            if(!Objects.equals(editing.getApplicantMemberId(),f.getClientId()))retained=null;
            else if(!keepGroupConsent){var priorFiles=attachments.parse(retained);priorFiles.stream().filter(file->"GUARANTOR_CONSENT".equals(file.get("documentPurpose"))).forEach(file->file.put("superseded",true));retained=write(priorFiles);}
        }
        loan.setAttachmentsJson(namedUploads==null?attachments.store(loan.getId(),files,retained):attachments.storeNamed(loan.getId(),namedUploads,retained));
        if(penalty!=null && penalty.agreed() && f.isPenaltyPdf()) {
            var matches=attachments.parse(loan.getAttachmentsJson()).stream().filter(file->
                !Boolean.TRUE.equals(file.get("superseded")) && "application/pdf".equals(file.get("contentType"))
                && penalty.reference().equals(file.get("originalName"))).toList();
            if(matches.size()!=1)throw new IllegalArgumentException("penalty.error.pdf");
            snapshot.put("penalty",new com.sacco.mvp.accounting.penalties.dto.Penalties.Agreement(penalty.policy(),penalty.terms(),
                penalty.frequency(),true,penalty.reference(),penalty.clause(),UUID.fromString(matches.getFirst().get("id").toString())));
            loan.setFinancialSnapshot(write(snapshot));
        }
        loan=loans.saveAndFlush(loan);UUID id=loan.getId();
        if(editing==null)records.insertRecord(a,id,f,hash,product.getDisplayName(),write(f),now);
        else records.updateRecord(a,id,storedForm,product.getDisplayName(),write(storedForm));
        String clientKycError=loans.kycError(id,a.getSaccoId(),a.getStationId(),clock.today());
        if(clientKycError!=null)throw new IllegalArgumentException(clientKycError);
        if(borrowerParty==null && f.getOfficerChange()!=null)evidence.assignOfficer(a,f);
        if(chargePlan.supported())charges.freeze(a,id,chargePlan);
        if(f.getCorrectionOf()!=null)records.linkFundingReplacement(a,f.getCorrectionOf(),id);
        if(borrowerParty!=null && !"GROUP".equals(f.getLoanFor()) && product.getGuarantorsRequired()!=null && product.getGuarantorsRequired()>0)loan.setStatus(LoanStatus.AWAITING_GUARANTORS);
        loans.saveAndFlush(loan);
        event(a,id,editing==null?"LOAN_APPLICATION_RECORDED":"LOAN_RECORD_EDITED",Map.of("principal",f.getPrincipal(),"status",loan.getStatus().name()));return id;
    }

    private void validateActiveSharedLoans(AppUserPrincipal actor, RecordForm form, LoanProductSetting product,
            com.sacco.mvp.grouplending.dto.SharedCreditExposure shared) {
        if(shared.active()==0)return;
        check(product.isApplicationWithActiveLoanAllowed(),"sharedActiveLoan");
        if(product.getMaximumActiveLoans()!=null)check(shared.active()+loans.countBySaccoIdAndApplicantMemberIdAndStatusIn(actor.getSaccoId(),form.getClientId(),List.of(LoanStatus.DISBURSED,LoanStatus.PAR,LoanStatus.DEFAULTED,LoanStatus.WRITTEN_OFF))<=product.getMaximumActiveLoans(),"sharedActiveLoan");
    }
    @Transactional(readOnly=true)
    public Detail detail(AppUserPrincipal a,UUID id){
        return detail(a,id,false);
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public DetailPage detailPage(AppUserPrincipal actor, UUID id, int schedulePage, int repaymentHistoryPage) {
        check(schedulePage>=0 && schedulePage<=10000 && repaymentHistoryPage>=0 && repaymentHistoryPage<=10000,"filter");
        var detail=detail(actor,id,true);
        Comparator<ScheduleRow> byNumber=Comparator.comparingInt(ScheduleRow::number);
        var byDate=detail.firstPaymentDate()==null ? byNumber
            : Comparator.comparing(ScheduleRow::date,Comparator.nullsLast(Comparator.naturalOrder()));
        var schedule=ResourceTableSort.rows("loan-repayment-schedule",detail.schedule(),Map.of(
            "number",byNumber,"date",byDate,
            "beginning",Comparator.comparing(ScheduleRow::beginningBalance),
            "payment",Comparator.comparing(ScheduleRow::amount),
            "principal",Comparator.comparing(ScheduleRow::principal),
            "interest",Comparator.comparing(ScheduleRow::interest),
            "ending",Comparator.comparing(ScheduleRow::endingBalance)),byNumber);
        int pageSize=25;
        int start=Math.min(schedulePage*pageSize,schedule.size());
        int end=Math.min(start+pageSize,schedule.size());
        var contractual=new Page<>(schedule.subList(start,end),schedulePage,end<schedule.size());
        var posted=records.repaymentHistory(actor,id,pageSize+1,repaymentHistoryPage*pageSize);
        var history=new Page<>(posted.stream().limit(pageSize).toList(),repaymentHistoryPage,posted.size()>pageSize);
        return new DetailPage(detail,contractual,history);
    }

    private Detail detail(AppUserPrincipal a,UUID id,boolean useLedgerSchedule){
        authorize(a,"VIEW");accounting.requirePortfolioLoan(a,id);var record=records.record(a,id,false);var loan=loans.findById(id).orElseThrow();var f=read(record.get("metadata").toString(),RecordForm.class);
        var snapshot=schedules.parseSummary(loan.getFinancialSnapshot());var calc=LoanAmortizationCalculator.estimate(loan.getAmount(),loan.getTenorMonths(),snapshot);
        var schedule=useLedgerSchedule && loan.getDisbursementDate()!=null && repayments.hasLedger(id)
            ?repayments.schedule(id,a).stream().map(row->new ScheduleRow(
                row.number(),row.dueDate(),row.principal(),row.interest(),row.scheduledPayment(),
                row.beginningBalance(),row.endingBalance())).toList()
            :scheduleRows(calc,loan.getFirstRepaymentDate()==null?null:loan);
        return new Detail(records.loan(a,id,clock.today()),record.get("sacco_name").toString(),record.get("branch_name").toString(),record.get("actor_name").toString(),time(record.get("recorded_at")),
            f.getPurpose(),f.getBusiness(),f.getIncome(),f.getOtherDebt(),f.getInformationSource(),f.getGuarantors(),f.getCollateral(),f.getEvidence(),f.getNotes(),
            new BigDecimal(snapshot.get("interestRate").toString()),snapshot.get("interestMethod").toString(),snapshot.get("repaymentFrequency").toString(),Objects.requireNonNullElse(loan.getTenorMonths(),0),loan.getFirstRepaymentDate(),calc.installment(),calc.totalInterest(),schedule,loan.getTenorMonths()==null?"OPEN":tenure(f).unit(),loan.getTenorMonths()==null?0:tenure(f).value(),f.getInterestBasis(),f.getLoanMode(),f.getInterestEntry(),f.getMonthlyPrincipalMinimum(),Objects.toString(snapshot.get("accrualMode"),null));
    }

    @Transactional(readOnly=true)
    public ApplicationDetails supportingDetails(AppUserPrincipal actor,UUID id) {
        authorize(actor,"VIEW");
        accounting.requirePortfolioLoan(actor,id);
        var record=records.record(actor,id,false);
        return read(record.get("metadata").toString(),RecordForm.class).getApplicationDetails();
    }
    @Transactional(readOnly=true)
    public Map<UUID,String> supportingGuarantors(AppUserPrincipal actor,UUID id) {
        return supportingGuarantors(actor,supportingDetails(actor,id));
    }
    private Map<UUID,String> supportingGuarantors(AppUserPrincipal actor,ApplicationDetails details) {
        if(details==null || details.getGuarantors()==null)return Map.of();
        return records.evidenceClients(actor,details.getGuarantors().stream()
            .map(com.sacco.mvp.clients.applications.dto.ClientApplicationDtos.Guarantor::getClientId)
            .filter(Objects::nonNull).toList());
    }

    @Transactional(readOnly=true)
    public QueueReviewEvidence queueReviewEvidence(AppUserPrincipal actor,UUID id) {
        authorize(actor,"VIEW");
        var stored=read(records.record(actor,id,false).get("metadata").toString(),RecordForm.class);
        var application=stored.getApplicationDetails();
        var loan=loans.findById(id).orElseThrow();
        var snapshot=schedules.parseSummary(loan.getFinancialSnapshot());
        var policy=schedules.parseSummary(loan.getPolicySnapshot());
        var tenure=loan.getTenorMonths()==null?null:LoanTenure.fromSnapshot(snapshot,loan.getTenorMonths());
        var plan=charges.quotedTerms(actor,id);
        var methods=collectionMethods(loan);
        var fees=plan.terms().stream().map(term->new ReviewCharge(term.kind(),term.amount(),
            Objects.toString(methods.get(term.kind()),term.timing().name().equals("DEDUCT")?"DEDUCT":"LATER"))).toList();
        var files=attachments.parse(loan.getAttachmentsJson()).stream()
            .filter(file->!Boolean.TRUE.equals(file.get("superseded"))).toList();
        boolean fixed="AMOUNT".equals(stored.getInterestEntry());
        String basis="CUSTOM".equals(stored.getLoanMode())?stored.getInterestBasis():"ANNUAL";
        return new QueueReviewEvidence(application,supportingGuarantors(actor,application),stored.getIncome(),stored.getOtherDebt(),
            stored.getInformationSource(),fixed?null:reviewMoney(snapshot,"interestRate"),basis,
            fixed?reviewMoney(snapshot,"interestAmount"):null,Objects.toString(snapshot.get("interestMethod"),null),
            tenure==null?null:tenure.value(),tenure==null?"OPEN":tenure.unit(),Objects.toString(snapshot.get("repaymentFrequency"),null),loan.getInstallmentAmount(),
            policy.get("collateralRequired") instanceof Boolean required?required:null,reviewDocuments(actor,loan),files,fees,
            reviewMoney(snapshot,"recordedChargeDeductions"),reviewMoney(snapshot,"recordedNetCashEstimate"),
            simpleGroups.contract(actor,id).orElse(null),snapshot.get("penalty"),reviewMoney(snapshot,"monthlyPrincipalMinimum"),Objects.toString(snapshot.get("accrualMode"),null));
    }

    @Transactional(readOnly=true)
    public Object penaltyAgreement(AppUserPrincipal actor,UUID id) {
        authorize(actor,"VIEW");
        accounting.requirePortfolioLoan(actor,id);
        records.record(actor,id,false);
        return schedules.parseSummary(loans.findById(id).orElseThrow().getFinancialSnapshot()).get("penalty");
    }

    private static BigDecimal reviewMoney(Map<String,?> snapshot,String key) {
        return snapshot.get(key)==null?null:new BigDecimal(snapshot.get(key).toString());
    }
    @Transactional(readOnly=true)
    public Set<UUID> intakeIds(AppUserPrincipal actor,List<UUID> ids) {
        authorize(actor,"VIEW");
        return actor.getClaims().contains("CLIENT_ONBOARDING_VIEW")?records.intakeIds(actor,ids):Set.of();
    }
    @Transactional(readOnly=true)
    public List<Choice> batchAccounts(AppUserPrincipal a,String search,int page) {
        accounting.requireActor(a,"DISBURSEMENT_QUEUE_DISBURSE");
        check(search!=null && search.length()<=100 && page>=0 && page<=10000,"filter");
        return records.accounts(a,"FUNDING_MONEY",search.strip(),page);
    }
    @Transactional(readOnly=true)
    public Map<UUID,QueueFunding> queueFunding(AppUserPrincipal a,List<UUID> ids) {
        accounting.requireActor(a,a.getClaims().contains("DISBURSEMENT_QUEUE_DISBURSE")?"DISBURSEMENT_QUEUE_DISBURSE":"DISBURSEMENT_QUEUE_VIEW");
        check(ids.size()<=25,"filter");
        return records.queueFunding(a,ids);
    }
    @Transactional(readOnly=true)
    public FundingQueuePage fundingQueue(AppUserPrincipal a,String search,String sort,String direction,int page) {
        accounting.requireActor(a,a.getClaims().contains("DISBURSEMENT_QUEUE_DISBURSE")?"DISBURSEMENT_QUEUE_DISBURSE":"DISBURSEMENT_QUEUE_VIEW");
        check(search.length()<=100 && page>=0 && page<=10000
            && Set.of("date","number","applicant","product","amount","deductions","payout","status").contains(sort)
            && Set.of("asc","desc").contains(direction),"filter");
        var rows=records.fundingQueue(a,search.toLowerCase(Locale.ROOT),sort,"desc".equals(direction),page);
        return new FundingQueuePage(rows.stream().limit(25).toList(),rows.size()>25);
    }

    @Transactional(readOnly=true)
    public List<BatchVoucher> batchVouchers(AppUserPrincipal a,UUID id) {
        accounting.requireActor(a,"DISBURSEMENT_QUEUE_DISBURSE");
        var batch=records.fundingBatch(a,id).orElseThrow(()->new AccessDeniedException("Batch unavailable"));
        if(!batch.actor().equals(a.getMemberId()))throw new AccessDeniedException("Batch unavailable");
        return records.fundingVouchers(a,id);
    }

    @Transactional
    public void returnFunding(AppUserPrincipal a,UUID loanId,String reason) {
        accounting.requireActor(a,"DISBURSEMENT_QUEUE_DISBURSE");
        check(records.memberGroupForLoan(a,loanId).isEmpty(),"memberGroup");
        text(reason,500,true);
        sharedLoans.lock(a,loanId);
        records.record(a,loanId,true);
        var loan=loans.findForDisbursement(loanId).orElseThrow();
        check(fundingActor(a,loan) && loan.getApplicantMemberId()!=null && loan.getTopUpSourceLoanId()==null,"batchDetail");
        var returned=records.fundingReturn(a,loanId);
        if(returned.isPresent() && returned.get().equals(reason.strip()) && loan.getStatus()==LoanStatus.WITHDRAWN)return;
        check(loan.getStatus()==LoanStatus.READY_FOR_DISBURSEMENT,"state");
        check(!records.activeFundingAssessment(a,loanId),"returnAssessment");
        records.insertFundingReturn(a,loanId,reason.strip(),clock.now());
        records.groupStatus(a,loanId,"WITHDRAWN",clock.now());
        event(a,loanId,"LOAN_RETURNED_FROM_FUNDING",Map.of("reason",reason.strip()));
    }

    @Transactional(readOnly=true)
    public Optional<String> fundingReturnReason(AppUserPrincipal a,UUID loan) {
        authorize(a,"VIEW");
        return records.fundingReturn(a,loan);
    }
    @Transactional(readOnly=true)
    public boolean canReplaceFunding(AppUserPrincipal a,UUID loan) {
        authorize(a,"VIEW");
        var source=records.groupLoan(a,loan,false);
        return a.getClaims().contains("LOAN_RECORDING_CREATE") && a.getMemberId().equals(source.recorder())
            && !records.fundingReplacementExists(a,loan);
    }
    @Transactional(readOnly=true)
    public RecordForm fundingReplacement(AppUserPrincipal a,UUID loanId) {
        authorize(a,"CREATE");
        var previous=fundingCorrectionSource(a,loanId,false);
        var previousForm=read(previous.getFormData(),RecordForm.class);
        var form=new RecordForm();
        form.setCorrectionOf(loanId);
        form.setClientId(previous.getApplicantMemberId());
        form.setProductId(previous.getLoanProductSettingId());
        form.setPrincipal(previous.getAmount());
        form.setApplicationDate(previousForm.getApplicationDate());
        form.setTenureValue(previousForm.getTenureValue());
        form.setTenureUnit(previousForm.getTenureUnit());
        form.setMonths(previousForm.getMonths());
        form.setMonthlyPrincipalMinimum(previousForm.getMonthlyPrincipalMinimum());
        form.setPurpose(previousForm.getPurpose());
        form.setLoanMode(previousForm.getLoanMode());
        form.setInterestEntry(previousForm.getInterestEntry());
        form.setInterestBasis(previousForm.getInterestBasis());
        form.setInterestPercent(previousForm.getInterestPercent());
        form.setInterestAmount(previousForm.getInterestAmount());
        form.setCustomFrequency(previousForm.getCustomFrequency());
        form.setCustomMethod(previousForm.getCustomMethod());
        form.setChargeMethods(previousForm.getChargeMethods());
        form.setApplicationDetails(new ApplicationDetails());
        return form;
    }

    private LoanApplication fundingCorrectionSource(AppUserPrincipal a,UUID loanId,boolean lock) {
        var source=records.groupLoan(a,loanId,lock);
        check("WITHDRAWN".equals(source.status()) && a.getMemberId().equals(source.recorder())
            && records.fundingReturn(a,loanId).isPresent() && !records.fundingReplacementExists(a,loanId),"state");
        return loans.findById(loanId).orElseThrow();
    }

    @Transactional(timeout=15)
    public FundingPreview previewFunding(AppUserPrincipal a,List<UUID> selected,UUID account,String reference) {
        accounting.requireActor(a,"DISBURSEMENT_QUEUE_DISBURSE");
        return fundingPreview(a,selected,account,reference,false,null);
    }

    private FundingPreview fundingPreview(AppUserPrincipal a,List<UUID> selected,UUID account,String reference,boolean lock,UUID memberGroup) {
        check(selected!=null && !selected.isEmpty() && selected.size()<=(memberGroup==null?25:50) && account!=null
            && selected.stream().noneMatch(Objects::isNull) && new HashSet<>(selected).size()==selected.size(),"batchSelection");
        var money=records.account(a,account,"FUNDING_MONEY",lock);
        text(cleanFundingReference(reference),100,!"CASH".equals(money.purpose()));
        var date=clock.today();
        var rows=new ArrayList<FundingLine>();
        for(UUID id:selected.stream().sorted().toList()) {
            if(lock)sharedLoans.lock(a,id);
            var record=records.record(a,id,lock);
            var loan=(lock?loans.findForDisbursement(id):loans.findById(id)).orElseThrow();
            var group=records.groupLoan(a,id,false);
            String issue=null;
            LocalDate first=null;
            BigDecimal deductions=null;
            if(loan.getStatus()!=LoanStatus.READY_FOR_DISBURSEMENT)issue="recording.error.state";
            else if(!Objects.equals(memberGroup,records.memberGroupForLoan(a,id).orElse(null))
                || loan.getApplicantMemberId()==null || loan.getTopUpSourceLoanId()!=null
                || records.retiredGroup(a,id) || charges.pending(loan).isPresent())issue="recording.error.batchDetail";
            else if(!fundingActor(a,loan))issue="recording.error.customTeller";
            else {
                issue=lock?loans.kycError(id,a.getSaccoId(),a.getStationId(),date)
                    :records.clientKycError(a,loan.getApplicantMemberId(),date);
                if(issue==null)issue=lock?loans.collateralError(id,a.getSaccoId(),a.getStationId(),date)
                    :records.collateralPreviewError(a,id,date);
                if(issue==null && !fundingFeesReady(a,loan))issue="recording.error.upfrontFee";
                first=loan.getTenorMonths()==null?Objects.requireNonNullElse(loan.getFirstRepaymentDate(),loan.getRepaymentFrequency().advance(date, 1)):
                    LoanTenure.fromSnapshot(schedules.parseSummary(loan.getFinancialSnapshot()),loan.getTenorMonths()).firstDate(date,loan.getRepaymentFrequency());
                if(issue==null && (date.isBefore(((java.sql.Date)record.get("application_date")).toLocalDate())
                    || loan.getFirstRepaymentDate()!=null && !loan.getFirstRepaymentDate().equals(first)))issue="recording.error.batchDate";
                var plan=charges.frozen(a,id);
                if(issue==null && plan.managementTotal().signum()>0 && charges.fundingRecoveryAccount(a,id,date).isPresent())
                    issue="recording.error.batchDetail";
                deductions=charges.fundingDeductions(plan,plannedDeductions(plan,collectionMethods(loan)));
                if(issue==null && loan.getAmount().compareTo(deductions)<=0)issue="recording.error.disbursementAmount";
            }
            rows.add(new FundingLine(id,group.number(),group.clientName(),loan.getAmount(),deductions,
                deductions==null?null:loan.getAmount().subtract(deductions),first,disbursementProofRequired(loan),loan.getVersion(),issue));
        }
        BigDecimal principal=rows.stream().filter(r->r.issue()==null).map(FundingLine::principal).reduce(ZERO,BigDecimal::add);
        BigDecimal deductions=rows.stream().filter(r->r.issue()==null).map(FundingLine::deductions).reduce(ZERO,BigDecimal::add);
        String fingerprint=hash(List.of(account,cleanFundingReference(reference),date,rows));
        return new FundingPreview(account,money.label(),date,List.copyOf(rows),principal,deductions,principal.subtract(deductions),fingerprint);
    }

    @Transactional(timeout=30)
    public UUID confirmFunding(AppUserPrincipal a,UUID key,List<UUID> selected,UUID account,String reference,String fingerprint,
            Map<UUID,List<org.springframework.web.multipart.MultipartFile>> proof) {
        accounting.requireActor(a,"DISBURSEMENT_QUEUE_DISBURSE");
        return confirmFunding(a,key,selected,account,reference,fingerprint,proof,null);
    }

    @Transactional(readOnly=true)
    public FundingPreview previewMemberGroupFunding(AppUserPrincipal actor,UUID id,UUID account,String reference) {
        authorizeMemberGroup(actor,"DISBURSEMENT_QUEUE_DISBURSE");
        var group=requiredMemberGroup(actor,id,false);
        check(group.batchId()==null,"state");
        var selected=records.memberGroupLoans(actor,id,clock.today()).stream().map(MemberGroupLoan::loanId).toList();
        return fundingPreview(actor,selected,account,reference,false,id);
    }

    @Transactional(timeout=60)
    public UUID confirmMemberGroupFunding(AppUserPrincipal actor,UUID id,UUID key,UUID account,String reference,
            String fingerprint,Map<UUID,List<org.springframework.web.multipart.MultipartFile>> proof) {
        authorizeMemberGroup(actor,"DISBURSEMENT_QUEUE_DISBURSE");
        var group=requiredMemberGroup(actor,id,true);
        check(group.batchId()==null || group.batchId().equals(key),"state");
        var selected=records.memberGroupLoans(actor,id,clock.today()).stream().map(MemberGroupLoan::loanId).toList();
        return confirmFunding(actor,key,selected,account,reference,fingerprint,proof,id);
    }

    private UUID confirmFunding(AppUserPrincipal a,UUID key,List<UUID> selected,UUID account,String reference,String fingerprint,
            Map<UUID,List<org.springframework.web.multipart.MultipartFile>> proof,UUID memberGroup) {
        int limit=memberGroup==null?25:50;
        check(key!=null && fingerprint!=null && fingerprint.matches("[a-f0-9]{64}") && selected!=null
            && !selected.isEmpty() && selected.size()<=limit && selected.stream().noneMatch(Objects::isNull)
            && proof!=null && proof.size()<=limit && selected.containsAll(proof.keySet()),"batchSelection");
        var evidence=new TreeMap<UUID,String>();
        long bytes=0;
        for(var entry:proof.entrySet()){
            validateFiles(entry.getValue());
            for(var file:entry.getValue())bytes+=file.getSize();
            check(bytes<=25L*1024*1024,"attachments");
            evidence.put(entry.getKey(),uploadHash(entry.getKey(),entry.getValue()));
        }
        var ordered=selected.stream().sorted().toList();
        String hash=hash(List.of(ordered,Objects.toString(account,""),cleanFundingReference(reference),fingerprint,evidence));
        records.lockRequest(a,key);
        var prior=records.fundingBatch(a,key);
        if(prior.isPresent()){
            check(prior.get().actor().equals(a.getMemberId()) && prior.get().payloadHash().equals(hash),"request");
            return key;
        }
        var preview=fundingPreview(a,ordered,account,reference,true,memberGroup);
        check(preview.fingerprint().equals(fingerprint),"batchChanged");
        check(preview.rows().stream().allMatch(row->row.issue()==null),"batchBlocked");
        check(preview.rows().stream().allMatch(row->!row.proof() || proof.getOrDefault(row.loan(),List.of()).stream().anyMatch(file->!file.isEmpty())),"attachments");
        String external=cleanFundingReference(reference);
        if(!external.isEmpty())check(!records.historicalFundingReference(a,account,external),"batchReference");
        records.insertFundingBatch(a,key,preview,external.isEmpty()?null:external,hash,clock.now());
        for(var row:preview.rows()){
            var command=new PostForm();
            command.setRequestKey(UUID.nameUUIDFromBytes(("BATCH_FUNDING/"+key+"/"+row.loan()).getBytes(StandardCharsets.UTF_8)));
            command.setLoanId(row.loan());
            command.setEffectiveDate(preview.date());
            command.setFirstPaymentDate(row.firstDate());
            command.setAmount(row.principal());
            command.setMoneyAccountId(account);
            command.setReference("BD/"+key+"/"+row.loan());
            command.setEvidence(external);
            var posting=disburse(a,command,proof.getOrDefault(row.loan(),List.of()),memberGroup);
            records.linkFundingBatch(a,key,posting.id());
        }
        if(memberGroup!=null)records.linkMemberGroupDisbursement(a,memberGroup,key);
        event(a,key,"LOAN_DISBURSEMENT_BATCH_POSTED",Map.of("count",preview.rows().size(),"account",account,"payout",preview.payout()));
        return key;
    }

    private static String cleanFundingReference(String reference){return Objects.toString(reference,"").strip();}

    private boolean fundingActor(AppUserPrincipal a, LoanApplication loan) {
        if(a.getMemberId().equals(loan.getApplicantMemberId()))return false;
        var policy=schedules.parseSummary(loan.getPolicySnapshot());
        return "DIRECT_FUNDING_V1".equals(policy.get("recordingWorkflowVersion"))
            ? records.directFunder(a,loan.getId()) : records.workflowPayoutAllowed(a,loan.getId()) && allowedTeller(loan,a.getMemberId());
    }

    private Map<String,String> collectionMethods(RecordForm form,com.sacco.mvp.accounting.charges.dto.LoanChargeDtos.Plan plan) {
        var input=form.getChargeMethods();
        check(input!=null && input.size()<=3 && Set.of("APPLICATION","PROCESSING","INSURANCE").containsAll(input.keySet()),"collection");
        var entered=new TreeMap<String,String>();
        input.forEach((kind,value)->{if(value!=null && !value.isBlank())entered.put(kind,value);});
        if(!"INDIVIDUAL".equals(form.getLoanFor()) || form.getTopUpSourceLoanId()!=null || !plan.supported()){
            check(entered.isEmpty(),"collection");
            return Map.of();
        }
        var result=new TreeMap<String,String>();
        for(var term:plan.terms()){
            var method=entered.remove(term.kind());
            String fixed=term.timing().name().equals("DEDUCT")?"DEDUCT":"LATER";
            if(method==null)method=fixed;
            check(Set.of("DEDUCT","LATER","UPFRONT").contains(method)
                && (!"DEDUCT".equals(fixed) || "DEDUCT".equals(method))
                && (!"UPFRONT".equals(method) || ("CONFIGURED".equals(form.getLoanMode()) && !"INSURANCE".equals(term.kind()))),"collection");
            result.put(term.kind(),method);
        }
        check(entered.isEmpty(),"collection");
        return Collections.unmodifiableMap(result);
    }

    private Map<?,?> collectionMethods(LoanApplication loan) {
        var value=schedules.parseSummary(loan.getFinancialSnapshot()).get("chargeCollection");
        return value instanceof Map<?,?> methods?methods:Map.of();
    }

    private static List<UUID> plannedDeductions(com.sacco.mvp.accounting.charges.dto.LoanChargeDtos.Plan plan,Map<?,?> methods) {
        return plan.terms().stream().filter(t->t.timing().name().equals("SEPARATE") && "DEDUCT".equals(methods.get(t.kind())))
            .map(t->t.id()).toList();
    }

    private boolean fundingFeesReady(AppUserPrincipal a,LoanApplication loan) {
        return !collectionMethods(loan).containsValue("UPFRONT") || records.upfrontFeesPaid(a,loan.getId());
    }

    @Transactional
    public Posting postUpfrontFee(AppUserPrincipal a,UUID loanId,String kind,UUID key,UUID account,String reference) {
        return postUpfrontFee(a,loanId,kind,key,account,reference,clock.today());
    }

    @Transactional
    public Posting postUpfrontFee(AppUserPrincipal a,UUID loanId,String kind,UUID key,UUID account,String reference,LocalDate date) {
        authorize(a,"POST");
        check(loanId!=null && kind!=null && Set.of("APPLICATION","PROCESSING").contains(kind) && account!=null && key!=null,"collection");
        check(date!=null && !date.isAfter(clock.today()),"date");
        String ref=cleanFundingReference(reference);
        text(ref,100,true);
        String hash=hash(List.of("UPFRONT_FEE",loanId,kind,account,ref,date));
        records.lockRequest(a,key);
        var prior=records.postRequest(a,key,hash);
        if(prior.isPresent()){
            check(prior.get().actorId().equals(a.getMemberId()),"request");
            return prior.get();
        }
        sharedLoans.lock(a,loanId);
        records.record(a,loanId,true);
        var loan=loans.findForDisbursement(loanId).orElseThrow();
        check(loan.getStatus()==LoanStatus.READY_FOR_DISBURSEMENT && "UPFRONT".equals(collectionMethods(loan).get(kind)),"upfrontFee");
        var term=charges.frozen(a,loanId).terms().stream().filter(t->t.kind().equals(kind)).findFirst()
            .orElseThrow(()->new IllegalArgumentException("recording.error.collection"));
        var product=products.findByIdAndSaccoId(loan.getLoanProductSettingId(),a.getSaccoId())
            .orElseThrow(()->new IllegalArgumentException("recording.error.product"));
        var principal=records.account(a,product.getPrincipalGlAccountId(),"PRINCIPAL");
        var money=records.account(a,account,"MONEY");
        check(Set.of("CASH","BANK","MOBILE_MONEY").contains(money.purpose()),"account");
        var now=clock.now();
        var period=periods.period(a.getSaccoId(),date,a.getMemberId(),now);
        var command=new PostForm();
        command.setLoanId(loanId);command.setRequestKey(key);command.setEffectiveDate(date);
        command.setReference(ref);command.setEvidence(ref);command.setAmount(term.amount());
        UUID posting=UUID.randomUUID(),journal=UUID.randomUUID();
        records.journal(a,journal,posting,command,hash,period,"LOAN_CHARGE_RECEIPT",null,now);
        records.linkUpfrontFee(a,loanId,posting,term.id(),null);
        records.ticket(a,posting,"PAYMENT",command,hash,journal,null,money,principal,null,now);
        var lines=new ArrayList<Object[]>();
        lines.add(new Object[]{account,term.amount(),ZERO});
        lines.addAll(charges.collectUpfront(a,loanId,term,date,journal,posting,ref));
        records.lines(a,journal,lines);
        records.finish(posting,null,ZERO,ZERO,ZERO,term.amount());
        records.postJournal(a,journal,now);
        event(a,posting,"LOAN_UPFRONT_FEE_RECEIVED",Map.of("loan",loanId,"fee",kind,"amount",term.amount()));
        return records.posting(a,posting);
    }

    @Transactional
    public Posting disburse(AppUserPrincipal a,PostForm f){return disburse(a,f,List.of());}
    @Transactional
    public Posting disburse(AppUserPrincipal a,PostForm f,List<org.springframework.web.multipart.MultipartFile> files){
        return disburse(a,f,files,null);
    }

    private Posting disburse(AppUserPrincipal a,PostForm f,List<org.springframework.web.multipart.MultipartFile> files,UUID memberGroup){
        validateFiles(files);
        accounting.requireActor(a,"DISBURSEMENT_QUEUE_DISBURSE");validatePost(f);
        check(Objects.equals(memberGroup,records.memberGroupForLoan(a,f.getLoanId()).orElse(null)),"memberGroup");
        String hash=uploadHash(f,files);records.lockRequest(a,f.getRequestKey());var prior=records.postRequest(a,f.getRequestKey(),hash);if(prior.isPresent())return prior.get();
        sharedLoans.lock(a,f.getLoanId());
        var source=records.topUpSource(a,f.getLoanId());
        if(source.isPresent())records.lockTopUpPair(a,source.get(),f.getLoanId());
        var record=records.record(a,f.getLoanId(),true);var loan=loans.findForDisbursement(f.getLoanId()).orElseThrow();check(loan.getStatus()==LoanStatus.READY_FOR_DISBURSEMENT,"state");
        check(!records.retiredGroup(a,f.getLoanId()),"simpleGroupRetired");
        if(a.getMemberId().equals(loan.getApplicantMemberId()))throw new IllegalArgumentException("staffClient.error.ownLoan");
        if(loan.getApplicantMemberId()==null)check(simpleGroups.simpleForFunding(a,loan.getId()),"simpleGroupRetired");
        check(fundingActor(a,loan),"customTeller");
        check(fundingFeesReady(a,loan),"upfrontFee");
        String kycError=loans.kycError(loan.getId(),a.getSaccoId(),a.getStationId(),clock.today());
        if(kycError!=null)throw new IllegalArgumentException(kycError);
        String collateralError=loans.collateralError(loan.getId(),a.getSaccoId(),a.getStationId(),clock.today());
        if(collateralError!=null)throw new IllegalArgumentException(collateralError);
        var policy=schedules.parseSummary(loan.getPolicySnapshot());
        if(Boolean.TRUE.equals(policy.get("disbursementProofRequired")))check(files.stream().anyMatch(file->!file.isEmpty()),"attachments");
        check(f.getAmount().compareTo(loan.getAmount())==0,"disbursementAmount");LocalDate first=f.getFirstPaymentDate()!=null?f.getFirstPaymentDate():loan.getFirstRepaymentDate();
        var fundingTenure=loan.getTenorMonths()==null?null:LoanTenure.fromSnapshot(schedules.parseSummary(loan.getFinancialSnapshot()),loan.getTenorMonths());
        if(fundingTenure!=null && RepaymentFrequency.forTenureUnit(fundingTenure.unit()) != null){
            var requiredFirst=fundingTenure.firstDate(f.getEffectiveDate(),loan.getRepaymentFrequency());
            check(f.getFirstPaymentDate()==null || requiredFirst.equals(f.getFirstPaymentDate()),loan.getRepaymentFrequency()==RepaymentFrequency.WEEKLY?"weeklyDate":"biweeklyDate");
            first=requiredFirst;
        }
        check(first!=null,"date");
        if(loan.getApplicantMemberId()==null&&loan.getFirstRepaymentDate()!=null)check(Objects.equals(first,loan.getFirstRepaymentDate()),"terms");
        check(!f.getEffectiveDate().isBefore(((java.sql.Date)record.get("application_date")).toLocalDate()) && first.isAfter(f.getEffectiveDate()),"date");
        if(fundingTenure==null)check(!first.isAfter(loan.getRepaymentFrequency().advance(f.getEffectiveDate(), 1)),"date");
        UUID period=periods.period(a.getSaccoId(),f.getEffectiveDate(),a.getMemberId(),clock.now());
        var pendingCharges=charges.pending(loan);
        var chargePlan=charges.frozen(a,loan.getId());
        if(pendingCharges.isPresent()){
            chargePlan=charges.resolvePending(a,loan.getLoanProductSettingId(),pendingCharges.get(),f.getEffectiveDate());
            var financial=schedules.parseSummary(loan.getFinancialSnapshot());
            financial.put("recordedCharges",chargePlan);
            loan.setFinancialSnapshot(write(financial));loans.flush();
            charges.freeze(a,loan.getId(),chargePlan);
        }
        String chargeEvidence=f.getEvidence()==null || f.getEvidence().isBlank()?f.getReference():f.getEvidence();
        charges.assessAtFunding(a,loan.getId(),f.getEffectiveDate(),chargeEvidence);
        var deductionIds=new ArrayList<>(f.getDeductChargeIds()==null?List.<UUID>of():f.getDeductChargeIds());
        var methods=collectionMethods(loan);
        if(!methods.isEmpty()){
            var planned=plannedDeductions(chargePlan,methods);
            check(planned.containsAll(deductionIds) && new HashSet<>(deductionIds).size()==deductionIds.size(),"collection");
            deductionIds.clear();
            deductionIds.addAll(planned);
        }
        UUID holding=source.isEmpty() && loan.getApplicantMemberId()!=null && chargePlan.managementTotal().signum()>0
            ?charges.fundingRecoveryAccount(a,loan.getId(),f.getEffectiveDate()).orElse(null):null;
        boolean recoverThroughRepayments=false;
        if(holding!=null){
            var managementTerms=chargePlan.terms().stream().filter(term->!"INSURANCE".equals(term.kind())).toList();
            check(managementTerms.stream().noneMatch(term->deductionIds.contains(term.id())),"disbursementAmount");
            var insuranceDeductions=charges.fundingDeductions(chargePlan,deductionIds);
            check(f.getActualCashPaid()!=null,"disbursementAmount");money(f.getActualCashPaid());
            recoverThroughRepayments=f.getActualCashPaid().compareTo(f.getAmount())<0;
            if(recoverThroughRepayments){
                check(f.getActualCashPaid().compareTo(f.getAmount().subtract(insuranceDeductions).subtract(chargePlan.managementTotal()))==0,"disbursementAmount");
                check(f.getFeeReceivingAccountId()==null && Objects.toString(f.getFeePaymentReference(),"").isBlank(),"feePayment");
                managementTerms.forEach(term->deductionIds.add(term.id()));
            }else{
                check(f.getActualCashPaid().compareTo(f.getAmount())==0 && insuranceDeductions.signum()==0,"disbursementAmount");
                text(f.getFeePaymentReference(),80,true);
                var receiving=records.account(a,f.getFeeReceivingAccountId(),"MONEY");
                check(Set.of("CASH","BANK").contains(receiving.purpose()),"feePayment");
                authorize(a,"POST");
            }
        }else check(f.getActualCashPaid()==null && f.getFeeReceivingAccountId()==null && Objects.toString(f.getFeePaymentReference(),"").isBlank(),"feePayment");
        BigDecimal deductions=charges.fundingDeductions(chargePlan,deductionIds);
        var linked=productAccounts.bind(a,loan.getId(),loan.getLoanProductSettingId(),null,"DISBURSEMENT");
        check(f.getPrincipalAccountId()==null || f.getPrincipalAccountId().equals(linked.principalId()),"account");
        var money=records.account(a,f.getMoneyAccountId(),"FUNDING_MONEY");var principal=records.account(a,linked.principalId(),"PRINCIPAL");
        TopUpQuote settlement=source.isPresent()?calculateTopUpQuote(a,source.get(),f.getEffectiveDate(),loan.getId()):null;
        Choice settlementInterest=null;
        if(settlement!=null){
            check(loan.getApplicantMemberId().equals(settlement.clientId()),"client");
            check(f.getSettlementSequence()!=null && f.getSettlementSequence()==settlement.sequence() && f.getSettlementPrincipal()!=null && f.getSettlementInterest()!=null
                && f.getSettlementPrincipal().compareTo(settlement.principal())==0 && f.getSettlementInterest().compareTo(settlement.interest())==0,"topUpChanged");
            check((settlement.charges().signum()==0 && f.getSettlementCharges()==null || f.getSettlementCharges()!=null && f.getSettlementCharges().compareTo(settlement.charges())==0)
                && (settlement.chargeSequence()==0 && f.getSettlementChargeSequence()==null || f.getSettlementChargeSequence()!=null && f.getSettlementChargeSequence()==settlement.chargeSequence()),"topUpChanged");
            check(f.getAmount().subtract(deductions).compareTo(settlement.total())>0,"topUpCash");text(f.getEvidence(),500,true);
            if(settlement.interest().signum()>0){var sourceAccounts=productAccounts.required(a,source.get());check(f.getInterestAccountId()==null || f.getInterestAccountId().equals(sourceAccounts.interestId()),"account");settlementInterest=records.account(a,sourceAccounts.interestId(),"INTEREST");}
        }else check(f.getInterestAccountId()==null,"account");
        UUID id=UUID.randomUUID(),journal=UUID.randomUUID();var now=clock.now();
        if(settlement==null)records.journal(a,journal,id,f,hash,period,deductions.signum()>0?"LOAN_CHARGE_FUNDING":"DISBURSEMENT",null,now);
        else records.topUpJournal(a,id,journal,f,hash,period,null,now);
        if(loan.getApplicantMemberId()==null)check(simpleGroups.fund(a,loan.getId(),id,journal,f.getEffectiveDate()),"simpleGroupRetired");
        records.ticket(a,id,"DISBURSEMENT",f,hash,journal,null,money,principal,null,now);
        var schedule=schedules.buildSchedule(loan,f.getEffectiveDate(),first,loan.getRepaymentFrequency(),null,f.getReference(),f.getNotes());
        loan.setFirstRepaymentDate(first);
        loan.setStatus(LoanStatus.DISBURSED);loan.setDisbursementDate(f.getEffectiveDate());loan.setDisbursementReference(f.getReference().strip());loan.setDisbursementNotes(f.getNotes().strip());
        loan.setAttachmentsJson(attachments.store(loan.getId(),files,loan.getAttachmentsJson(),LoanAttachmentService.CATEGORY_DISBURSEMENT_PROOF));
        disbursementNumbers.assign(loan,a.getMemberId(),f.getEffectiveDate());
        loan.setRepaymentScheduleJson(schedule.scheduleJson());loan.setFinalDueDate(schedule.finalDueDate());loan.setUpdatedAt(now);loans.saveAndFlush(loan);
        if(settlement==null){repayments.openAtDisbursement(loan);var lines=new ArrayList<Object[]>();lines.add(new Object[]{principal.id(),f.getAmount(),ZERO});check(f.getAmount().compareTo(deductions)>0,"disbursementAmount");lines.add(new Object[]{money.id(),ZERO,f.getAmount().subtract(deductions)});lines.addAll(charges.collect(a,loan.getId(),"DEDUCT",deductions,f.getEffectiveDate(),journal,id,chargeEvidence,f.getNotes(),deductionIds));records.lines(a,journal,lines);
            if(recoverThroughRepayments)charges.recordFundingRecovery(a,journal,chargePlan,holding);
        }
        else {
            repayments.openAtTopUp(loan);
            UUID transaction=repayments.settleRecordedTopUp(source.get(),a,f.getEffectiveDate(),f.getRequestKey(),id,settlement.sequence(),settlement.principal(),settlement.interest());
            loans.flush();
            records.insertTopUp(a,id,source.get(),id,transaction,journal,f,hash,settlement,null,now,deductions);
            var lines=new ArrayList<Object[]>();lines.add(new Object[]{principal.id(),f.getAmount(),ZERO});lines.add(new Object[]{records.principalAccount(source.get()),ZERO,settlement.principal()});
            lines.add(new Object[]{money.id(),ZERO,f.getAmount().subtract(settlement.total()).subtract(deductions)});if(settlementInterest!=null)lines.add(new Object[]{settlementInterest.id(),ZERO,settlement.interest()});
            lines.addAll(charges.collect(a,source.get(),"SETTLE",settlement.charges(),f.getEffectiveDate(),journal,id,f.getEvidence(),f.getNotes()));
            lines.addAll(charges.collect(a,loan.getId(),"DEDUCT",deductions,f.getEffectiveDate(),journal,id,chargeEvidence,f.getNotes(),deductionIds));
            records.lines(a,journal,lines);
        }
        records.finish(id,null,f.getAmount(),ZERO,f.getAmount());records.postJournal(a,journal,now);
        if(holding!=null && !recoverThroughRepayments){
            var fee=new PostForm();
            fee.setRequestKey(UUID.nameUUIDFromBytes(("FUNDING_FEE/"+f.getRequestKey()).getBytes(StandardCharsets.UTF_8)));
            fee.setLoanId(loan.getId());fee.setEffectiveDate(f.getEffectiveDate());fee.setMoneyAccountId(f.getFeeReceivingAccountId());
            fee.setAmount(chargePlan.managementTotal());fee.setReference(f.getFeePaymentReference().strip());fee.setEvidence(f.getFeePaymentReference().strip());
            var received=repay(a,fee);
            check(received.charges().compareTo(fee.getAmount())==0 && received.principal().signum()==0 && received.interest().signum()==0,"feePayment");
            charges.linkFundingFeeReceipt(id,received.id());
        }
        reviews.save(ManagerReview.builder().id(UUID.randomUUID()).loanApplicationId(loan.getId()).managerMemberId(a.getMemberId()).reviewStage(ApprovalWorkflowStage.DISBURSEMENT_OFFICER).decision(ManagerDecision.ACCEPT).reasons(f.getNotes()).createdAt(now).build());
        routing.announceRecordedDisbursement(loan,a.getMemberId());
        if(outbox!=null && record.get("actor_id") instanceof UUID recorder)
            outbox.enqueue("LOAN_WORKFLOW",id,"LOAN_WORKFLOW_PAID_OUT",recorder,a.getMemberId(),a.getSaccoId(),
                a.getStationId(),Map.of("loanId",loan.getId()));
        event(a,id,"LOAN_DISBURSEMENT_POSTED",Map.of("loan",loan.getId(),"amount",f.getAmount()));return records.posting(a,id);
    }
    @Transactional
    public Posting repay(AppUserPrincipal a,PostForm f){
        authorize(a,"POST");validatePost(f);var policy=repaymentPolicies.effective(a,f.getEffectiveDate(),false);String hash=hash(f);records.lockRequest(a,f.getRequestKey());var prior=records.postRequest(a,f.getRequestKey(),hash);if(prior.isPresent())return prior.get();
        records.record(a,f.getLoanId(),true);simpleGroups.payment(a,f.getLoanId(),f.getSharedPayer());UUID period=periods.period(a.getSaccoId(),f.getEffectiveDate(),a.getMemberId(),clock.now());
        var linked=productAccounts.required(a,f.getLoanId());UUID principalId=records.principalAccount(f.getLoanId());check(principalId.equals(linked.principalId()),"productPrincipalMismatch");check(f.getPrincipalAccountId()==null || principalId.equals(f.getPrincipalAccountId()),"account");
        check(f.getInterestAccountId()==null || linked.interestId().equals(f.getInterestAccountId()),"account");
        var principal=records.account(a,principalId,"PRINCIPAL");var money=records.account(a,f.getMoneyAccountId(),"MONEY");
        var interest=records.account(a,linked.interestId(),"INTEREST");
        var balance=repayments.paymentBalance(f.getLoanId(),a,f.getEffectiveDate());var feeBalance=charges.balance(a,f.getLoanId(),LocalDate.MAX);
        check(feeBalance.lastDate()==null || !f.getEffectiveDate().isBefore(feeBalance.lastDate()),"date");
        var allocation=chargeAllocation(f.getAmount(),balance.dueInterest(),balance.outstandingPrincipal(),feeBalance.outstanding());
        var recoveredFees=charges.allocateRecovery(a,charges.recoveryBalances(a,f.getLoanId(),f.getEffectiveDate()),allocation.principal());
        UUID id=UUID.randomUUID(),journal=UUID.randomUUID();var now=clock.now();records.journal(a,journal,id,f,hash,period,allocation.charges().signum()>0?"LOAN_CHARGE_RECEIPT":"PAYMENT",null,now);
        records.ticket(a,id,"PAYMENT",f,hash,journal,null,money,principal,interest,now);
        var feeLines=charges.collect(a,f.getLoanId(),"COLLECT",allocation.charges(),f.getEffectiveDate(),journal,id,f.getEvidence(),f.getNotes());
        var debtAmount=f.getAmount().subtract(allocation.charges());
        var channel="OTHER".equals(money.purpose())?LoanRepaymentTransaction.Channel.CASH_EQUIVALENTS:LoanRepaymentTransaction.Channel.valueOf(money.purpose());
        var receipt=debtAmount.signum()==0?null:repayments.postRecorded(f.getLoanId(),a,new LoanRepaymentLedgerService.PaymentCommand(debtAmount,f.getEffectiveDate(),channel,f.getReference().strip(),f.getRequestKey(),policy.id(),false));
        loans.flush();
        check(allocation.interest().signum()==0 || interest!=null,"interestAccount");var lines=new ArrayList<Object[]>();lines.add(new Object[]{money.id(),f.getAmount(),ZERO});
        if(allocation.principal().signum()>0)lines.add(new Object[]{principal.id(),ZERO,allocation.principal()});if(allocation.interest().signum()>0)lines.add(new Object[]{interest.id(),ZERO,allocation.interest()});lines.addAll(feeLines);
        records.lines(a,journal,lines);charges.recordRecoveryPayments(a,journal,recoveredFees);
        records.finish(id,receipt==null?null:receipt.id(),allocation.principal(),allocation.interest(),records.loan(a,f.getLoanId(),clock.today()).outstandingPrincipal(),allocation.charges());
        sharedLoans.payment(a,f.getLoanId(),records.posting(a,id),f.getSharedPayer());records.postJournal(a,journal,now);
        event(a,id,"LOAN_REPAYMENT_POSTED",Map.of("loan",f.getLoanId(),"amount",f.getAmount()));return records.posting(a,id);
    }
    @Transactional
    public Posting reverse(AppUserPrincipal a,UUID originalId,UUID key,LocalDate date,String reason){
        check(records.receiptForPosting(a,originalId).isEmpty(),"receiptCorrection");
        return reverseInternal(a,originalId,key,date,reason);
    }
    @Transactional(propagation=Propagation.MANDATORY)
    public Posting reverseReceiptRow(AppUserPrincipal a,UUID receiptId,UUID originalId,UUID key,LocalDate date,String reason){
        check(records.receiptForPosting(a,originalId).filter(receiptId::equals).isPresent(),"receiptCorrection");
        return reverseInternal(a,originalId,key,date,reason);
    }
    private Posting reverseInternal(AppUserPrincipal a,UUID originalId,UUID key,LocalDate date,String reason){
        authorize(a,"REVERSE");check(key!=null,"request");text(reason,500,true);var original=records.posting(a,originalId);check("PAYMENT".equals(original.kind()),"reversal");check(!original.actorId().equals(a.getMemberId()),"independentCorrection");
        var f=new PostForm();f.setRequestKey(key);f.setLoanId(original.loanId());f.setEffectiveDate(date);f.setAmount(original.amount());f.setReference(original.reference());f.setEvidence(original.evidence());f.setNotes(reason.strip());
        validatePost(f);String hash=hash(Map.of("original",originalId,"form",f));records.lockRequest(a,key);var prior=records.postRequest(a,key,hash);if(prior.isPresent())return prior.get();
        records.record(a,original.loanId(),true);original=records.posting(a,originalId);check(original.reversedBy()==null,"reversal");check(!date.isBefore(original.date()),"date");
        var upfront=records.upfrontPosting(a,original.id());
        if(upfront.isEmpty())charges.beforeCorrection(a,original.loanId(),original.id(),date);
        UUID period=periods.period(a.getSaccoId(),date,a.getMemberId(),clock.now());var raw=records.reversedLines(original.journalId());
        // Original accounts are retained; corrections cannot switch the receiving account or allocation.
        var money=new Choice((UUID)raw.stream().filter(l->((BigDecimal)l[2]).signum()>0).findFirst().orElseThrow()[0],original.moneyAccount(),"");
        var principal=new Choice(upfront.isPresent()?upfront.get().getValue():records.principalAccount(original.loanId()),original.principalAccount(),"");
        var interest=original.interest().signum()>0?new Choice(records.postingInterestAccount(original.id()),original.interestAccount(),""):null;
        boolean chargeReceipt=charges.hasCollections(original.journalId());UUID id=UUID.randomUUID(),journal=UUID.randomUUID();var now=clock.now();records.journal(a,journal,id,f,hash,period,chargeReceipt?"LOAN_CHARGE_REVERSAL":"REVERSAL",original.journalId(),now);
        records.ticket(a,id,"REVERSAL",f,hash,journal,original.id(),money,principal,interest,now);
        if(upfront.isPresent())records.linkUpfrontFee(a,original.loanId(),id,upfront.get().getKey(),original.id());
        if(chargeReceipt){charges.undoCollections(a,original.journalId(),journal,id,date,original.evidence(),reason);}
        var receipt=original.transactionId()==null?null:repayments.reverseRecorded(original.loanId(),original.transactionId(),a,key,reason.strip(),date);
        loans.flush();
        records.lines(a,journal,raw);charges.reverseRecovery(a,original.journalId(),journal,"RECOVER","UNDO_RECOVERY");
        records.finish(id,receipt==null?null:receipt.id(),original.principal(),original.interest(),
            upfront.isPresent()?ZERO:records.loan(a,original.loanId(),clock.today()).outstandingPrincipal(),original.charges());
        simpleGroups.correction(a,original.loanId());sharedLoans.reverse(a,original.loanId(),original.id(),id);records.postJournal(a,journal,now);
        event(a,id,"LOAN_REPAYMENT_REVERSED",Map.of("original",originalId));return records.posting(a,id);
    }
    public record LoanExport(Detail detail,List<Posting> payments,com.sacco.mvp.accounting.charges.dto.LoanChargeDtos.Plan charges) { public LoanExport(Detail detail,List<Posting> payments){this(detail,payments,new com.sacco.mvp.accounting.charges.dto.LoanChargeDtos.Plan(null,"","",List.of(),true,""));} }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public LoanExport exportLoan(AppUserPrincipal a,UUID id){
        authorize(a,"EXPORT");var detail=detail(a,id);var rows=records.loanPosts(a,id,501,0);check(rows.size()<=500,"reportLimit");
        return new LoanExport(detail,rows.stream().filter(p->!Set.of("DISBURSEMENT","CHARGE_ASSESS","CHARGE_UNDO").contains(p.kind())).toList(),charges.quotedTerms(a,id));
    }
    @Transactional(readOnly=true) public List<JournalLine> postingLines(AppUserPrincipal a,UUID id){authorize(a,"EXPORT");var posting=records.posting(a,id);accounting.requirePortfolioLoan(a,posting.loanId());return records.journalLines(a,posting.journalId());}
    @Transactional(readOnly=true) public Posting posting(AppUserPrincipal a,UUID id){authorize(a,"VIEW");var entry=records.displayedPosting(a,id);accounting.requirePortfolioLoan(a,entry.loanId());return entry;}
    @Transactional(readOnly=true) public UUID disbursementCorrection(AppUserPrincipal a,UUID id){authorize(a,"VIEW");return records.disbursementCorrection(a,id);}
    @Transactional(readOnly=true) public Optional<Page<ScheduleRow>> actualRepaymentSchedule(AppUserPrincipal actor,UUID loanId,int page){
        authorize(actor,"VIEW");check(page>=0 && page<24,"filter");accounting.requirePortfolioLoan(actor,loanId);records.record(actor,loanId,false);
        if(!repayments.hasLedger(loanId))return Optional.empty();
        var stored=repayments.schedule(loanId,actor,page);
        return Optional.of(new Page<>(stored.stream().map(r->new ScheduleRow(r.number(),r.dueDate(),r.principal(),r.interest(),r.principal().add(r.interest()),r.beginningBalance(),r.endingBalance())).toList(),page,stored.hasNext()));
    }
    @Transactional(readOnly=true)
    public StatementMovements movements(AppUserPrincipal a, UUID client, MovementFilter filter, int page) {
        authorize(a,"VIEW");
        check(page>=0 && page<=10000 && (filter.from()==null || filter.through()==null
            || !filter.from().isAfter(filter.through())),"filter");
        statementClient(a,client);
        var loan = selectedMovementChoice(a,client,false,filter.loanId());
        var product = selectedMovementChoice(a,client,true,filter.productId());
        var rows = records.clientPosts(a,client,filter,26,page*25);
        return new StatementMovements(new Page<>(rows.stream().limit(25).toList(),page,rows.size()>25),loan,product);
    }

    @Transactional(readOnly=true)
    public List<Choice> movementChoices(AppUserPrincipal a, UUID client, String category, String search, int page) {
        authorize(a,"VIEW");
        check(Set.of("loans","products").contains(category) && search.length()<=100 && page>=0 && page<=10000
            && search.chars().noneMatch(Character::isISOControl),"filter");
        statementClient(a,client);
        return records.statementMovementChoices(a,client,category.equals("products"),search.strip().toLowerCase(Locale.ROOT),26,page*25,null);
    }

    private Choice selectedMovementChoice(AppUserPrincipal a, UUID client, boolean products, UUID id) {
        if (id == null) return null;
        return records.statementMovementChoices(a,client,products,"",1,0,id).stream().findFirst()
            .orElseThrow(() -> new AccessDeniedException("Loan or product unavailable"));
    }

    private StatementClient statementClient(AppUserPrincipal a, UUID client) {
        var record=records.statementClient(a,client,accounting.portfolioOfficer(a))
            .orElseThrow(() -> new AccessDeniedException("Client unavailable"));
        if(!record.visible())throw new com.sacco.mvp.security.MissingPermissionException(UserClaim.OTHER_OFFICER_PORTFOLIOS_VIEW);
        return record.client();
    }
    public record LoanStatementView(StatementExport source,Posting opening,int page,boolean hasNext) {}
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public LoanStatementView loanStatement(AppUserPrincipal a,UUID client,UUID loan,int page,boolean export){
        authorize(a,export?"EXPORT":"VIEW");check(page>=0 && page<=10000,"filter");
        var owner=statementClient(a,client);
        var record=records.loan(a,loan,clock.today());
        if(!Objects.equals(record.clientId(),client))throw new org.springframework.security.access.AccessDeniedException("Loan outside client statement");
        Set<UserClaim> claims=export?Set.of():accounting.actorClaims(a);
        boolean viewReceipts=claims.contains(UserClaim.ACCOUNTING_BUSINESS_VIEW);
        var rows=records.statementPosts(a,loan,export?501:26,export?0:page*25,viewReceipts,
            claims.contains(UserClaim.GROUP_LENDING_VIEW),viewReceipts?accounting.portfolioOfficer(a):null);
        if(export)check(rows.size()<=500,"reportLimit");
        return new LoanStatementView(new StatementExport(owner,List.of(record),export?rows:rows.stream().limit(25).toList(),records.statementTerms(a,client,loan)),records.loanOpening(a,loan).orElse(null),page,!export && rows.size()>25);
    }
    public record StatementExport(StatementClient client,List<LoanRow> loans,List<StatementMovement> movements,List<StatementTerms> terms) {}
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public BalanceExport exportStatement(AppUserPrincipal a, UUID client) {
        authorize(a,"EXPORT");
        var owner = statementClient(a,client);
        var today = clock.today();
        var loans = records.statementBalances(a,client,today,501);
        check(loans.size()<=500,"reportLimit");
        return new BalanceExport(owner,loans,today);
    }

    @Transactional(readOnly=true)
    public Statement statement(AppUserPrincipal a, UUID client, int page) {
        return statement(a,client,page,0);
    }

    @Transactional(readOnly=true)
    public Statement statement(AppUserPrincipal a, UUID client, int page, int groupPage) {
        authorize(a,"VIEW");
        check(groupPage>=0 && groupPage<=10000,"filter");
        var f = new Filter("",null,null,"","newest",page,client);
        filter(f,false);
        var owner = statementClient(a,client);
        var today = clock.today();
        var totals = records.clientTotals(a,f,today,accounting.portfolioOfficer(a));
        var rows = records.loans(a,f,today,26,page*25,accounting.portfolioOfficer(a));
        var groupRows = "CLIENT".equals(owner.kind()) ? records.statementGroupLoans(a,client,26,groupPage*25) : List.<StatementGroupLoan>of();
        return new Statement(owner,(BigDecimal)totals.get("principal"),(BigDecimal)totals.get("interest"),
            (BigDecimal)totals.get("arrears"),(BigDecimal)totals.get("future_interest"),((Number)totals.get("loans")).longValue(),
            new Page<>(rows.stream().limit(25).toList(),page,rows.size()>25),(BigDecimal)totals.get("charges"),
            new Page<>(groupRows.stream().limit(25).toList(),groupPage,groupRows.size()>25));
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ) public List<Posting> report(AppUserPrincipal a,String kind,Filter f){authorize(a,"EXPORT");filter(f,true);kind(kind);var total=records.totals(a,kind,f,accounting.portfolioOfficer(a));check(total.count()<=500,"reportLimit");return records.posts(a,kind,f,500,0,accounting.portfolioOfficer(a));}
    @Transactional(readOnly=true) public Totals totals(AppUserPrincipal a,String kind,Filter f){authorize(a,"VIEW");filter(f,true);kind(kind);return records.totals(a,kind,f,accounting.portfolioOfficer(a));}
    private LoanProductSetting product(AppUserPrincipal a,RecordForm f){
        if(f.getTopUpSourceLoanId()!=null)
            check("CONFIGURED".equals(f.getLoanMode()) && f.getProductId()!=null,"topUpReplacementProduct");
        if ("CUSTOM".equals(f.getLoanMode())) {
            var configured=products.findBySaccoIdAndCustomRecordingConfigurationTrue(a.getSaccoId()).orElseThrow(()->new IllegalArgumentException("recording.error.customConfiguration"));
            check(configured.getStatus()==LoanProductStatus.ACTIVE,"customConfiguration");
            check(Set.of("PERCENTAGE","AMOUNT").contains(f.getInterestEntry()) && Set.of("WHOLE_LOAN","ANNUAL").contains(f.getInterestBasis()) && f.getCustomFrequency()!=null && f.getCustomMethod()!=null,"terms");
            if(f.getCustomMethod()==InterestMethod.REDUCING_BALANCE && !"PERCENTAGE".equals(f.getInterestEntry()))
                throw new FieldValidation("interestEntry","recording.error.terms");
            BigDecimal rate=BigDecimal.ZERO;
            if("AMOUNT".equals(f.getInterestEntry())){
                try{nonnegativeMoney(f.getInterestAmount());}catch(IllegalArgumentException e){throw new FieldValidation("interestAmount",e.getMessage());}
            }else{
                var percent=f.getInterestPercent();
                if(percent==null || percent.signum()<0 || percent.compareTo(new BigDecimal("10000"))>0 || percent.scale()>4)
                    throw new FieldValidation("interestPercent","recording.error.terms");
                rate=percent.movePointLeft(2);
            }
            try {
                var term=tenure(f);
                term.payments(f.getCustomFrequency());
                f.setTenureUnit(term.unit());
                f.setMonths(term.compatibilityMonths());
            } catch (IllegalArgumentException e) {
                throw new FieldValidation("tenureValue",e.getMessage());
            }
            // Keep the insurance ceiling while staff enter the custom loan's fee amounts.
            return LoanProductSetting.builder().id(configured.getId()).saccoId(a.getSaccoId()).loanType(LoanType.CUSTOMIZED_LOAN).productName(configured.getDisplayName()).interestRate(rate).interestMethod(f.getCustomMethod()).repaymentFrequency(f.getCustomFrequency()).guarantorsRequired(0).applicationFee(BigDecimal.ZERO).processingFeeRate(BigDecimal.ZERO).insuranceRate(configured.getInsuranceRate()).build();
        }
        var p=products.findByIdAndSaccoId(f.getProductId(),a.getSaccoId()).orElseThrow(()->new IllegalArgumentException("recording.error.product"));check(p.isAvailableForApplications() && p.getInterestRate()!=null && p.getInterestMethod()!=null,"product");
        if(f.getTopUpSourceLoanId()!=null)check(p.isTopUpAllowed() && !p.isCustomRecordingConfiguration(),"topUpReplacementProduct");
        check((p.getMinimumAmount()==null || f.getPrincipal().compareTo(p.getMinimumAmount())>=0) && (p.getMaximumAmount()==null || f.getPrincipal().compareTo(p.getMaximumAmount())<=0),"productLimits");
        if (p.isMonthlyMinimum()) {
            LoanAmortizationCalculator.openEndedQuote(f.getPrincipal(), f.getMonthlyPrincipalMinimum(), p.getInterestRate(), p.getInterestAccrualMode(), p.getResolvedRepaymentFrequency());
            f.setMonths(null);
            f.setTenureUnit(null);
            f.setTenureValue(null);
            return p;
        }
        f.setMonthlyPrincipalMinimum(null);
        try {
            Integer value=f.getTenureValue();
            if(value==null && "MONTHS".equals(p.getResolvedTenureUnit()))value=f.getMonths();
            var term=LoanTenure.forProduct(p,f.getTenureUnit(),value);
            f.setTenureUnit(term.unit());
            f.setMonths(term.compatibilityMonths());
        } catch (IllegalArgumentException e) {
            throw new FieldValidation("tenureValue",e.getMessage());
        }
        return p;}
    private LoanTenure tenure(RecordForm f){
        Integer value=f.getTenureValue()==null?f.getMonths():f.getTenureValue();
        check(value!=null,"terms");
        String unit=f.getTenureUnit();
        return new LoanTenure(unit==null?"MONTHS":unit,value);
    }
    private LoanAmortizationCalculator.Result calculate(RecordForm f,LoanProductSetting p){
        if (p.isMonthlyMinimum()) return LoanAmortizationCalculator.openEndedQuote(
            f.getPrincipal(), f.getMonthlyPrincipalMinimum(), p.getInterestRate(), p.getInterestAccrualMode(), p.getResolvedRepaymentFrequency());
        var term=tenure(f);BigDecimal flat=term.flatInterest(f.getPrincipal(),p.getInterestRate());
        if("CUSTOM".equals(f.getLoanMode()))flat="AMOUNT".equals(f.getInterestEntry())?f.getInterestAmount():"WHOLE_LOAN".equals(f.getInterestBasis())?f.getPrincipal().multiply(p.getInterestRate()).setScale(2,RoundingMode.HALF_UP):flat;
        return term.calculate(f.getPrincipal(),p.getInterestRate(),p.getInterestMethod(),p.getResolvedRepaymentFrequency(),null,flat,
            "CUSTOM".equals(f.getLoanMode()) && p.getInterestMethod()==InterestMethod.REDUCING_BALANCE && "WHOLE_LOAN".equals(f.getInterestBasis()));
    }
    private List<ScheduleRow> scheduleRows(LoanAmortizationCalculator.Result calculation,LoanApplication loan){
        var result=new ArrayList<ScheduleRow>(calculation.rows().size());
        var balance=calculation.totalRepayment();
        var term=loan==null || calculation.rows().isEmpty()?null:LoanTenure.fromSnapshot(schedules.parseSummary(loan.getFinancialSnapshot()),loan.getTenorMonths());
        for(var row:calculation.rows()){
            var ending=balance.subtract(row.amount());
            var date=loan==null?null:term.dueDate(loan.getDisbursementDate(),loan.getFirstRepaymentDate(),loan.getRepaymentFrequency(),row.number(),calculation.rows().size());
            result.add(new ScheduleRow(row.number(),date,row.principal(),row.interest(),row.amount(),balance,ending));
            balance=ending;
        }
        return result;
    }
    private static void nonnegativeMoney(BigDecimal amount){check(amount!=null && amount.signum()>=0 && amount.scale()<=2 && amount.precision()-amount.scale()<=16,"amount");}
    private static void validateFiles(List<org.springframework.web.multipart.MultipartFile> files){check(files!=null && files.size()<=10 && files.stream().allMatch(f->f.getSize()<=25L*1024*1024),"attachments");}
    @Transactional(readOnly=true) public List<Map<String,Object>> attachments(AppUserPrincipal a,UUID id){authorize(a,"VIEW");accounting.requirePortfolioLoan(a,id);records.record(a,id,false);return attachments.parse(loans.findById(id).orElseThrow().getAttachmentsJson());}
    @Transactional(readOnly=true)
    public LoanAttachmentService.AttachmentResource attachment(AppUserPrincipal actor,UUID loan,String attachmentId) {
        authorize(actor,"VIEW");
        accounting.requirePortfolioLoan(actor,loan);
        return loanAttachment(actor,loan,attachmentId);
    }

    @Transactional(readOnly=true)
    public LoanAttachmentService.AttachmentResource reviewAttachment(AppUserPrincipal actor,QueueReview review,String attachmentId) {
        authorize(actor,"VIEW");
        return loanAttachment(actor,review.loan().id(),attachmentId);
    }

    private LoanAttachmentService.AttachmentResource loanAttachment(AppUserPrincipal actor,UUID loan,String attachmentId) {
        records.record(actor,loan,false);
        return attachments.load(loan,attachmentId,loans.findById(loan).orElseThrow().getAttachmentsJson());
    }
    @Transactional
    public UUID saveTopUpDraft(AppUserPrincipal actor,RecordForm form,
                               List<org.springframework.web.multipart.MultipartFile> files) {
        authorize(actor,"CREATE");
        deriveTopUp(actor,form);
        return evidence.saveApplication(actor,form,files);
    }

    private TopUpQuote deriveTopUp(AppUserPrincipal actor,RecordForm form) {
        check(form.getTopUpSourceLoanId()!=null && "INDIVIDUAL".equals(form.getLoanFor()),"topUpUnavailable");
        var settlement=topUpQuote(actor,form.getTopUpSourceLoanId(),form.getApplicationDate(),null);
        check(settlement.clientId().equals(form.getClientId()),"client");
        if(form.getTopUpAdditionalAmount()!=null){
            money(form.getTopUpAdditionalAmount());
            form.setPrincipal(settlement.total().add(form.getTopUpAdditionalAmount()));
        }else{
            money(form.getPrincipal());
            var additional=form.getPrincipal().subtract(settlement.total());
            money(additional);
            form.setDerivedTopUpAdditionalAmount(additional);
        }
        return settlement;
    }

    private void validateRecord(RecordForm f){validateRecord(f,false);}
    private void validateRecord(RecordForm f,boolean organization){if(f!=null&&organization)f.setFirstPaymentDate(null);check(f!=null && f.getRequestKey()!=null && (organization?f.getClientId()==null:f.getClientId()!=null) && ("CUSTOM".equals(f.getLoanMode()) || f.getProductId()!=null) && Set.of("CONFIGURED","CUSTOM").contains(f.getLoanMode()),"request");
        money(f.getTopUpSourceLoanId()!=null && f.getTopUpAdditionalAmount()!=null?f.getTopUpAdditionalAmount():f.getPrincipal());
        f.setRequestedPrincipal(f.getPrincipal());
        check(f.getMonthlyPrincipalMinimum()!=null || f.getTenureValue()!=null || f.getMonths()!=null,"terms");
        // Preserve the default for legacy month-only and customised submissions.
        if(f.getTenureUnit()==null && (f.getTenureValue()==null || "CUSTOM".equals(f.getLoanMode())))f.setTenureUnit("MONTHS");
        if(f.getTenureUnit()!=null && !f.getTenureUnit().isBlank() && (f.getTenureValue()!=null || f.getMonths()!=null)){
            try{f.setMonths(tenure(f).compatibilityMonths());}
            catch(IllegalArgumentException e){throw new FieldValidation("tenureValue",e.getMessage());}
        }
        if("CONFIGURED".equals(f.getLoanMode())){f.setInterestEntry("PERCENTAGE");f.setInterestBasis("ANNUAL");f.setInterestPercent(null);f.setInterestAmount(null);}
        check(f.getApplicationDate()!=null && !f.getApplicationDate().isAfter(clock.today()),"date");text(f.getPurpose(),500,true);text(f.getBusiness(),1000,false);text(f.getGuarantors(),1000,false);text(f.getCollateral(),1000,false);text(f.getEvidence(),500,false);text(f.getNotes(),500,false);
        check(Set.of("DECLARED","DOCUMENTED","UNAVAILABLE").contains(f.getInformationSource()),"information");for(var amount:Arrays.asList(f.getIncome(),f.getOtherDebt()))if(amount!=null)check(amount.signum()>=0 && amount.scale()<=2 && amount.precision()-amount.scale()<=16,"amount");}
    private void validatePost(PostForm f){check(f!=null && f.getRequestKey()!=null && f.getLoanId()!=null,"request");money(f.getAmount());check(f.getEffectiveDate()!=null && f.getEffectiveDate().getYear()>=1 && !f.getEffectiveDate().isAfter(clock.today()),"date");text(f.getReference(),100,true);text(f.getEvidence(),500,false);text(f.getNotes(),500,false);}
    static void filter(Filter f,boolean posting){check(f!=null && f.search()!=null && f.search().length()<=100 && f.page()>=0 && f.page()<=10000 && com.sacco.mvp.accounting.dto.RegisterSort.valid(f.sort(),posting?Set.of("number","product","client","loanFor","date","amount","reference","status"):Set.of("number","product","client","loanFor","date","amount","balance","status")),"filter");check(f.from()==null || f.through()==null || !f.from().isAfter(f.through()),"date");check((posting?Set.of("","POSTED","REVERSED","REVERSAL"):Set.of("","DRAFT","SUBMITTED","AWAITING_GUARANTORS","ALL_GUARANTORS_APPROVED","READY_FOR_MANAGER","AWAITING_LOAN_OFFICER","AWAITING_CHAIRPERSON","AWAITING_BOARD","AWAITING_CREDIT_COMMITTEE","AWAITING_ACCOUNTANT","READY_FOR_DISBURSEMENT","MANAGER_REJECTED","LOAN_OFFICER_REJECTED","CHAIRPERSON_REJECTED","BOARD_REJECTED","CREDIT_COMMITTEE_REJECTED","ACCOUNTANT_REJECTED","REJECTED","RECORDED","WITHDRAWN","DISBURSED","PAR","DEFAULTED","PAID","WRITTEN_OFF","DISBURSEMENT_REVERSED")).contains(f.status()),"filter");}
    private void kind(String kind){check(Set.of("DISBURSEMENT","PAYMENT","REVERSAL").contains(kind),"filter");}
    private static void money(BigDecimal amount){check(amount!=null && amount.signum()>0 && amount.scale()<=2 && amount.precision()-amount.scale()<=16,"amount");}
    private static void text(String text,int max,boolean required){check(text!=null && text.length()<=max && (!required || !text.isBlank()) && text.chars().noneMatch(c->c<32 && c!='\n' && c!='\r' && c!='\t'),"text");}
    private static void check(boolean value,String key){if(!value)throw new IllegalArgumentException("recording.error."+key);}
    private String write(Object value){return json.writeValueAsString(value);}
    private <T>T read(String value,Class<T> type){return json.readValue(value,type);}
    private String uploadHash(Object form,List<org.springframework.web.multipart.MultipartFile> files){
        try {var evidence=new ArrayList<String>();for(var file:files)if(!file.isEmpty())evidence.add(Objects.toString(file.getOriginalFilename(),"")+":"+HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(file.getBytes())));return hash(Map.of("form",form,"attachments",evidence));}
        catch(java.io.IOException|java.security.NoSuchAlgorithmException ex){throw new IllegalArgumentException("recording.error.attachments",ex);}
    }
    private String hash(Object value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(write(value).getBytes(StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
    private OffsetDateTime time(Object value){return value instanceof OffsetDateTime t?t:((java.sql.Timestamp)value).toInstant().atOffset(clock.now().getOffset());}
    private void event(AppUserPrincipal a,UUID id,String action,Map<String,Object> detail){audit.logEvent("LOAN_RECORDING",id,action,a.getMemberId(),AuditEventStatus.SUCCESS,action,"LOAN",id.toString(),a.getSaccoId(),a.getStationId(),detail);}

    @Transactional(readOnly=true)
    public boolean recordedForStaff(AppUserPrincipal actor,UUID loan) {
        accounting.requireActor(actor,actor.getClaims().contains("DISBURSEMENT_QUEUE_DISBURSE")?"DISBURSEMENT_QUEUE_DISBURSE":"DISBURSEMENT_QUEUE_VIEW");
        return records.recorded(actor,loan);
    }
    @Transactional(readOnly=true)
    public com.sacco.mvp.staffoffice.dto.OfficeWork.Page officeFunding(AppUserPrincipal actor,String search,String sort,int page) {
        accounting.requireActor(actor,actor.getClaims().contains("DISBURSEMENT_QUEUE_DISBURSE")?"DISBURSEMENT_QUEUE_DISBURSE":"DISBURSEMENT_QUEUE_VIEW");
        var filter=new Filter(search,null,null,"READY_FOR_DISBURSEMENT",sort.equals("number")?"number_asc":sort,page,null);
        filter(filter,false);
        var rows=records.loans(actor,filter,clock.today(),26,page*25,null);
        return new com.sacco.mvp.staffoffice.dto.OfficeWork.Page(rows.stream().limit(25).map(r->new com.sacco.mvp.staffoffice.dto.OfficeWork.Task(
            r.number(),r.client(),"recording.status."+r.status(),r.principal(),"/disbursement/loan-applications/"+r.id())).toList(),page,rows.size()>25);
    }
    @Transactional(readOnly=true)
    public boolean allowedTeller(LoanApplication loan,UUID actor) {
        var policy=schedules.parseSummary(loan.getPolicySnapshot());
        if("GROUP_REVIEW_V1".equals(policy.get("recordingWorkflowVersion")))return true;
        var ids=policy.get("disbursementOfficerIds");
        if("CUSTOM".equals(schedules.parseSummary(loan.getFinancialSnapshot()).get("loanMode")))return ids instanceof List<?> assigned && !assigned.isEmpty() && assigned.contains(actor.toString());
        return !(ids instanceof List<?> assigned) || assigned.contains(actor.toString());
    }
    public boolean disbursementProofRequired(LoanApplication loan) {
        return Boolean.TRUE.equals(schedules.parseSummary(loan.getPolicySnapshot()).get("disbursementProofRequired"));
    }
    @Transactional(readOnly=true)
    public List<Choice> postingAccounts(AppUserPrincipal actor,UUID loan,String category,String search,int page) {
        accounting.requireActor(actor,"DISBURSEMENT_QUEUE_DISBURSE");records.record(actor,loan,false);
        check(fundingActor(actor,loans.findById(loan).orElseThrow()),"customTeller");
        check(Set.of("money","fee-money","principal","interest").contains(category) && search!=null && search.length()<=100 && page>=0 && page<=10000,"filter");
        var purpose=switch(category){case "money"->"FUNDING_MONEY";case "fee-money"->"FEE_MONEY";default->category.toUpperCase(Locale.ROOT);};
        return records.accounts(actor,purpose,search,page);
    }
    @Transactional(readOnly=true)
    public Choice postingAccount(AppUserPrincipal actor,UUID loan,UUID id,String category) {
        accounting.requireActor(actor,"DISBURSEMENT_QUEUE_DISBURSE");records.record(actor,loan,false);
        check(fundingActor(actor,loans.findById(loan).orElseThrow()),"customTeller");
        check(Set.of("MONEY","PRINCIPAL","INTEREST").contains(category),"filter");
        return records.account(actor,id,category.equals("MONEY")?"FUNDING_MONEY":category,false);
    }

    private Map<String,Object> recordedPolicy(LoanProductSetting selectedProduct,String label,Integer guarantors) {
        var policy=new LinkedHashMap<String,Object>();
        if(!selectedProduct.isCustomRecordingConfiguration())policy.put("collateralPolicySource","PRODUCT");
        policy.put("collateralRequired",selectedProduct.isCollateralRequired());policy.put("collateralCoverageRatio",selectedProduct.getResolvedMinCollateralCoverageRatio());
        policy.put("source","ACCOUNTANT_DIRECT");policy.put("product",label);policy.put("guarantorsRequired",guarantors);policy.put("disbursementProofRequired",selectedProduct.isDisbursementProofRequired());policy.put("recordingWorkflowVersion","GROUP_REVIEW_V1");

        return policy;
    }

}
