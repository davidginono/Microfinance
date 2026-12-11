package com.sacco.mvp.service;

import com.sacco.mvp.domain.*;
import com.sacco.mvp.repository.*;
import com.sacco.mvp.security.AppUserPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.*;

@Service
@RequiredArgsConstructor
public class LoanRepaymentLedgerService {
    private static final BigDecimal ZERO = new BigDecimal("0.00");
    private static final int MAX_INSTALLMENTS = 600;
    private final LoanLedgerRepository ledgers;
    private final LoanLedgerInstallmentRepository installments;
    private final LoanRepaymentTransactionRepository transactions;
    private final LoanRepaymentAllocationRepository allocations;
    private final LoanJournalEntryRepository journal;
    private final LoanApplicationRepository loans;
    private final ObjectMapper mapper;
    private final ApplicationClock clock;
    private final AccessControlService access;
    private final AuditService audit;
    private final com.sacco.mvp.accounting.loans.service.LoanPostingGuard accountingGuard;
    private final com.sacco.mvp.accounting.repayment.service.LoanPrepaymentService prepayments;

    public Map<String,String> contractInterestTerms(LoanProductSetting product, LoanTenure tenure) {
        return prepayments.contractTerms(product,tenure);
    }

    @Transactional(readOnly=true)
    public Optional<LocalDate> proposedInterestChange(UUID loan, AppUserPrincipal actor) {
        requireStaff(actor,UserClaim.LOAN_INTEREST_TERMS_UPDATE);
        var ledger=readableLedger(loan,actor);
        if (!prepayments.monthlyInterestEnabled() || !accountingGuard.recordedLoan(loan)
            || !monthlyAmendmentEligible(loans.findById(loan).orElseThrow())
            || prepayments.monthlyTerms(ledger).filter(t -> t.effectiveDate().isAfter(clock.today())).isPresent()) {
            return Optional.empty();
        }
        return nextInterestPeriod(ledger,rows(loan)).map(InterestPeriod::date);
    }

    @Transactional(propagation=Propagation.MANDATORY)
    public boolean recordInterestChange(UUID loan, AppUserPrincipal actor, UUID key, LocalDate expectedDate,
                                        EarlyPayoffInterest payoff, String agreementReference, String approvalReference) {
        requireStaff(actor,UserClaim.LOAN_INTEREST_TERMS_UPDATE);
        readableLedger(loan,actor);
        accountingGuard.lockRecordedLoan(loan,actor);
        var ledger=lockedLedger(loan,actor);
        require(key!=null && expectedDate!=null && payoff!=null,"input");
        var existing=prepayments.monthlyAmendment(ledger,key);
        if (existing.isPresent()) {
            var terms=existing.get();
            require(key.equals(terms.requestKey()) && actor.getMemberId().equals(terms.actor()) && expectedDate.equals(terms.effectiveDate())
                && payoff==terms.payoffInterest() && agreementReference.equals(terms.agreementReference())
                && approvalReference.equals(terms.approvalReference()),"retry");
            return false;
        }
        require(prepayments.monthlyInterestEnabled() && accountingGuard.recordedLoan(loan)
            && monthlyAmendmentEligible(loans.findById(loan).orElseThrow()),"state");
        var latest=prepayments.monthlyTerms(ledger);
        require(latest.filter(t -> t.effectiveDate().isAfter(clock.today()) || t.payoffInterest()==payoff).isEmpty(),"state");
        var period=nextInterestPeriod(ledger,rows(loan)).orElseThrow(() -> new IllegalArgumentException("prepayment.error.state"));
        require(expectedDate.equals(period.date()),"conflict");
        prepayments.amendMonthly(ledger,actor,key,period.date(),period.number(),payoff,agreementReference,approvalReference);
        return true;
    }

    private boolean monthlyAmendmentEligible(LoanApplication loan) {
        return loan.getApplicantMemberId()!=null && loan.getRepaymentFrequency()==RepaymentFrequency.MONTHLY &&
            Set.of(LoanStatus.DISBURSED,LoanStatus.PAR,LoanStatus.DEFAULTED).contains(loan.getStatus()) &&
            prepayments.terms(loan.getId()).isPresent() && !"DAYS".equals(LoanTenure.fromSnapshot(
                mapper.readValue(loan.getFinancialSnapshot(),new TypeReference<Map<String,Object>>() {}),loan.getTenorMonths()).unit());
    }

    private Optional<InterestPeriod> nextInterestPeriod(LoanLedger ledger,List<LoanLedgerInstallment> rows) {
        LocalDate previous=null;
        for (var row:rows) {
            var opening=com.sacco.mvp.accounting.repayment.service.MonthlyInterestCalculator.openingDate(ledger.getDisbursementDate(),previous);
            if (opening.isAfter(clock.today()) && !opening.isAfter(row.getDueDate())) {
                return Optional.of(new InterestPeriod(row.getInstallmentNumber(),opening));
            }
            previous=row.getDueDate();
        }
        return Optional.empty();
    }

    private record InterestPeriod(int number,LocalDate date) {}

    @Transactional(readOnly=true)
    public boolean monthlyPayoffRequired(UUID loan,AppUserPrincipal who,LocalDate date) {
        var ledger=readableLedger(loan,who);
        return ledger.getMonthlyPrincipalMinimum()!=null || prepayments.monthlyActive(ledger,date);
    }

    // Called only by the actual disbursement transaction; never infer an opening balance for an old loan.
    @Transactional(propagation = Propagation.MANDATORY)
    public void openAtDisbursement(LoanApplication loan) {
        if (loan.getTopUpSourceLoanId() != null) {
            return;
        }
        openLedger(loan);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void openAtTopUp(LoanApplication loan) {
        require(loan.getTopUpSourceLoanId()!=null && accountingGuard.recordedLoan(loan.getId()),"state");
        openLedger(loan);
    }

    private void openLedger(LoanApplication loan) {
        require(loan.getStatus() == LoanStatus.DISBURSED && loan.getStationId() != null
            && !loan.getStationId().isBlank() && loan.getDisbursementDate() != null
            && !loan.getDisbursementDate().isAfter(clock.today()), "schedule");
        require(!ledgers.existsById(loan.getId()), "duplicate");
        BigDecimal principal = money(loan.getAmount());
        require(principal.signum() > 0, "amount");
        var terms = mapper.readValue(loan.getFinancialSnapshot(), new TypeReference<Map<String,Object>>() {});
        boolean recurring = LoanAmortizationCalculator.MONTHLY_MINIMUM_VERSION.equals(terms.get("calculationVersion"));
        List<LoanLedgerInstallment> rows = recurring ? List.of() : parseSchedule(loan);
        require(recurring || rows.stream().map(LoanLedgerInstallment::getPrincipal).reduce(ZERO, BigDecimal::add)
            .compareTo(principal) == 0, "schedule");
        LoanLedger ledger = LoanLedger.builder().loanApplicationId(loan.getId()).saccoId(loan.getSaccoId())
            .stationId(loan.getStationId()).loanId(loan.getLoanId()).applicantMemberId(loan.getApplicantMemberId())
            .disbursementDate(loan.getDisbursementDate()).principal(principal).principalPaid(ZERO)
            .interestPaid(ZERO).nextSequence(1).createdAt(clock.now()).build();
        if (recurring) ledger.setMonthlyPrincipalMinimum(new BigDecimal(terms.get("monthlyPrincipalMinimum").toString()));
        ledgers.saveAndFlush(ledger);
        installments.saveAll(rows);
        installments.flush();
        prepayments.bind(ledger,mapper.readValue(loan.getFinancialSnapshot(),new TypeReference<Map<String,Object>>() {}));
        UUID voucher = UUID.randomUUID();
        journal.saveAll(List.of(entry(ledger, null, voucher, "LOAN_PRINCIPAL", principal, ZERO, loan.getDisbursementDate()),
            entry(ledger, null, voucher, "DISBURSEMENT_CLEARING", ZERO, principal, loan.getDisbursementDate())));
        updateProjection(ledger, loan, rows);
    }

    @Transactional(readOnly = true)
    public boolean hasLedger(UUID loanId) {
        return ledgers.existsById(loanId);
    }

    public record PaymentBalance(BigDecimal duePrincipal, BigDecimal dueInterest, BigDecimal outstandingPrincipal) {}
    @Transactional(readOnly = true)
    public PaymentBalance paymentBalance(UUID id, AppUserPrincipal actor, LocalDate effectiveDate) {
        LoanLedger ledger = readableLedger(id, actor);
        require(effectiveDate != null && !effectiveDate.isBefore(ledger.getDisbursementDate()) && !effectiveDate.isAfter(clock.today()), "date");
        if (ledger.getMonthlyPrincipalMinimum()!=null) return minimumBalance(minimumCycles(id,effectiveDate,List.of()), effectiveDate);
        Totals t = totals(rows(id), effectiveDate);
        if(transactions.settledThroughTopUp(id))return new PaymentBalance(ZERO,ZERO,ZERO);
        return new PaymentBalance(t.duePrincipal(), t.dueInterest(), ledger.getPrincipal().subtract(ledger.getPrincipalPaid()));
    }

    public record SettlementQuote(UUID loanId,String loanNumber,LocalDate date,long sequence,BigDecimal principal,
        BigDecimal interest,BigDecimal futureInterest,BigDecimal charges,BigDecimal total,LoanPrepaymentTerms terms,boolean legacy,
        BigDecimal interestCredit,BigDecimal refundDue,boolean monthly,BigDecimal penalties) {
        public BigDecimal ordinaryFees(){return charges.subtract(penalties);}
        public BigDecimal getOrdinaryFees(){return ordinaryFees();}
    }
    @Transactional(readOnly=true)
    public SettlementQuote settlementQuote(UUID id,AppUserPrincipal actor,LocalDate date){
        LoanLedger l=readableLedger(id,actor);
        require(date!=null && !date.isBefore(l.getDisbursementDate()) && !date.isAfter(clock.today().plusYears(1))
            && (l.getLastPaymentDate()==null || !date.isBefore(l.getLastPaymentDate())),"date");
        requireAfterAdjustment(l,date);
        require(!transactions.settledThroughTopUp(id),"state");
        var status=loans.findById(id).orElseThrow().getStatus();require(Set.of(LoanStatus.DISBURSED,LoanStatus.PAR,LoanStatus.DEFAULTED).contains(status),"state");
        var rows=rows(id);var principal=l.getPrincipal().subtract(l.getPrincipalPaid());var policy=prepayments.terms(id);
        var fees=prepayments.charges(l);
        if (l.getMonthlyPrincipalMinimum()!=null) {
            var totals=minimumPayoff(minimumCycles(id,date,List.of()),principal,fees);
            return new SettlementQuote(id,l.getLoanId(),date,l.getNextSequence(),principal,totals.interestDue(),totals.cancelledInterest(),
                fees,totals.cashDue(),null,false,totals.appliedCredit(),totals.refundDue(),true,prepayments.penalties(l));
        }
        var monthly=prepayments.monthlyPayoff(l,rows,date,fees);
        if(monthly.isPresent()){
            var payoff=monthly.get();
            return new SettlementQuote(id,l.getLoanId(),date,l.getNextSequence(),principal,payoff.interestDue(),
                payoff.cancelledInterest(),fees,payoff.cashDue(),policy.map(p->p.rules()).orElse(null),false,
                payoff.appliedCredit(),payoff.refundDue(),true,prepayments.penalties(l));
        }
        var due=totals(rows,date);
        return new SettlementQuote(id,l.getLoanId(),date,l.getNextSequence(),principal,due.dueInterest(),due.futureInterest(),fees,
            principal.add(due.dueInterest()).add(fees),policy.map(p->p.rules()).orElse(null),policy.isEmpty(),ZERO,ZERO,false,prepayments.penalties(l));
    }
    @Transactional
    public void adoptPrepaymentTerms(UUID id,AppUserPrincipal actor,String reason){
        requireStaff(actor,UserClaim.LOAN_INTEREST_WAIVE);LoanLedger l=lockedLedger(id,actor);readableLedger(id,actor);
        require(l.getNextSequence()==1 && l.getPrincipalPaid().signum()==0 && l.getInterestPaid().signum()==0,"state");
        require(ledgers.latestAdjustmentDate(id,l.getSaccoId(),l.getStationId())==null,"state");
        var loan=loans.findById(id).orElseThrow();require(loan.getStatus()==LoanStatus.DISBURSED,"state");
        var snapshot=mapper.readValue(loan.getFinancialSnapshot(),new TypeReference<Map<String,Object>>() {});
        prepayments.adopt(l,actor,InterestMethod.valueOf(String.valueOf(snapshot.get("interestMethod"))),reason);
    }
    @Transactional(readOnly=true)
    public List<com.sacco.mvp.accounting.repayment.repository.LoanPrepaymentRepository.Waiver> interestWaivers(UUID id,AppUserPrincipal actor,int page){
        return prepayments.history(readableLedger(id,actor),page);
    }
    public record WaiverInstallment(UUID id, int number, LocalDate dueDate, BigDecimal principalRemaining,
                                    BigDecimal accrued, BigDecimal eligible) {
        public BigDecimal installmentRemaining() { return principalRemaining.add(eligible); }
    }
    public record WaiverSchedule(String loanNumber, long sequence, boolean legacy, boolean active,
                                 LocalDate disbursedOn, List<WaiverInstallment> installments) {
        public boolean hasEligibleInterest() {
            return installments.stream().anyMatch(row -> row.eligible().signum() > 0);
        }
    }

    @Transactional(readOnly=true)
    public WaiverSchedule waiverSchedule(UUID id,AppUserPrincipal actor,LocalDate date) {
        var ledger=readableLedger(id,actor);
        var loan=loans.findById(id).orElseThrow();
        boolean active=Set.of(LoanStatus.DISBURSED,LoanStatus.PAR,LoanStatus.DEFAULTED).contains(loan.getStatus())
            && !transactions.settledThroughTopUp(id);
        boolean mayWaive=actor.getClaims().contains(UserClaim.LOAN_INTEREST_WAIVE.name());
        boolean validDate=date!=null && !date.isBefore(ledger.getDisbursementDate()) && !date.isAfter(clock.today());
        var amounts=active && mayWaive && validDate?prepayments.earned(id,date):Map.<UUID,BigDecimal>of();
        var schedule=active && mayWaive && validDate?rows(id).stream().map(row->new WaiverInstallment(
            row.getId(),row.getInstallmentNumber(),row.getDueDate(),row.getPrincipal().subtract(row.getPrincipalPaid()),
            prepayments.unpaidEarned(row,amounts),prepayments.unpaidScheduled(row))).toList()
            :List.<WaiverInstallment>of();
        return new WaiverSchedule(ledger.getLoanId(),ledger.getNextSequence(),prepayments.terms(id).isEmpty(),active,ledger.getDisbursementDate(),schedule);
    }

    @Transactional
    public UUID waiveInstallments(UUID id,AppUserPrincipal actor,UUID key,LocalDate date,String reason,
                                     Long sequence,Map<UUID,BigDecimal> parts) {
        if(sequence==null || parts==null || parts.isEmpty() || parts.size()>600
            || parts.values().stream().anyMatch(a->a==null || a.signum()<=0 || a.scale()>2 || a.precision()-a.scale()>16))
            throw new IllegalArgumentException("prepayment.error.amount");
        var selections=new LinkedHashMap<UUID,BigDecimal>();
        parts.forEach((installment,amount)->selections.put(installment,money(amount)));
        var total=selections.values().stream().reduce(ZERO,BigDecimal::add);
        return writeWaiver(id,actor,key,date,total,reason,null,sequence,selections);
    }

    @Transactional
    public UUID reverseInterestWaiver(UUID id,AppUserPrincipal actor,UUID key,LocalDate date,String reason,UUID reverses) {
        if(reverses==null)throw new IllegalArgumentException("prepayment.error.input");
        return writeWaiver(id,actor,key,date,null,reason,reverses,null,null);
    }

    @Transactional
    public UUID waiveInterest(UUID id,AppUserPrincipal actor,UUID key,LocalDate date,BigDecimal amount,String reason,UUID reverses){
        return writeWaiver(id,actor,key,date,money(amount),reason,reverses,null,null);
    }

    private UUID writeWaiver(UUID id,AppUserPrincipal actor,UUID key,LocalDate date,BigDecimal amount,String reason,
                             UUID reverses,Long sequence,Map<UUID,BigDecimal> parts) {
        requireStaff(actor,UserClaim.LOAN_INTEREST_WAIVE);
        if(reverses!=null)requireStaff(actor,accountingGuard.recordedLoan(id)?UserClaim.LOAN_RECORDING_REVERSE:UserClaim.LOAN_REPAYMENTS_REVERSE);
        // All recorded monetary commands lock the owning recorded source before its ledger.
        accountingGuard.lockRecordedLoan(id,actor);
        LoanLedger l=lockedLedger(id,actor);readableLedger(id,actor);
        var loan=loans.findById(id).orElseThrow();require(Set.of(LoanStatus.DISBURSED,LoanStatus.PAR,LoanStatus.DEFAULTED).contains(loan.getStatus()),"state");
        require(date!=null,"date");requireAfterAdjustment(l,date);var rows=rows(id);
        UUID result=prepayments.waive(l,rows,actor,key,date,amount,reason,reverses,sequence,parts);installments.saveAll(rows);installments.flush();
        updateProjection(l,loan,rows);return result;
    }

    public record PreviewAllocation(UUID installmentId,BigDecimal principal,BigDecimal interest,BigDecimal excluded) {}
    public record StagedPayment(LocalDate date,List<PreviewAllocation> allocations) {}
    public record PaymentPreview(PaymentBalance before,BigDecimal principal,BigDecimal interest,BigDecimal principalBalance,List<PreviewAllocation> allocations,BigDecimal charges) {}
    @Transactional(readOnly=true)
    public PaymentPreview previewPayment(UUID id,AppUserPrincipal actor,LocalDate date,BigDecimal amount,List<StagedPayment> prior){
        return previewPayment(id,actor,date,amount,prior,ZERO);
    }

    @Transactional(readOnly=true)
    public PaymentPreview previewPayment(UUID id,AppUserPrincipal actor,LocalDate date,BigDecimal amount,List<StagedPayment> prior,BigDecimal charges){
        var l=readableLedger(id,actor);require(date!=null && !date.isBefore(l.getDisbursementDate()) && !date.isAfter(clock.today()),"date");
        if (l.getMonthlyPrincipalMinimum()!=null) return minimumPayment(l,date,amount,prior,charges);
        var rows=rows(id).stream().map(r->new LoanLedgerInstallment(r.getId(),r.getLoanApplicationId(),r.getInstallmentNumber(),r.getDueDate(),r.getPrincipal(),r.getInterest(),r.getPrincipalPaid(),r.getInterestPaid(),r.getInterestExcluded(),r.getInterestWaived())).toList();
        var collectible=new HashMap<>(prepayments.collectible(id,date));var policy=prepayments.terms(id);
        var dates=new LinkedHashSet<LocalDate>();
        dates.add(date);
        for (var payment:prior) {
            require(payment.date()!=null && !payment.date().isAfter(date) && payment.allocations()!=null,"date");
            dates.add(payment.date());
        }
        var accrualFractions=prepayments.accrualFractions(id,dates,false);
        boolean configured=!accrualFractions.isEmpty();
        var accrued=configured?new HashMap<>(prepayments.earned(id,date)):collectible;
        var collectionFractions=configured && !prior.isEmpty()?prepayments.accrualFractions(id,dates,true):Map.<LocalDate,Map<UUID,BigDecimal>>of();
        int firstMonthly=prepayments.firstMonthlyInstallment(l);
        for(var p:prior){
            var stagedParts=new HashMap<UUID,PreviewAllocation>();p.allocations().forEach(a->stagedParts.put(a.installmentId(),a));
            LocalDate start=l.getDisbursementDate();for(var row:rows){
                var part=stagedParts.get(row.getId());
                if(part!=null){row.setPrincipalPaid(row.getPrincipalPaid().add(part.principal()));row.setInterestPaid(row.getInterestPaid().add(part.interest()));row.setInterestExcluded(row.getInterestExcluded().add(part.excluded()));
                    if(policy.isPresent() && part.excluded().signum()>0){var from=p.date().isAfter(start)?p.date():start;
                        if (configured) {
                            reduceStagedInterest(collectible,collectionFractions,row.getId(),date,p.date(),part.excluded());
                            reduceStagedInterest(accrued,accrualFractions,row.getId(),date,p.date(),part.excluded());
                        } else {
                            BigDecimal fraction=row.getInstallmentNumber()>=firstMonthly
                            ? (date.isBefore(com.sacco.mvp.accounting.repayment.service.MonthlyInterestCalculator.openingDate(
                                l.getDisbursementDate(),row.getInstallmentNumber()==1 ? null : start)) ? ZERO : BigDecimal.ONE)
                            : LoanAmortizationCalculator.periodFraction(from,row.getDueDate(),date,policy.get().rules().dayBasis());
                            collectible.computeIfPresent(row.getId(),(key,value)->value.subtract(part.excluded().multiply(fraction)).max(ZERO));
                        }
                    }
                }
                start=row.getDueDate();
            }
        }
        return calculatePayment(l,rows,date,amount,collectible,accrued,accrualFractions.getOrDefault(date,Map.of()),policy,false,charges);
    }

    private void reduceStagedInterest(Map<UUID,BigDecimal> interest,Map<LocalDate,Map<UUID,BigDecimal>> fractions,
                                      UUID installment,LocalDate date,LocalDate eventDate,BigDecimal excluded) {
        var current=fractions.get(date).get(installment);
        var original=fractions.get(eventDate).get(installment);
        var fraction=current.signum()==0?ZERO:original.compareTo(BigDecimal.ONE)>=0?BigDecimal.ONE:
            current.subtract(original).max(ZERO).divide(BigDecimal.ONE.subtract(original),java.math.MathContext.DECIMAL128);
        interest.computeIfPresent(installment,(key,value)->value.subtract(excluded.multiply(fraction)).max(ZERO));
    }

    private PaymentPreview calculatePayment(LoanLedger l,List<LoanLedgerInstallment> rows,LocalDate date,BigDecimal amount,
        Map<UUID,BigDecimal> earned,Map<UUID,BigDecimal> accrued,Map<UUID,BigDecimal> accrualFractions,
        Optional<com.sacco.mvp.accounting.repayment.repository.LoanPrepaymentRepository.Terms> policy,boolean principalFirst,BigDecimal charges){
        var duePrincipal=ZERO;var dueInterest=ZERO;var outstanding=ZERO;
        for(var row:rows){var p=row.getPrincipal().subtract(row.getPrincipalPaid());outstanding=outstanding.add(p);if(!row.getDueDate().isAfter(date))duePrincipal=duePrincipal.add(p);dueInterest=dueInterest.add(earnedInterest(row,date,earned).subtract(row.getInterestPaid()).max(ZERO));}
        var before=new PaymentBalance(duePrincipal,dueInterest,outstanding);
        var payment=money(amount);
        if (!rows.isEmpty() && date.isBefore(rows.getLast().getDueDate())
                && payment.compareTo(outstanding.add(dueInterest).add(charges))>=0) {
            require(!prepayments.monthlyActive(l,date),"fullPayoff");
        }
        var fees=charges.signum()==0?ZERO:com.sacco.mvp.accounting.repayment.service.RepaymentAllocationCalculator.chargePortion(payment,dueInterest,outstanding,charges);
        var debtAmount=payment.subtract(fees);
        if(fees.signum()>0 && debtAmount.signum()==0)return new PaymentPreview(before,ZERO,ZERO,outstanding,List.of(),fees);
        var split=com.sacco.mvp.accounting.repayment.service.RepaymentAllocationCalculator.allocate(debtAmount,duePrincipal,dueInterest,outstanding,principalFirst?com.sacco.mvp.accounting.repayment.dto.RepaymentPolicyDtos.AllocationOrder.PRINCIPAL_FIRST:com.sacco.mvp.accounting.repayment.dto.RepaymentPolicyDtos.AllocationOrder.INTEREST_FIRST);
        var parts=new LinkedHashMap<UUID,BigDecimal[]>();BigDecimal interestLeft=split.interest(),principalLeft=split.principal();
        for(var row:rows){var take=interestLeft.min(earnedInterest(row,date,earned).subtract(row.getInterestPaid()).max(ZERO));if(take.signum()>0){parts.computeIfAbsent(row.getId(),x->new BigDecimal[]{ZERO,ZERO,ZERO})[1]=take;row.setInterestPaid(row.getInterestPaid().add(take));interestLeft=interestLeft.subtract(take);}
            if(!row.getDueDate().isAfter(date)){take=principalLeft.min(row.getPrincipal().subtract(row.getPrincipalPaid()));if(take.signum()>0){parts.computeIfAbsent(row.getId(),x->new BigDecimal[]{ZERO,ZERO,ZERO})[0]=take;row.setPrincipalPaid(row.getPrincipalPaid().add(take));principalLeft=principalLeft.subtract(take);}}}
        var future=rows.stream().filter(r->r.getDueDate().isAfter(date)).toList();var advances=LoanAmortizationCalculator.allocateAdvance(principalLeft,future.stream().map(r->r.getPrincipal().subtract(r.getPrincipalPaid())).toList(),policy.map(p->p.rules().schedule()).orElse(LoanPrepaymentTerms.Schedule.NEXT_INSTALMENTS));var prepaid=new HashMap<UUID,BigDecimal>();
        for(int n=0;n<future.size();n++){var row=future.get(n);var take=advances.get(n);if(take.signum()>0){parts.computeIfAbsent(row.getId(),x->new BigDecimal[]{ZERO,ZERO,ZERO})[0]=take;prepaid.put(row.getId(),take);row.setPrincipalPaid(row.getPrincipalPaid().add(take));}}
        boolean full=split.principalBalance().signum()==0 && split.interest().compareTo(dueInterest)==0;
        var reductions=prepayments.reductions(l,rows,date,prepaid,full?earned:accrued,accrualFractions,full);
        for(var row:rows){var reduction=reductions.getOrDefault(row.getId(),ZERO);if(policy.isEmpty() && full && row.getDueDate().isAfter(date))reduction=row.getInterest().subtract(row.getInterestPaid()).subtract(row.getInterestExcluded()).subtract(row.getInterestWaived());if(reduction.signum()>0)parts.computeIfAbsent(row.getId(),x->new BigDecimal[]{ZERO,ZERO,ZERO})[2]=reduction;}
        return new PaymentPreview(before,split.principal(),split.interest(),split.principalBalance(),parts.entrySet().stream().map(e->new PreviewAllocation(e.getKey(),e.getValue()[0],e.getValue()[1],e.getValue()[2])).toList(),fees);
    }

    @Transactional(readOnly = true)
    public Page<InstallmentRow> schedule(UUID loanId, AppUserPrincipal actor, int page) {
        require(page >= 0 && page < MAX_INSTALLMENTS / 25, "schedule");
        if(readableLedger(loanId, actor).getMonthlyPrincipalMinimum()!=null){
            var all=minimumSchedule(loanId);
            int start=Math.min(page*25,all.size());
            return new PageImpl<>(all.subList(start,Math.min(start+25,all.size())),PageRequest.of(page,25),all.size());
        }
        var stored=installments.findAllByLoanApplicationIdOrderByInstallmentNumber(loanId, PageRequest.of(page, 25));
        if(stored.isEmpty())return stored.map(r->new InstallmentRow(r.getInstallmentNumber(),r.getDueDate(),r.getPrincipal(),r.getInterest(),r.getPrincipalPaid(),r.getInterestPaid()));
        var beginning=installments.scheduledAmountFrom(loanId,stored.getContent().getFirst().getInstallmentNumber());
        return new PageImpl<>(scheduleRows(stored.getContent(),beginning),stored.getPageable(),stored.getTotalElements());
    }

    @Transactional(readOnly = true)
    public List<InstallmentRow> schedule(UUID loanId, AppUserPrincipal actor) {
        if(readableLedger(loanId,actor).getMonthlyPrincipalMinimum()!=null) return minimumSchedule(loanId);
        var rows=rows(loanId);
        var beginning=rows.stream().map(row->row.getPrincipal().add(row.getInterest())).reduce(ZERO,BigDecimal::add);
        return scheduleRows(rows,beginning);
    }

    @Transactional(readOnly = true)
    public LedgerView view(UUID loanId, AppUserPrincipal actor, int page, int schedulePage) {
        LoanLedger ledger = readableLedger(loanId, actor);
        List<LoanLedgerInstallment> rows = rows(loanId);
        Totals totals = ledgerTotals(ledger,rows, clock.today());
        String financialState=loans.findById(loanId).map(l->l.getStatus().name()).orElse("");
        boolean cancelled=financialState.equals("DISBURSEMENT_REVERSED");
        if(cancelled || transactions.settledThroughTopUp(loanId))totals=new Totals(ZERO,ZERO,ZERO,ZERO,null);
        Page<LoanRepaymentTransaction> transactionPage = transactions.findByLoanApplicationIdOrderBySequenceDesc(loanId,
            PageRequest.of(Math.max(0, Math.min(page, 10000)), 25));
        Map<UUID, UUID> reversed = reversalIds(loanId, transactionPage.getContent().stream().map(LoanRepaymentTransaction::getId).toList());
        Page<Receipt> history = transactionPage.map(t -> receipt(t, ledger.getLoanId(), reversed.get(t.getId())));
        LoanRepaymentTransaction latest = transactions.latestUnreversed(loanId, PageRequest.of(0, 1)).stream()
            .filter(t->t.getKind()==LoanRepaymentTransaction.Kind.PAYMENT)
            .findFirst().orElse(null);
        List<JournalRow> entries = journal.findByLoanApplicationIdOrderByPostedAtDescId(loanId,
            PageRequest.of(0, 30)).stream().map(e -> new JournalRow(e.getVoucherId(), e.getEffectiveDate(),
                e.getAccountCode(), e.getDebit(), e.getCredit())).toList();
        PageRequest scheduleRequest = PageRequest.of(Math.max(0, Math.min(schedulePage, 10000)), 25);
        var displayRows=scheduleRows(rows,rows.stream().map(row->row.getPrincipal().add(row.getInterest())).reduce(BigDecimal.ZERO,BigDecimal::add));
        if(ledger.getMonthlyPrincipalMinimum()!=null) displayRows=minimumSchedule(loanId);
        displayRows=com.sacco.mvp.support.ResourceTableSort.rows("repayments-loan-2",displayRows,Map.<String,java.util.Comparator<InstallmentRow>>of("number",java.util.Comparator.comparing(InstallmentRow::number),"due",java.util.Comparator.comparing(InstallmentRow::dueDate),"beginning",java.util.Comparator.comparing(InstallmentRow::beginningBalance),"payment",java.util.Comparator.comparing(InstallmentRow::scheduledPayment),"principal",java.util.Comparator.comparing(InstallmentRow::principal),"interest",java.util.Comparator.comparing(InstallmentRow::interest),"ending",java.util.Comparator.comparing(InstallmentRow::endingBalance),"principalPaid",java.util.Comparator.comparing(InstallmentRow::principalPaid),"interestPaid",java.util.Comparator.comparing(InstallmentRow::interestPaid)),java.util.Comparator.comparing(InstallmentRow::number));
        Page<InstallmentRow> schedule = new PageImpl<>(displayRows.subList(Math.min((int)scheduleRequest.getOffset(),displayRows.size()), Math.min((int)scheduleRequest.getOffset()+25,displayRows.size())), scheduleRequest, displayRows.size());
        return new LedgerView(loanId, ledger.getLoanId(), ledger.getStationId(), clock.today(),
            cancelled?ZERO:ledger.getPrincipal().subtract(ledger.getPrincipalPaid()), ledger.getPrincipalPaid(), ledger.getInterestPaid(),
            totals.duePrincipal(), totals.dueInterest(), totals.futureInterest(), totals.oldestOverdue(),
            schedule, history, latest == null ? null : latest.getId(),
            entries,financialState,
            latest == null ? null : receipt(latest,ledger.getLoanId(),null));
    }

    @Transactional(readOnly = true)
    public Receipt receipt(UUID loanId, UUID transactionId, AppUserPrincipal actor) {
        LoanLedger ledger = readableLedger(loanId, actor);
        LoanRepaymentTransaction transaction = transactions.findById(transactionId)
            .filter(t -> t.getLoanApplicationId().equals(loanId)).orElseThrow(() -> new AccessDeniedException("Forbidden"));
        return receipt(transaction, ledger.getLoanId(), reversalIds(loanId, List.of(transactionId)).get(transactionId));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Receipt postRecorded(UUID loanId, AppUserPrincipal actor, PaymentCommand command) {
        requireStaff(actor, UserClaim.LOAN_RECORDING_POST);
        require(accountingGuard.recordedLoan(loanId), "state");
        return postInternal(loanId, actor, command);
    }

    private Receipt postInternal(UUID loanId, AppUserPrincipal actor, PaymentCommand command) {
        require(command.channel()!=LoanRepaymentTransaction.Channel.INTERNAL,"channel");
        accountingGuard.repayment(loanId, actor, command);
        LoanLedger ledger = lockedLedger(loanId, actor);
        BigDecimal amount = money(command.amount());
        String reference = text(command.reference(), 100);
        require(amount.signum() > 0 && command.channel() != null && command.requestKey() != null, "amount");
        Optional<LoanRepaymentTransaction> retry = transactions.findBySaccoIdAndStationIdAndRequestKey(
            ledger.getSaccoId(), ledger.getStationId(), command.requestKey());
        if (retry.isPresent()) {
            LoanRepaymentTransaction t = retry.get();
            require(t.getKind() == LoanRepaymentTransaction.Kind.PAYMENT && t.getLoanApplicationId().equals(loanId)
                && t.getAmount().compareTo(amount) == 0 && t.getChannel() == command.channel()
                && t.getChannelReference().equals(reference) && t.getPaymentDate().equals(command.paymentDate())
                && Objects.equals(t.getAllocationPolicyId(),command.policyId()), "retry");
            return receipt(t, ledger.getLoanId(), reversalIds(loanId, List.of(t.getId())).get(t.getId()));
        }
        LocalDate date = command.paymentDate();
        require(date != null && !date.isAfter(clock.today()) && !date.isBefore(ledger.getDisbursementDate())
            && (ledger.getLastPaymentDate() == null || !date.isBefore(ledger.getLastPaymentDate())), "date");
        requireAfterAdjustment(ledger,date);
        require(!transactions.existsBySaccoIdAndStationIdAndChannelAndChannelReferenceAndKind(ledger.getSaccoId(),
            ledger.getStationId(), command.channel(), reference, LoanRepaymentTransaction.Kind.PAYMENT), "duplicate");
        LoanApplication loan = loans.findById(loanId).orElseThrow(() -> new IllegalArgumentException("repayment.error.unavailable"));
        require(Set.of(LoanStatus.DISBURSED, LoanStatus.PAR, LoanStatus.DEFAULTED).contains(loan.getStatus()), "state");
        List<LoanLedgerInstallment> rows = rows(loanId);
        require(!command.principalFirst() || command.policyId()!=null,"request");
        var collectible=prepayments.collectible(loanId,date);
        var configured=prepayments.accrualFractions(loanId,List.of(date),false).getOrDefault(date,Map.of());
        var accrued=configured.isEmpty()?collectible:prepayments.earned(loanId,date);
        boolean recurring=ledger.getMonthlyPrincipalMinimum()!=null;
        var preview=recurring?minimumPayment(ledger,date,amount,List.of(),ZERO):calculatePayment(ledger,rows,date,amount,collectible,accrued,configured,prepayments.terms(loanId),command.principalFirst(),ZERO);
        UUID id = UUID.randomUUID();
        Map<UUID, BigDecimal[]> parts = new LinkedHashMap<>();
        BigDecimal principal=preview.principal(),interest=preview.interest(),excluded=ZERO;
        var byId=new HashMap<UUID,LoanLedgerInstallment>();rows.forEach(r->byId.put(r.getId(),r));
        for(var part:preview.allocations()){
            parts.put(part.installmentId(),new BigDecimal[]{part.principal(),part.interest(),part.excluded()});
            if(!recurring){var row=byId.get(part.installmentId());row.setInterestExcluded(row.getInterestExcluded().add(part.excluded()));}
            excluded=excluded.add(part.excluded());
        }
        LoanRepaymentTransaction transaction = LoanRepaymentTransaction.builder().id(id).loanApplicationId(loanId)
            .saccoId(ledger.getSaccoId()).stationId(ledger.getStationId()).sequence(ledger.getNextSequence())
            .receiptReference("RP-" + id).requestKey(command.requestKey()).kind(LoanRepaymentTransaction.Kind.PAYMENT)
            .channel(command.channel()).channelReference(reference).paymentDate(date).amount(amount)
            .principalAmount(principal).interestAmount(interest).futureInterestExcluded(excluded).actorMemberId(actor.getMemberId())
            .loanStatusBefore(loan.getStatus()).postedAt(clock.now()).allocationPolicyId(command.policyId()).build();
        // The UUID references are deliberately not JPA associations, so flush the parent before child inserts.
        transactions.saveAndFlush(transaction);
        if (recurring) ledgers.recordMinimumAllocations(id,minimumParts(date,preview.allocations()));
        else allocations.saveAll(parts.entrySet().stream().map(p -> LoanRepaymentAllocation.builder().id(UUID.randomUUID())
            .transactionId(id).installmentId(p.getKey()).principalAmount(p.getValue()[0]).interestAmount(p.getValue()[1]).interestExcluded(p.getValue()[2]).build()).toList());
        installments.saveAll(rows);
        ledger.setPrincipalPaid(ledger.getPrincipalPaid().add(principal));
        ledger.setInterestPaid(ledger.getInterestPaid().add(interest));
        ledger.setLastPaymentDate(date);
        ledger.setNextSequence(ledger.getNextSequence() + 1);
        writePaymentJournal(ledger, transaction, false);
        allocations.flush();installments.flush();
        if (recurring ? preview.principalBalance().signum()==0 : totals(rows, LocalDate.MAX).remaining().signum() == 0) {
            loan.setStatus(LoanStatus.PAID);
            loan.setPaidAt(clock.now());
            loan.setPaidMarkedByManagerId(actor.getMemberId());
        }
        updateProjection(ledger, loan, rows);
        audit(transaction);
        return receipt(transaction, ledger.getLoanId(), null);
    }

    private void requireAfterAdjustment(LoanLedger ledger,LocalDate date) {
        LocalDate latest=ledgers.latestAdjustmentDate(ledger.getLoanApplicationId(),ledger.getSaccoId(),ledger.getStationId());
        require(latest==null || !date.isBefore(latest),"adjustmentDate");
        var waiverDate=prepayments.latestWaiverDate(ledger.getLoanApplicationId());
        require(waiverDate==null || !date.isBefore(waiverDate),"adjustmentDate");
    }

    @Transactional
    public Receipt reverse(UUID loanId, UUID paymentId, AppUserPrincipal actor, UUID requestKey, String reason) {
        return reverseAt(loanId,paymentId,actor,requestKey,reason,null);
    }

    /** An approved source correction may take effect in a later open period without rewriting the receipt. */
    @Transactional
    public Receipt reverseAt(UUID loanId, UUID paymentId, AppUserPrincipal actor, UUID requestKey, String reason, LocalDate effectiveDate) {
        requireStaff(actor, UserClaim.LOAN_REPAYMENTS_REVERSE);
        return reverseInternal(loanId,paymentId,actor,requestKey,reason,effectiveDate);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Receipt reverseRecorded(UUID loanId, UUID paymentId, AppUserPrincipal actor, UUID requestKey, String reason, LocalDate effectiveDate) {
        requireStaff(actor, UserClaim.LOAN_RECORDING_REVERSE);
        require(accountingGuard.recordedLoan(loanId), "state");
        return reverseInternal(loanId,paymentId,actor,requestKey,reason,effectiveDate);
    }

    private Receipt reverseInternal(UUID loanId, UUID paymentId, AppUserPrincipal actor, UUID requestKey, String reason, LocalDate effectiveDate) {
        accountingGuard.reversal(loanId, actor, requestKey);
        LoanLedger ledger = lockedLedger(loanId, actor);
        String explanation = text(reason, 500);
        require(requestKey != null, "retry");
        Optional<LoanRepaymentTransaction> retry = transactions.findBySaccoIdAndStationIdAndRequestKey(
            ledger.getSaccoId(), ledger.getStationId(), requestKey);
        if (retry.isPresent()) {
            LoanRepaymentTransaction r = retry.get();
            require(r.getKind() == LoanRepaymentTransaction.Kind.REVERSAL && r.getLoanApplicationId().equals(loanId)
                && paymentId.equals(r.getReversesTransactionId()) && explanation.equals(r.getReason())
                && (effectiveDate==null || effectiveDate.equals(r.getPaymentDate())), "retry");
            return receipt(r, ledger.getLoanId(), null);
        }
        LoanRepaymentTransaction original = transactions.latestUnreversed(loanId, PageRequest.of(0, 1)).stream()
            .findFirst().filter(t -> t.getId().equals(paymentId)).orElseThrow(() -> new IllegalArgumentException("repayment.error.latest"));
        require(original.getKind()==LoanRepaymentTransaction.Kind.PAYMENT,"state");
        prepayments.checkReversal(loanId,original.getSequence());
        require(!original.getActorMemberId().equals(actor.getMemberId()), "checker");
        LocalDate correctionDate=effectiveDate==null?original.getPaymentDate():effectiveDate;
        require(!correctionDate.isBefore(original.getPaymentDate()) && !correctionDate.isAfter(clock.today()),"date");
        requireAfterAdjustment(ledger,correctionDate);
        accountingGuard.reversal(loanId,actor,requestKey,correctionDate,paymentId);
        LoanApplication loan = loans.findById(loanId).orElseThrow(() -> new IllegalArgumentException("repayment.error.unavailable"));
        require(Set.of(LoanStatus.DISBURSED, LoanStatus.PAR, LoanStatus.DEFAULTED, LoanStatus.PAID).contains(loan.getStatus()), "state");
        UUID id = UUID.randomUUID();
        LoanRepaymentTransaction reversal = LoanRepaymentTransaction.builder().id(id).loanApplicationId(loanId)
            .saccoId(ledger.getSaccoId()).stationId(ledger.getStationId()).sequence(ledger.getNextSequence())
            .receiptReference("RV-" + id).requestKey(requestKey).kind(LoanRepaymentTransaction.Kind.REVERSAL)
            .channel(original.getChannel()).channelReference(original.getChannelReference()).paymentDate(correctionDate)
            .amount(original.getAmount()).principalAmount(original.getPrincipalAmount()).interestAmount(original.getInterestAmount()).futureInterestExcluded(original.getFutureInterestExcluded())
            .actorMemberId(actor.getMemberId()).reversesTransactionId(paymentId).reason(explanation)
            .loanStatusBefore(loan.getStatus()).postedAt(clock.now()).allocationPolicyId(original.getAllocationPolicyId()).build();
        List<LoanLedgerInstallment> rows = rows(loanId);
        Map<UUID, LoanLedgerInstallment> byId = new HashMap<>();
        rows.forEach(r -> byId.put(r.getId(), r));
        List<LoanRepaymentAllocation> originalParts = allocations.findByTransactionId(paymentId, PageRequest.of(0, MAX_INSTALLMENTS));
        boolean recurring=ledger.getMonthlyPrincipalMinimum()!=null;
        require(recurring || originalParts.stream().map(p -> p.getPrincipalAmount().add(p.getInterestAmount())).reduce(ZERO, BigDecimal::add)
            .compareTo(original.getAmount()) == 0, "schedule");
        originalParts.forEach(p -> {
            LoanLedgerInstallment row = byId.get(p.getInstallmentId());
            require(row != null && row.getPrincipalPaid().compareTo(p.getPrincipalAmount()) >= 0
                && row.getInterestPaid().compareTo(p.getInterestAmount()) >= 0 && row.getInterestExcluded().compareTo(p.getInterestExcluded())>=0, "schedule");
            row.setPrincipalPaid(row.getPrincipalPaid().subtract(p.getPrincipalAmount()));
            row.setInterestPaid(row.getInterestPaid().subtract(p.getInterestAmount()));
            row.setInterestExcluded(row.getInterestExcluded().subtract(p.getInterestExcluded()));
        });
        transactions.saveAndFlush(reversal);
        if (recurring) ledgers.reverseMinimumAllocations(id,paymentId);
        allocations.saveAll(originalParts.stream().map(p -> LoanRepaymentAllocation.builder().id(UUID.randomUUID())
            .transactionId(id).installmentId(p.getInstallmentId()).principalAmount(p.getPrincipalAmount()).interestAmount(p.getInterestAmount()).interestExcluded(p.getInterestExcluded()).build()).toList());
        installments.saveAll(rows);
        ledger.setPrincipalPaid(ledger.getPrincipalPaid().subtract(original.getPrincipalAmount()));
        ledger.setInterestPaid(ledger.getInterestPaid().subtract(original.getInterestAmount()));
        ledger.setLastPaymentDate(recurring?reversal.getPaymentDate():transactions.latestUnreversed(loanId, PageRequest.of(0, 1)).stream()
            .map(LoanRepaymentTransaction::getPaymentDate).findFirst().orElse(null));
        ledger.setNextSequence(ledger.getNextSequence() + 1);
        writePaymentJournal(ledger, reversal, true);
        allocations.flush();installments.flush();
        if (loan.getStatus() == LoanStatus.PAID) {
            loan.setStatus(original.getLoanStatusBefore());
            loan.setPaidAt(null);
            loan.setPaidMarkedByManagerId(null);
        }
        updateProjection(ledger, loan, rows);
        audit(reversal);
        return receipt(reversal, ledger.getLoanId(), null);
    }

    @Transactional(readOnly = true)
    public Optional<RiskBalance> riskBalance(UUID loanId, LocalDate today) {
        return ledgers.findById(loanId).map(l -> {
            if(transactions.settledThroughTopUp(loanId))return new RiskBalance(ZERO,ZERO,null);
            if(loans.findById(loanId).map(a->a.getStatus()==LoanStatus.DISBURSEMENT_REVERSED).orElse(false))return new RiskBalance(ZERO,ZERO,null);
            Totals t = ledgerTotals(l,rows(loanId), today);
            return new RiskBalance(l.getMonthlyPrincipalMinimum()!=null?t.remaining():l.getPrincipal().subtract(l.getPrincipalPaid()).add(t.dueInterest()),
                t.remaining(), t.oldestOverdue());
        });
    }

    private Map<UUID, UUID> reversalIds(UUID loanId, List<UUID> ids) {
        if (ids.isEmpty()) return Map.of();
        Map<UUID, UUID> result = new HashMap<>();
        transactions.findByLoanApplicationIdAndReversesTransactionIdIn(loanId, ids)
            .forEach(r -> result.put(r.getReversesTransactionId(), r.getId()));
        return result;
    }

    private LoanLedger readableLedger(UUID id, AppUserPrincipal actor) {
        if (actor == null) throw new AccessDeniedException("Forbidden");
        LoanLedger l = ledgers.findById(id).orElseThrow(() -> new AccessDeniedException("Forbidden"));
        if (!actor.isStaffSession() || !l.getSaccoId().equals(actor.getSaccoId())
            || !l.getStationId().equals(actor.getStationId())) throw new AccessDeniedException("Forbidden");
        if (!access.has(actor, UserClaim.LOAN_REPAYMENTS_VIEW)) {
            boolean recorded = accountingGuard.recordedLoan(id);
            if (!recorded || !access.has(actor, UserClaim.LOAN_RECORDING_VIEW)) {
                var options = recorded ? List.of(UserClaim.LOAN_REPAYMENTS_VIEW, UserClaim.LOAN_RECORDING_VIEW)
                    : List.of(UserClaim.LOAN_REPAYMENTS_VIEW);
                throw new com.sacco.mvp.security.MissingPermissionException(options, true);
            }
        }
        return l;
    }

    private void requireStaff(AppUserPrincipal actor, UserClaim claim) {
        if (actor == null || !actor.isStaffSession()
            || actor.getSaccoId() == null || actor.getSaccoId().isBlank()
            || actor.getStationId() == null || actor.getStationId().isBlank()) throw new AccessDeniedException("Forbidden");
        if (!access.has(actor, claim)) throw new com.sacco.mvp.security.MissingPermissionException(claim);
    }

    private LoanLedger lockedLedger(UUID id, AppUserPrincipal actor) {
        return ledgers.lockScoped(id, actor.getSaccoId(), actor.getStationId())
            .orElseThrow(() -> new AccessDeniedException("Forbidden"));
    }

    private List<LoanLedgerInstallment> rows(UUID id) {
        return installments.findByLoanApplicationIdOrderByInstallmentNumber(id, PageRequest.of(0, MAX_INSTALLMENTS));
    }

    private List<LoanLedgerInstallment> parseSchedule(LoanApplication loan) {
        try {
            Map<String, Object> schedule = mapper.readValue(loan.getRepaymentScheduleJson(), new TypeReference<Map<String, Object>>() {});
            Object raw = schedule.get("schedule");
            require(raw instanceof List<?> && !((List<?>) raw).isEmpty() && ((List<?>) raw).size() <= MAX_INSTALLMENTS, "schedule");
            List<LoanLedgerInstallment> result = new ArrayList<>();
            LocalDate previous = loan.getDisbursementDate();
            for (Object value : (List<?>) raw) {
                require(value instanceof Map<?, ?>, "schedule");
                Map<?, ?> r = (Map<?, ?>) value;
                LocalDate date = LocalDate.parse(String.valueOf(r.get("dueDate")));
                BigDecimal principal = money(new BigDecimal(String.valueOf(r.get("principalComponent"))));
                BigDecimal interest = money(new BigDecimal(String.valueOf(r.get("interestComponent"))));
                BigDecimal amount = money(new BigDecimal(String.valueOf(r.get("amount"))));
                require(date.isAfter(previous) && principal.signum() >= 0 && interest.signum() >= 0
                    && amount.signum() > 0 && amount.compareTo(principal.add(interest)) == 0, "schedule");
                result.add(LoanLedgerInstallment.builder().id(UUID.randomUUID()).loanApplicationId(loan.getId())
                    .installmentNumber(result.size() + 1).dueDate(date).principal(principal).interest(interest)
                    .principalPaid(ZERO).interestPaid(ZERO).build());
                previous = date;
            }
            return result;
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("repayment.error.schedule");
        } catch (Exception ex) {
            throw new IllegalArgumentException("repayment.error.schedule", ex);
        }
    }

    private BigDecimal earnedInterest(LoanLedgerInstallment r,LocalDate date,Map<UUID,BigDecimal> earned){
        return earned.getOrDefault(r.getId(),r.getDueDate().isAfter(date)?ZERO:r.getInterest().subtract(r.getInterestExcluded()).subtract(r.getInterestWaived())).setScale(2,RoundingMode.HALF_UP);
    }
    private List<LoanLedgerRepository.MinimumCycle> minimumCycles(UUID loan, LocalDate date, List<StagedPayment> staged) {
        var input = new ArrayList<Map<String,Object>>();
        for (var payment : staged) {
            require(!payment.date().isAfter(date), "date");
            for (var part : payment.allocations()) input.add(minimumPart(payment.date(), part));
        }
        var result = new ArrayList<LoanLedgerRepository.MinimumCycle>();
        for (int page = 0; ; page++) {
            var rows = ledgers.minimumCycles(loan,date,mapper.writeValueAsString(input), PageRequest.of(page, 256));
            result.addAll(rows);
            if (rows.size()<256) return result;
        }
    }

    private Map<String,Object> minimumPart(LocalDate date, PreviewAllocation part) {
        return Map.of("dt",date.toString(),"cycle_id",part.installmentId(),"principal",part.principal(),
            "interest",part.interest(),"excluded",part.excluded());
    }

    private String minimumParts(LocalDate date,List<PreviewAllocation> parts) {
        return mapper.writeValueAsString(parts.stream().map(p->minimumPart(date,p)).toList());
    }

    private PaymentBalance minimumBalance(List<LoanLedgerRepository.MinimumCycle> cycles, LocalDate date) {
        BigDecimal principal=ZERO, interest=ZERO;
        for(var cycle:cycles) {
            if(!cycle.dueDate().isAfter(date)) principal=principal.add(cycle.principal().subtract(cycle.principalPaid()));
            interest=interest.add(cycle.interest().subtract(cycle.interestPaid()).subtract(cycle.excluded()).max(ZERO));
        }
        return new PaymentBalance(principal,interest,cycles.isEmpty()?ZERO:cycles.getLast().closingBalance());
    }

    private PaymentPreview minimumPayment(LoanLedger ledger, LocalDate date, BigDecimal amount,List<StagedPayment> staged,BigDecimal charges) {
        var cycles=minimumCycles(ledger.getLoanApplicationId(),date,staged);
        var before=minimumBalance(cycles,date);
        require(money(amount).signum()>0,"amount");
        require(amount.compareTo(before.outstandingPrincipal().add(before.dueInterest()).add(charges))<0,"fullPayoff");
        var fee=com.sacco.mvp.accounting.repayment.service.RepaymentAllocationCalculator.chargePortion(
            amount,before.dueInterest(),before.outstandingPrincipal(),charges);
        var interest=amount.min(before.dueInterest());
        var principal=amount.subtract(interest).subtract(fee);
        var left=principal;
        var interestLeft=interest;
        var parts=new ArrayList<PreviewAllocation>();
        for(var cycle:cycles) {
            var p=cycle.dueDate().isAfter(date)?ZERO:left.min(cycle.principal().subtract(cycle.principalPaid()).max(ZERO));
            var i=interestLeft.min(cycle.interest().subtract(cycle.interestPaid()).subtract(cycle.excluded()).max(ZERO));
            if(p.add(i).signum()>0) parts.add(new PreviewAllocation(cycle.id(),p,i,ZERO));
            left=left.subtract(p);
            interestLeft=interestLeft.subtract(i);
        }
        if(left.signum()>0) parts.add(new PreviewAllocation(ledger.getLoanApplicationId(),left,ZERO,ZERO));
        return new PaymentPreview(before,principal,interest,before.outstandingPrincipal().subtract(principal),parts,fee);
    }

    private com.sacco.mvp.accounting.repayment.service.MonthlyInterestCalculator.Payoff minimumPayoff(
            List<LoanLedgerRepository.MinimumCycle> cycles, BigDecimal principal, BigDecimal fees) {
        BigDecimal due=ZERO,returned=ZERO,excluded=ZERO;
        for (var cycle:cycles) {
            var difference=cycle.payoffInterest().subtract(cycle.interestPaid());
            due=due.add(difference.max(ZERO));
            returned=returned.add(difference.negate().max(ZERO));
            excluded=excluded.add(cycle.interest().subtract(cycle.payoffInterest()).subtract(cycle.excluded()).max(ZERO));
        }
        var gross=principal.add(fees).add(due);
        var credit=gross.min(returned);
        return new com.sacco.mvp.accounting.repayment.service.MonthlyInterestCalculator.Payoff(due,excluded,returned,credit,gross.subtract(credit),returned.subtract(credit));
    }

    private List<InstallmentRow> minimumSchedule(UUID loan) {
        return minimumCycles(loan,clock.today(),List.of()).stream().map(c->new InstallmentRow(c.number(),c.dueDate(),
            c.principal(),c.interest(),c.principalPaid(),c.interestPaid(),c.openingBalance(),c.closingBalance(),c.excluded(),ZERO)).toList();
    }

    private Totals ledgerTotals(LoanLedger l,List<LoanLedgerInstallment> rows,LocalDate date) {
        if(l.getMonthlyPrincipalMinimum()==null) return totals(rows,date);
        var cycles=minimumCycles(l.getLoanApplicationId(),date,List.of());
        var balance=minimumBalance(cycles,date);
        var oldest=cycles.stream().filter(c->c.dueDate().isBefore(date) && c.principal().add(c.interest())
            .compareTo(c.principalPaid().add(c.interestPaid()).add(c.excluded()))>0).findFirst();
        return new Totals(balance.duePrincipal(),balance.dueInterest(),ZERO,balance.outstandingPrincipal().add(balance.dueInterest()),
            oldest.map(LoanLedgerRepository.MinimumCycle::dueDate).orElse(null));
    }

    private Totals totals(List<LoanLedgerInstallment> rows, LocalDate asOf) {
        BigDecimal principal = ZERO, interest = ZERO, future = ZERO, remaining = ZERO;
        LocalDate oldest = null;
        var earned=rows.isEmpty() || asOf.equals(LocalDate.MAX)?Map.<UUID,BigDecimal>of():prepayments.collectible(rows.getFirst().getLoanApplicationId(),asOf);
        for (LoanLedgerInstallment r : rows) {
            BigDecimal p = r.getPrincipal().subtract(r.getPrincipalPaid());
            BigDecimal i = r.getInterest().subtract(r.getInterestPaid()).subtract(r.getInterestExcluded()).subtract(r.getInterestWaived());
            remaining = remaining.add(p).add(i);
            BigDecimal due=asOf.equals(LocalDate.MAX)?i:earnedInterest(r,asOf,earned).subtract(r.getInterestPaid()).max(ZERO);
            interest=interest.add(due);future=future.add(i.subtract(due).max(ZERO));
            if (!r.getDueDate().isAfter(asOf)) {
                principal = principal.add(p);
                if (r.getDueDate().isBefore(asOf) && p.add(i).signum() > 0 && (oldest == null || r.getDueDate().isBefore(oldest))) oldest = r.getDueDate();
            }
        }
        return new Totals(principal, interest, future, remaining, oldest);
    }

    private void updateProjection(LoanLedger ledger, LoanApplication loan, List<LoanLedgerInstallment> rows) {
        try {
            Map<String, Object> snapshot = loan.getFinancialSnapshot() == null || loan.getFinancialSnapshot().isBlank()
                ? new LinkedHashMap<>() : new LinkedHashMap<>(mapper.readValue(loan.getFinancialSnapshot(), new TypeReference<Map<String, Object>>() {}));
            Totals due = ledgerTotals(ledger,rows, clock.today());
            boolean cancelled=loan.getStatus()==LoanStatus.DISBURSEMENT_REVERSED;
            if(cancelled || transactions.settledThroughTopUp(loan.getId()))due=new Totals(ZERO,ZERO,ZERO,ZERO,null);
            BigDecimal principal = cancelled?ZERO:ledger.getPrincipal().subtract(ledger.getPrincipalPaid());
            snapshot.put(LoanFinancialSnapshotKeys.PAYMENT_SUMMARY_OUTSTANDING_PRINCIPAL, principal);
            snapshot.put(LoanFinancialSnapshotKeys.PAYMENT_SUMMARY_OUTSTANDING_INTEREST, due.dueInterest());
            snapshot.put(LoanFinancialSnapshotKeys.PAYMENT_SUMMARY_TOTAL_OUTSTANDING, principal.add(due.dueInterest()));
            snapshot.put(LoanFinancialSnapshotKeys.PAYMENT_SUMMARY_TOTAL_PRINCIPAL_PAID, ledger.getPrincipalPaid());
            snapshot.put(LoanFinancialSnapshotKeys.PAYMENT_SUMMARY_TOTAL_INTEREST_PAID, ledger.getInterestPaid());
            snapshot.put(LoanFinancialSnapshotKeys.PAYMENT_SUMMARY_LAST_PAYMENT_DATE, ledger.getLastPaymentDate());
            snapshot.put(LoanFinancialSnapshotKeys.PAYMENT_SUMMARY_FETCHED_AT, clock.now());
            snapshot.put("ledgerFutureScheduledInterest", due.futureInterest());
            snapshot.put("ledgerExcludedFutureInterest",rows.stream().map(LoanLedgerInstallment::getInterestExcluded).reduce(ZERO,BigDecimal::add));
            snapshot.put("ledgerWaivedInterest",rows.stream().map(LoanLedgerInstallment::getInterestWaived).reduce(ZERO,BigDecimal::add));
            snapshot.put("balanceSource", "LOCAL_REPAYMENT_LEDGER");
            loan.setFinancialSnapshot(mapper.writeValueAsString(snapshot));
            loan.setUpdatedAt(clock.now());
            loans.save(loan);
            ledgers.save(ledger);
        } catch (Exception ex) {
            throw new IllegalStateException("Unable to update the repayment balance", ex);
        }
    }

    private void writePaymentJournal(LoanLedger ledger, LoanRepaymentTransaction t, boolean reverse) {
        String receiving = switch (t.getChannel()) {
            case CASH -> "CASH_CLEARING";
            case BANK -> "BANK_CLEARING";
            case MOBILE_MONEY -> "MOBILE_MONEY_CLEARING";
            case CASH_EQUIVALENTS -> "CASH_EQUIVALENTS_CLEARING";
            case INTERNAL -> "TOPUP_CLEARING";
        };
        List<LoanJournalEntry> lines = new ArrayList<>();
        lines.add(entry(ledger, t.getId(), t.getId(), receiving, reverse ? ZERO : t.getAmount(), reverse ? t.getAmount() : ZERO, t.getPaymentDate()));
        if (t.getPrincipalAmount().signum() > 0) lines.add(entry(ledger, t.getId(), t.getId(), "LOAN_PRINCIPAL",
            reverse ? t.getPrincipalAmount() : ZERO, reverse ? ZERO : t.getPrincipalAmount(), t.getPaymentDate()));
        if (t.getInterestAmount().signum() > 0) lines.add(entry(ledger, t.getId(), t.getId(), "INTEREST_COLLECTIONS_CLEARING",
            reverse ? t.getInterestAmount() : ZERO, reverse ? ZERO : t.getInterestAmount(), t.getPaymentDate()));
        journal.saveAll(lines);
    }

    private LoanJournalEntry entry(LoanLedger l, UUID transaction, UUID voucher, String account, BigDecimal debit, BigDecimal credit, LocalDate date) {
        return LoanJournalEntry.builder().id(UUID.randomUUID()).loanApplicationId(l.getLoanApplicationId())
            .transactionId(transaction).voucherId(voucher).accountCode(account).debit(debit).credit(credit)
            .effectiveDate(date).postedAt(clock.now()).build();
    }

    private void audit(LoanRepaymentTransaction t) {
        audit.logEvent("LOAN_REPAYMENT", t.getId(), "LOAN_REPAYMENT_" + t.getKind(), t.getActorMemberId(), AuditEventStatus.SUCCESS,
            "Loan repayment " + t.getKind().name().toLowerCase(Locale.ROOT), "RECEIPT", t.getReceiptReference(), t.getSaccoId(), t.getStationId(),
            Map.of("loanApplicationId", t.getLoanApplicationId(), "amount", t.getAmount(), "paymentDate", t.getPaymentDate(),"futureInterestExcluded",t.getFutureInterestExcluded()));
    }

    @Transactional(propagation=Propagation.MANDATORY)
    public LoanRepaymentTransaction closeMonthlyLoan(UUID id,AppUserPrincipal actor,UUID source,UUID key,LocalDate date,
                                                      long sequence,BigDecimal cash,BigDecimal chargeAmount) {
        requireStaff(actor,UserClaim.LOAN_RECORDING_POST);
        require(accountingGuard.recordedLoan(id),"state");
        var ledger=lockedLedger(id,actor);
        var loan=loans.findById(id).orElseThrow();
        require(Set.of(LoanStatus.DISBURSED,LoanStatus.PAR,LoanStatus.DEFAULTED).contains(loan.getStatus())
            && ledger.getNextSequence()==sequence && !transactions.settledThroughTopUp(id),"conflict");
        requirePayoffDate(ledger,date);
        var schedule=rows(id);
        if(ledger.getMonthlyPrincipalMinimum()!=null) {
            var cycles=minimumCycles(id,date,List.of());
            var principal=ledger.getPrincipal().subtract(ledger.getPrincipalPaid());
            var totals=minimumPayoff(cycles,principal,chargeAmount);
            require(money(cash).compareTo(totals.cashDue())==0,"amount");
            var move=payoffMovement(ledger,loan,actor,source,key,date,principal,totals.interestDue(),totals.interestToReturn(),totals.cancelledInterest(),null,null);
            var parts=new ArrayList<Map<String,Object>>();
            var remaining=principal;
            for(var cycle:cycles) {
                var capital=cycle.dueDate().isAfter(date)?ZERO:cycle.principal().subtract(cycle.principalPaid()).max(ZERO).min(remaining);
                remaining=remaining.subtract(capital);
                var difference=cycle.payoffInterest().subtract(cycle.interestPaid());
                var excluded=cycle.interest().subtract(cycle.payoffInterest()).subtract(cycle.excluded()).max(ZERO);
                if(capital.add(difference.abs()).add(excluded).signum()>0)
                    parts.add(Map.of("cycle_id",cycle.id(),"principal",capital,"interest",difference.max(ZERO),"returned",difference.negate().max(ZERO),"excluded",excluded));
            }
            if(remaining.signum()>0)parts.add(Map.of("cycle_id",id,"principal",remaining,"interest",ZERO,"excluded",ZERO));
            ledgers.recordMinimumAllocations(move.getId(),mapper.writeValueAsString(parts));
            finishPayoff(ledger,loan,schedule,move,List.of(),chargeAmount,cash,totals.refundDue());
            return move;
        }
        var plan=prepayments.monthlyPayoffPlan(ledger,schedule,date,chargeAmount)
            .orElseThrow(() -> new IllegalArgumentException("prepayment.error.state"));
        require(money(cash).compareTo(plan.totals().cashDue())==0,"amount");
        BigDecimal principal=ledger.getPrincipal().subtract(ledger.getPrincipalPaid());
        var move=payoffMovement(ledger,loan,actor,source,key,date,principal,plan.totals().interestDue(),
            plan.totals().interestToReturn(),plan.totals().cancelledInterest(),null,null);
        var parts=new ArrayList<LoanRepaymentAllocation>();
        for (var row:schedule) {
            var part=plan.parts().get(row.getId());
            BigDecimal capital=row.getPrincipal().subtract(row.getPrincipalPaid());
            applyPayoffPart(row,capital,part.due(),part.returned(),part.cancelled());
            if (capital.add(part.due()).add(part.returned()).add(part.cancelled()).signum()>0) {
                parts.add(payoffPart(move.getId(),row.getId(),capital,part.due(),part.returned(),part.cancelled()));
            }
        }
        finishPayoff(ledger,loan,schedule,move,parts,chargeAmount,cash,plan.totals().refundDue());
        return move;
    }

    @Transactional(propagation=Propagation.MANDATORY)
    public LoanRepaymentTransaction undoMonthlyPayoff(UUID id,UUID transaction,AppUserPrincipal actor,UUID source,UUID key,
            LocalDate date,String reason,BigDecimal chargeAmount,BigDecimal cash,BigDecimal refund) {
        requireStaff(actor,UserClaim.LOAN_RECORDING_REVERSE);
        var ledger=lockedLedger(id,actor);
        var original=transactions.findById(transaction).orElseThrow();
        require(original.getLoanApplicationId().equals(id) && original.getKind()==LoanRepaymentTransaction.Kind.PAYOFF
            && original.getSequence()+1==ledger.getNextSequence() && !original.getActorMemberId().equals(actor.getMemberId()),"latest");
        requirePayoffDate(ledger,date);
        var loan=loans.findById(id).orElseThrow();
        require(loan.getStatus()==LoanStatus.PAID,"state");
        var move=payoffMovement(ledger,loan,actor,source,key,date,original.getPrincipalAmount(),original.getInterestAmount(),
            original.getInterestReturned(),original.getFutureInterestExcluded(),original.getId(),reason);
        var schedule=rows(id);
        if(ledger.getMonthlyPrincipalMinimum()!=null)ledgers.reverseMinimumAllocations(move.getId(),transaction);
        var byId=new HashMap<UUID,LoanLedgerInstallment>();
        schedule.forEach(row -> byId.put(row.getId(),row));
        var parts=new ArrayList<LoanRepaymentAllocation>();
        for (var part:allocations.findByTransactionId(transaction,PageRequest.of(0,MAX_INSTALLMENTS))) {
            applyPayoffPart(byId.get(part.getInstallmentId()),part.getPrincipalAmount().negate(),part.getInterestAmount().negate(),
                part.getInterestReturned().negate(),part.getInterestExcluded().negate());
            parts.add(payoffPart(move.getId(),part.getInstallmentId(),part.getPrincipalAmount(),part.getInterestAmount(),
                part.getInterestReturned(),part.getInterestExcluded()));
        }
        loan.setStatus(original.getLoanStatusBefore());
        loan.setPaidAt(null);
        loan.setPaidMarkedByManagerId(null);
        finishPayoff(ledger,loan,schedule,move,parts,chargeAmount,cash,refund);
        return move;
    }

    private void requirePayoffDate(LoanLedger ledger,LocalDate date) {
        require(date!=null && !date.isAfter(clock.today()) && !date.isBefore(ledger.getDisbursementDate())
            && (ledger.getLastPaymentDate()==null || !date.isBefore(ledger.getLastPaymentDate())),"date");
        requireAfterAdjustment(ledger,date);
    }

    private LoanRepaymentTransaction payoffMovement(LoanLedger ledger,LoanApplication loan,AppUserPrincipal actor,UUID source,
            UUID key,LocalDate date,BigDecimal principal,BigDecimal interest,BigDecimal returned,BigDecimal excluded,
            UUID reverses,String reason) {
        UUID id=UUID.randomUUID();
        return transactions.saveAndFlush(LoanRepaymentTransaction.builder().id(id).loanApplicationId(loan.getId())
            .saccoId(ledger.getSaccoId()).stationId(ledger.getStationId()).sequence(ledger.getNextSequence())
            .receiptReference("PF-"+id).channel(LoanRepaymentTransaction.Channel.INTERNAL).channelReference(source.toString())
            .kind(reverses==null?LoanRepaymentTransaction.Kind.PAYOFF:LoanRepaymentTransaction.Kind.PAYOFF_UNDO)
            .requestKey(key).paymentDate(date).amount(principal.add(interest)).principalAmount(principal).interestAmount(interest)
            .interestReturned(returned).futureInterestExcluded(excluded).loanStatusBefore(loan.getStatus())
            .actorMemberId(actor.getMemberId()).reversesTransactionId(reverses).reason(reason).postedAt(clock.now()).build());
    }

    private static void applyPayoffPart(LoanLedgerInstallment row,BigDecimal principal,BigDecimal interest,BigDecimal returned,BigDecimal excluded) {
        row.setPrincipalPaid(row.getPrincipalPaid().add(principal));
        row.setInterestPaid(row.getInterestPaid().add(interest).subtract(returned));
        row.setInterestExcluded(row.getInterestExcluded().add(excluded));
    }

    private static LoanRepaymentAllocation payoffPart(UUID movement,UUID installment,BigDecimal principal,BigDecimal interest,
                                                       BigDecimal returned,BigDecimal excluded) {
        return LoanRepaymentAllocation.builder().id(UUID.randomUUID()).transactionId(movement).installmentId(installment)
            .principalAmount(principal).interestAmount(interest).interestReturned(returned).interestExcluded(excluded).build();
    }

    private void finishPayoff(LoanLedger ledger,LoanApplication loan,List<LoanLedgerInstallment> schedule,
            LoanRepaymentTransaction movement,List<LoanRepaymentAllocation> parts,BigDecimal charges,BigDecimal cash,BigDecimal refund) {
        boolean undo=movement.getKind()==LoanRepaymentTransaction.Kind.PAYOFF_UNDO;
        BigDecimal interest=movement.getInterestAmount().subtract(movement.getInterestReturned());
        allocations.saveAll(parts);
        installments.saveAll(schedule);
        ledger.setPrincipalPaid(ledger.getPrincipalPaid().add(undo?movement.getPrincipalAmount().negate():movement.getPrincipalAmount()));
        ledger.setInterestPaid(ledger.getInterestPaid().add(undo?interest.negate():interest));
        ledger.setNextSequence(ledger.getNextSequence()+1);
        ledger.setLastPaymentDate(movement.getPaymentDate());
        if (!undo) {
            loan.setStatus(LoanStatus.PAID);
            loan.setPaidAt(clock.now());
            loan.setPaidMarkedByManagerId(movement.getActorMemberId());
        }
        var lines=new ArrayList<LoanJournalEntry>();
        payoffLine(lines,ledger,movement,"PAYOFF_CASH_CLEARING",cash,!undo);
        payoffLine(lines,ledger,movement,"INTEREST_COLLECTIONS_CLEARING",movement.getInterestReturned(),!undo);
        payoffLine(lines,ledger,movement,"LOAN_PRINCIPAL",movement.getPrincipalAmount(),undo);
        payoffLine(lines,ledger,movement,"INTEREST_COLLECTIONS_CLEARING",movement.getInterestAmount(),undo);
        payoffLine(lines,ledger,movement,"LOAN_CHARGES_CLEARING",charges,undo);
        payoffLine(lines,ledger,movement,"LOAN_REFUND_PAYABLE",refund,undo);
        journal.saveAll(lines);
        updateProjection(ledger,loan,schedule);
        audit(movement);
    }

    private void payoffLine(List<LoanJournalEntry> lines,LoanLedger ledger,LoanRepaymentTransaction movement,String account,BigDecimal amount,boolean debit) {
        if (amount.signum()>0) lines.add(entry(ledger,movement.getId(),movement.getId(),account,
            debit?amount:ZERO,debit?ZERO:amount,movement.getPaymentDate()));
    }

    private Receipt receipt(LoanRepaymentTransaction t, String loanNumber, UUID reversedBy) {
        return new Receipt(t.getId(), t.getLoanApplicationId(), loanNumber, t.getReceiptReference(), t.getKind().name(), t.getPaymentDate(),
            t.getPostedAt(), t.getAmount(), t.getPrincipalAmount(), t.getInterestAmount(), t.getChannel().name(),
            t.getChannelReference(), t.getReversesTransactionId(), t.getReason(), reversedBy);
    }

    /** Internal refinancing is a distinct append-only movement, never a cash receipt. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void refreshCancelledTopUp(UUID loanId,AppUserPrincipal actor) {
        requireStaff(actor,UserClaim.LOAN_RECORDING_REVERSE);var ledger=lockedLedger(loanId,actor);var loan=loans.findById(loanId).orElseThrow();
        require(loan.getTopUpSourceLoanId()!=null && loan.getStatus()==LoanStatus.DISBURSEMENT_REVERSED && accountingGuard.recordedLoan(loanId),"state");
        updateProjection(ledger,loan,rows(loanId));loans.flush();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public UUID settleRecordedTopUp(UUID source,AppUserPrincipal actor,LocalDate date,UUID key,UUID event,long sequence,BigDecimal principal,BigDecimal interest) {
        requireStaff(actor,UserClaim.DISBURSEMENT_QUEUE_DISBURSE);
        require(accountingGuard.recordedLoan(source),"state");
        LoanLedger ledger=lockedLedger(source,actor);LoanApplication loan=loans.findById(source).orElseThrow();
        var rows=rows(source);var due=totals(rows,date);
        require(loan.getStatus()==LoanStatus.DISBURSED && ledger.getNextSequence()==sequence,"state");
        require(principal.compareTo(ledger.getPrincipal().subtract(ledger.getPrincipalPaid()))==0 && interest.compareTo(due.dueInterest())==0,"amount");
        require(date!=null && !date.isAfter(clock.today()) && !date.isBefore(ledger.getDisbursementDate()) && (ledger.getLastPaymentDate()==null || !date.isBefore(ledger.getLastPaymentDate())),"date");
        requireAfterAdjustment(ledger,date);
        UUID id=UUID.randomUUID();
        var transaction=LoanRepaymentTransaction.builder().id(id).loanApplicationId(source).saccoId(ledger.getSaccoId()).stationId(ledger.getStationId())
            .sequence(sequence).receiptReference("TS-"+id).requestKey(key).kind(LoanRepaymentTransaction.Kind.SETTLEMENT).channel(LoanRepaymentTransaction.Channel.INTERNAL)
            .channelReference(event.toString()).paymentDate(date).amount(principal.add(interest)).principalAmount(principal).interestAmount(interest)
            .actorMemberId(actor.getMemberId()).loanStatusBefore(loan.getStatus()).postedAt(clock.now()).build();
        transactions.saveAndFlush(transaction);
        var parts=new ArrayList<LoanRepaymentAllocation>();
        var earned=prepayments.collectible(source,date);
        for(var row:rows){var p=row.getPrincipal().subtract(row.getPrincipalPaid());var i=earnedInterest(row,date,earned).subtract(row.getInterestPaid()).max(ZERO);
            if(p.add(i).signum()>0)parts.add(LoanRepaymentAllocation.builder().id(UUID.randomUUID()).transactionId(id).installmentId(row.getId()).principalAmount(p).interestAmount(i).build());
            row.setPrincipalPaid(row.getPrincipal());row.setInterestPaid(row.getInterestPaid().add(i));}
        allocations.saveAll(parts);installments.saveAll(rows);ledger.setPrincipalPaid(ledger.getPrincipal());ledger.setInterestPaid(ledger.getInterestPaid().add(interest));
        ledger.setLastPaymentDate(date);ledger.setNextSequence(sequence+1);writePaymentJournal(ledger,transaction,false);
        loan.setStatus(LoanStatus.PAID);loan.setPaidAt(clock.now());loan.setPaidMarkedByManagerId(actor.getMemberId());
        updateProjection(ledger,loan,rows);audit(transaction);return id;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public UUID undoRecordedTopUp(UUID source,UUID originalId,AppUserPrincipal actor,UUID key,UUID event,LocalDate date,String reason) {
        requireStaff(actor,UserClaim.LOAN_RECORDING_REVERSE);LoanLedger ledger=lockedLedger(source,actor);
        var original=transactions.findById(originalId).orElseThrow();
        require(original.getLoanApplicationId().equals(source) && original.getKind()==LoanRepaymentTransaction.Kind.SETTLEMENT
            && !original.getActorMemberId().equals(actor.getMemberId()) && transactions.settledThroughTopUp(source),"state");
        require(!date.isBefore(original.getPaymentDate()) && !date.isAfter(clock.today()),"date");
        var loan=loans.findById(source).orElseThrow();var rows=rows(source);var byId=new HashMap<UUID,LoanLedgerInstallment>();rows.forEach(r->byId.put(r.getId(),r));
        var parts=allocations.findByTransactionId(originalId,PageRequest.of(0,MAX_INSTALLMENTS));UUID id=UUID.randomUUID();
        var reversal=LoanRepaymentTransaction.builder().id(id).loanApplicationId(source).saccoId(ledger.getSaccoId()).stationId(ledger.getStationId())
            .sequence(ledger.getNextSequence()).receiptReference("TU-"+id).requestKey(key).kind(LoanRepaymentTransaction.Kind.SETTLEMENT_UNDO).channel(LoanRepaymentTransaction.Channel.INTERNAL)
            .channelReference(event.toString()).paymentDate(date).amount(original.getAmount()).principalAmount(original.getPrincipalAmount()).interestAmount(original.getInterestAmount())
            .actorMemberId(actor.getMemberId()).loanStatusBefore(loan.getStatus()).postedAt(clock.now()).reversesTransactionId(originalId).reason(reason).build();
        transactions.saveAndFlush(reversal);
        allocations.saveAll(parts.stream().map(p->{var r=byId.get(p.getInstallmentId());r.setPrincipalPaid(r.getPrincipalPaid().subtract(p.getPrincipalAmount()));r.setInterestPaid(r.getInterestPaid().subtract(p.getInterestAmount()));
            return LoanRepaymentAllocation.builder().id(UUID.randomUUID()).transactionId(id).installmentId(r.getId()).principalAmount(p.getPrincipalAmount()).interestAmount(p.getInterestAmount()).build();}).toList());
        installments.saveAll(rows);ledger.setPrincipalPaid(ledger.getPrincipalPaid().subtract(original.getPrincipalAmount()));ledger.setInterestPaid(ledger.getInterestPaid().subtract(original.getInterestAmount()));
        ledger.setNextSequence(ledger.getNextSequence()+1);ledger.setLastPaymentDate(date);writePaymentJournal(ledger,reversal,true);
        loan.setStatus(original.getLoanStatusBefore());loan.setPaidAt(null);loan.setPaidMarkedByManagerId(null);updateProjection(ledger,loan,rows);audit(reversal);return id;
    }

    private static BigDecimal money(BigDecimal value) {
        require(value != null && value.precision() - value.scale() <= 16, "amount");
        try { return value.setScale(2, RoundingMode.UNNECESSARY); }
        catch (ArithmeticException ex) { throw new IllegalArgumentException("repayment.error.amount"); }
    }

    private static String text(String value, int max) {
        require(value != null && !value.isBlank() && value.trim().length() <= max, "reference");
        return value.trim();
    }

    private static void require(boolean condition, String key) {
        if (!condition) throw new IllegalArgumentException("repayment.error." + key);
    }

    private record Totals(BigDecimal duePrincipal, BigDecimal dueInterest, BigDecimal futureInterest, BigDecimal remaining, LocalDate oldestOverdue) {}
    public record PaymentCommand(BigDecimal amount, LocalDate paymentDate, LoanRepaymentTransaction.Channel channel, String reference, UUID requestKey,UUID policyId,boolean principalFirst) {
        public PaymentCommand(BigDecimal amount,LocalDate date,LoanRepaymentTransaction.Channel channel,String reference,UUID key){this(amount,date,channel,reference,key,null,false);}
    }
    private List<InstallmentRow> scheduleRows(List<LoanLedgerInstallment> rows,BigDecimal beginning){
        var result=new ArrayList<InstallmentRow>(rows.size());var balance=beginning;
        for(var row:rows){var ending=balance.subtract(row.getPrincipal()).subtract(row.getInterest());result.add(new InstallmentRow(row.getInstallmentNumber(),row.getDueDate(),row.getPrincipal(),row.getInterest(),row.getPrincipalPaid(),row.getInterestPaid(),balance,ending,row.getInterestExcluded(),row.getInterestWaived()));balance=ending;}
        return result;
    }
    public record InstallmentRow(int number, LocalDate dueDate, BigDecimal principal, BigDecimal interest, BigDecimal principalPaid, BigDecimal interestPaid,BigDecimal beginningBalance,BigDecimal endingBalance,BigDecimal interestExcluded,BigDecimal interestWaived) {
        public BigDecimal scheduledPayment(){return principal.add(interest);}
        public BigDecimal getScheduledPayment(){return scheduledPayment();}
        public BigDecimal remainingPrincipal(){return principal.subtract(principalPaid);}
        public BigDecimal getRemainingPrincipal(){return remainingPrincipal();}
        public BigDecimal remainingInterest(){return interest.subtract(interestPaid).subtract(interestExcluded).subtract(interestWaived);}
        public BigDecimal getRemainingInterest(){return remainingInterest();}
        public BigDecimal remainingPayment(){return remainingPrincipal().add(remainingInterest());}
        public BigDecimal getRemainingPayment(){return remainingPayment();}
        public InstallmentRow(int number,LocalDate date,BigDecimal principal,BigDecimal interest,BigDecimal principalPaid,BigDecimal interestPaid,BigDecimal beginning,BigDecimal ending){this(number,date,principal,interest,principalPaid,interestPaid,beginning,ending,ZERO,ZERO);}

        public InstallmentRow(int number,LocalDate dueDate,BigDecimal principal,BigDecimal interest,BigDecimal principalPaid,BigDecimal interestPaid){this(number,dueDate,principal,interest,principalPaid,interestPaid,null,null);}
    }
    public record JournalRow(UUID voucher, LocalDate date, String account, BigDecimal debit, BigDecimal credit) {}
    public record RiskBalance(BigDecimal currentOutstanding, BigDecimal contractualRemaining, LocalDate oldestOverdue) {}
    public record Receipt(UUID id, UUID loanApplicationId, String loanId, String reference, String kind, LocalDate paymentDate, java.time.OffsetDateTime postedAt,
        BigDecimal amount, BigDecimal principal, BigDecimal interest, String channel, String channelReference, UUID reverses, String reason, UUID reversedBy) {}
    public record LedgerView(UUID id, String loanId, String branch, LocalDate asOf, BigDecimal outstandingPrincipal,
        BigDecimal principalPaid, BigDecimal interestPaid, BigDecimal duePrincipal, BigDecimal dueInterest,
        BigDecimal futureInterest, LocalDate oldestOverdue, Page<InstallmentRow> installments, Page<Receipt> history,
        UUID latestPaymentId, List<JournalRow> journal,String financialState, Receipt latestReceipt) {}
}
