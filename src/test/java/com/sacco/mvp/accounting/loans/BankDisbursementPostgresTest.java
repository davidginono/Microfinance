package com.sacco.mvp.accounting.loans;

import com.sacco.mvp.accounting.bankdisbursement.dto.BankDisbursements.*;
import com.sacco.mvp.accounting.bankdisbursement.repository.BankDisbursementRepository;
import com.sacco.mvp.accounting.bankdisbursement.service.*;
import com.sacco.mvp.service.*;
import java.time.*;
import java.util.*;
import java.math.BigDecimal;
import com.sacco.mvp.domain.Position;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named="MICROFINANCE_RECORDING_TEST_URL",matches="jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/microfinance_recording_test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class BankDisbursementPostgresTest {
    private final LoanRecordingPostgresTest f=new LoanRecordingPostgresTest();
    private BankDisbursementService service;
    private ApplicationClock clock;
    private static final LocalDate DAY=LoanRecordingPostgresTest.TODAY;
    private static final OffsetDateTime START=DAY.atTime(12,0).atOffset(ZoneOffset.ofHours(3));
    @BeforeAll void start(){
        f.start();f.context.registerBean(BankDisbursementRepository.class,()->new BankDisbursementRepository(new NamedParameterJdbcTemplate(f.jdbc)));
        f.context.registerBean(BankDisbursementService.class);service=f.context.getBean(BankDisbursementService.class);
        clock=f.context.getBean(ApplicationClock.class);
    }
    @BeforeEach void fixture(){f.fixture();f.cash=f.account("NMB","ASSET","DEBIT","POSTING","BANK");when(clock.now()).thenReturn(START);}
    @AfterAll void stop(){f.stop();}
    private String pv(UUID loan){return f.jdbc.queryForObject("select number from accounting_system_voucher d join accountant_loan_post p using(journal_id) where p.loan_id=? and p.kind='DISBURSEMENT'",String.class,loan);}
    private String status(UUID loan){return f.jdbc.queryForObject("select status from loan_applications where id=?",String.class,loan);}
    private com.sacco.mvp.accounting.loans.dto.LoanRecordingDtos.RecordForm chargedForm(){
        var form=f.form();
        form.setFirstPaymentDate(null);
        form.setInsurancePremium(new BigDecimal("10.00"));
        form.setInsuranceEvidence("Synthetic insurer "+UUID.randomUUID());
        form.setEvidence("Synthetic signed agreement");
        return form;
    }
    private UUID readyCharged(){
        var loan=f.service.save(f.actor,chargedForm());
        f.approve(loan);
        return loan;
    }
    @Test void queueCreatesOneAccountBatchWithNetVouchersAndRecordedCutoff() throws Exception {
        f.chargePolicy("DEDUCT");
        UUID first=readyCharged(), second=readyCharged(), key=UUID.randomUUID();
        var selected=List.of(first,second);
        var preview=f.service.previewFunding(f.actor,selected,f.cash,"NMB-48");
        assertThat(preview.rows()).allSatisfy(row->assertThat(row.issue()).isNull());
        assertThat(preview.payout()).isEqualByComparingTo("1940");
        assertThat(f.service.confirmFunding(f.actor,key,selected,f.cash,"NMB-48",preview.fingerprint(),Map.of())).isEqualTo(key);
        assertThat(f.service.confirmFunding(f.actor,key,selected,f.cash,"NMB-48",preview.fingerprint(),Map.of())).isEqualTo(key);
        var other=readyCharged();
        var unrelated=f.chargedFunding(other);
        unrelated.setFirstPaymentDate(DAY.plusMonths(1));
        f.service.disburse(f.actor,unrelated);
        var report=service.transfer(f.actor,key,START);
        assertThat(report.reversed()).isFalse();
        assertThat(report.count()).isEqualTo(2);
        assertThat(report.total()).isEqualByComparingTo("1940");
        var numbers=List.of(pv(first),pv(second));
        assertThat(report.batchReference()).isEqualTo("BD-"+Collections.min(numbers).substring(3));
        var vouchers=service.details(f.actor,report,START,0).rows();
        assertThat(vouchers).extracting(Voucher::number).containsExactlyInAnyOrderElementsOf(numbers);
        assertThat(vouchers).extracting(Voucher::recordedLoanId).containsExactlyInAnyOrder(first,second);
        var filter=service.filter(DAY,DAY,"mb-4",clock.now(),0,f.cash);
        var result=service.report(f.actor,filter);
        assertThat(result.rows()).hasSize(1);
        assertThat(result.totals().payout()).isEqualByComparingTo("1940.00");
        assertThat(result.totals().batches()).isOne();
        assertThat(result.totals().vouchers()).isEqualTo(2);
        assertThat(service.report(f.actor,service.filter(DAY,DAY,"BD-"+key,START,1,null)).totals()).isEqualTo(result.totals());
        assertThat(service.report(f.actor,service.filter(DAY,DAY,report.batchReference(),START,0,f.cash)).rows())
            .extracting(Summary::id).containsExactly(key);
        assertThat(service.report(f.actor,service.filter(DAY,DAY,"",START,0,UUID.randomUUID())).totals().batches()).isZero();
        assertThat(service.accounts(f.actor,"nmb",0)).extracting(Account::id).contains(f.cash);
        assertThat(service.accounts(f.operator("B2"),"nmb",0)).isEmpty();
        assertThatThrownBy(()->service.selectedAccount(f.operator("B2"),f.cash)).hasMessage("bankRecon.parameters");
        assertThat(service.report(f.operator("B2"),filter).rows()).isEmpty();
        assertThatThrownBy(()->service.transfer(f.operator("B2"),key,START))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        var adjustment=f.adjustments().request(f.actor,f.adjustment(first,"DISBURSEMENT_REVERSAL"));
        when(clock.now()).thenReturn(START.plusMinutes(3));
        f.adjustments().decide(f.operator("B1"),adjustment,UUID.randomUUID(),true,"Synthetic returned funds");
        assertThat(service.transfer(f.actor,key,clock.now()).reversed()).isTrue();
        assertThat(service.transfer(f.actor,key,START).reversed()).isFalse();
        assertThat(service.details(f.actor,report,clock.now(),0).rows()).filteredOn(Voucher::reversed)
            .extracting(Voucher::number).containsExactly(pv(first));
        var pdf=new BankDisbursementPdf(service,new ReportExportLimiter(1),messages(),f.context.getBean(AuditService.class));
        for(var locale:List.of(Locale.ENGLISH,Locale.forLanguageTag("sw"))){
            try(var document=org.apache.pdfbox.Loader.loadPDF(pdf.build(f.actor,filter,null,locale))){
                assertThat(new org.apache.pdfbox.text.PDFTextStripper().getText(document)).contains("NMB-48","1,940.00",
                    messages().getMessage("bankRecon.reportTotal",null,locale));
            }
            try(var document=org.apache.pdfbox.Loader.loadPDF(pdf.build(f.actor,filter,key,locale))){
                assertThat(new org.apache.pdfbox.text.PDFTextStripper().getText(document))
                    .contains("NMB-48",numbers.get(0),numbers.get(1),"1,940.00",messages().getMessage("bankRecon.batchTotal",null,locale))
                    .doesNotContain(pv(other),messages().getMessage("fs.details",null,locale));
            }
        }
    }
    @Test void historicalRevisionsReportOnlyTheOriginalLinkedPayout() throws Exception {
        f.chargePolicy("DEDUCT");
        var loan=readyCharged();
        var funding=f.chargedFunding(loan);
        funding.setFirstPaymentDate(DAY.plusMonths(1));
        var posting=f.service.disburse(f.actor,funding);
        var id=UUID.randomUUID();var later=START.plusMinutes(2);
        f.jdbc.update("""
            insert into bank_disbursement_transfer(id,revision,sacco_id,station_id,account_id,reference,bank_date,debit,evidence,actor_id,recorded_at,superseded_at)
            values (?,1,?,'B1',?,'Slip-14',?,null,'Statement 14',?,?,?)
            """,id,f.actor.getSaccoId(),f.cash,DAY,f.actor.getMemberId(),START,later);
        f.jdbc.update("""
            insert into bank_disbursement_transfer(id,revision,sacco_id,station_id,account_id,reference,bank_date,debit,evidence,actor_id,recorded_at)
            values (?,2,?,'B1',?,'Slip-14',?,980.00,'Statement 14',?,?)
            """,id,f.actor.getSaccoId(),f.cash,DAY,f.actor.getMemberId(),later);
        for(int revision:List.of(1,2))f.jdbc.update("""
            insert into bank_disbursement_link(transfer_id,revision,sacco_id,station_id,posting_id,superseded_at)
            values(?,?,?,'B1',?,?)
            """,id,revision,f.actor.getSaccoId(),posting.id(),revision==1?later:null);
        when(clock.now()).thenReturn(later);
        var original=service.transfer(f.actor,id,START);
        assertThat(original.revision()).isOne();
        assertThat(original.total()).isEqualByComparingTo("970.00");
        var revised=service.report(f.actor,service.filter(DAY,DAY,"slip-14",later,0,f.cash));
        assertThat(revised.rows()).hasSize(1);
        assertThat(revised.rows().getFirst().revision()).isEqualTo(2);
        var pdf=new BankDisbursementPdf(service,new ReportExportLimiter(1),messages(),f.context.getBean(AuditService.class));
        var filter=service.filter(DAY,DAY,"slip-14",later,0,f.cash);
        try(var document=org.apache.pdfbox.Loader.loadPDF(pdf.build(f.actor,filter,id,Locale.ENGLISH))){
            assertThat(new org.apache.pdfbox.text.PDFTextStripper().getText(document))
                .contains("Slip-14",pv(loan),"970.00","Batch total").doesNotContain("980.00","Statement 14","Bank debit","Difference");
        }
        assertThat(revised.totals().payout()).isEqualByComparingTo("970.00");
    }
    @Test void batchTotalCoversEveryVoucherPage() {
        f.chargePolicy("DEDUCT");
        // A historical transfer can contain more vouchers than a single queue confirmation.
        var key=UUID.randomUUID();
        f.jdbc.update("""
            insert into bank_disbursement_transfer(id,revision,sacco_id,station_id,account_id,reference,bank_date,evidence,actor_id,recorded_at)
            values (?,1,?,'B1',?,'NMB-26',?,'Synthetic transfer',?,?)
            """,key,f.actor.getSaccoId(),f.cash,DAY,f.actor.getMemberId(),START);
        for(int index=0;index<26;index++){
            var funding=f.chargedFunding(readyCharged());
            funding.setFirstPaymentDate(DAY.plusMonths(1));
            var posting=f.service.disburse(f.actor,funding);
            f.jdbc.update("""
                insert into bank_disbursement_link(transfer_id,revision,sacco_id,station_id,posting_id)
                values(?,1,?,'B1',?)
                """,key,f.actor.getSaccoId(),posting.id());
        }
        var batch=service.transfer(f.actor,key,START);
        var first=service.details(f.actor,batch,START,0);
        var last=service.details(f.actor,batch,START,1);
        assertThat(first.hasNext()).isTrue();
        assertThat(first.rows()).hasSize(25);
        assertThat(last.hasNext()).isFalse();
        assertThat(last.rows()).hasSize(1);
        var rows=new ArrayList<>(first.rows());
        rows.addAll(last.rows());
        assertThat(rows).extracting(Voucher::number).doesNotHaveDuplicates();
        assertThat(rows.stream().map(Voucher::amount).reduce(BigDecimal.ZERO,BigDecimal::add))
            .isEqualByComparingTo(batch.total()).isEqualByComparingTo("25220.00");
    }
    static org.springframework.context.MessageSource messages(){
        var m=new org.springframework.context.support.ResourceBundleMessageSource();m.setBasename("messages");m.setDefaultEncoding("UTF-8");return m;
    }
    @Test void stalePreviewCannotFundOtherSelectedLoans() {
        f.chargePolicy("DEDUCT");
        var first=readyCharged();var second=readyCharged();
        var selected=List.of(first,second);
        var preview=f.service.previewFunding(f.actor,selected,f.cash,"NMB-49");
        var single=f.chargedFunding(first);
        single.setFirstPaymentDate(single.getEffectiveDate().plusMonths(1));
        f.service.disburse(f.actor,single);
        assertThatThrownBy(()->f.service.confirmFunding(f.actor,UUID.randomUUID(),selected,f.cash,"NMB-49",
            preview.fingerprint(),Map.of())).hasMessage("recording.error.batchChanged");
        assertThat(f.jdbc.queryForObject("select count(*) from accountant_loan_post where loan_id=? and kind='DISBURSEMENT'",Integer.class,second)).isZero();
    }
    @Test void directApplicationLetsTheMakerPayOutAndCorrectThroughRecordLoan() {
        var workflow=f.context.getBean(com.sacco.mvp.accounting.loans.service.LoanGroupApprovalService.class);
        var rule=new com.sacco.mvp.accounting.loans.dto.LoanRecordingDtos.GroupRuleForm();
        rule.setProductId(f.product);
        rule.setRoute(com.sacco.mvp.accounting.loans.dto.LoanRecordingDtos.WorkflowRoute.DIRECT);
        rule.setSenderGroup(Position.ACCOUNTANT);
        rule.setPayoutGroup(Position.ACCOUNTANT);
        workflow.saveRule(f.actor,rule);
        var revision=workflow.workflow(f.actor,f.product).revision();
        var form=f.form();
        form.setFirstPaymentDate(null);
        form.setWorkflowRevision(revision);
        UUID loan=workflow.recordAndSend(f.actor,form,List.of(),null).id();
        assertThat(status(loan)).isEqualTo("READY_FOR_DISBURSEMENT");
        assertThat(f.jdbc.queryForObject("""
            select count(*) from loan_group_decision d join loan_group_request r on r.id=d.request_id where r.loan_id=?
            """,Integer.class,loan)).isZero();
        var payingStaff=f.operator("B1");
        f.service.returnFunding(payingStaff,loan,"Correct the term");
        var corrected=f.service.fundingReplacement(f.actor,loan);
        corrected.setWorkflowRevision(revision);
        UUID replacement=workflow.recordAndSend(f.actor,corrected,List.of(),null).id();
        var preview=f.service.previewFunding(f.actor,List.of(replacement),f.cash,"NMB-direct");
        assertThat(preview.rows().getFirst().issue()).isNull();
        f.service.confirmFunding(f.actor,UUID.randomUUID(),List.of(replacement),f.cash,"NMB-direct",preview.fingerprint(),Map.of());
        assertThat(status(loan)).isEqualTo("WITHDRAWN");
        assertThat(status(replacement)).isEqualTo("DISBURSED");
    }
    @Test void approvedUpfrontApplicationFeeAndProcessingDeductionAreSeparate() {
        f.chargePolicy("SEPARATE");
        var form=chargedForm();
        form.setChargeMethods(new LinkedHashMap<>(Map.of("APPLICATION","UPFRONT","PROCESSING","DEDUCT")));
        var loan=f.service.save(f.actor,form);
        f.approve(loan);
        var ids=List.of(loan);
        assertThat(f.service.previewFunding(f.actor,ids,f.cash,"NMB-upfront").rows().getFirst().issue()).isEqualTo("recording.error.upfrontFee");
        var receipt=f.service.postUpfrontFee(f.actor,loan,"APPLICATION",UUID.randomUUID(),f.cash,"FEE-1");
        assertThat(receipt.principal()).isZero();
        assertThat(receipt.interest()).isZero();
        assertThat(receipt.charges()).isPositive();
        f.service.reverse(f.operator("B1"),receipt.id(),UUID.randomUUID(),DAY,"Correct the recorded receipt");
        assertThat(f.service.previewFunding(f.actor,ids,f.cash,"NMB-upfront").rows().getFirst().issue()).isEqualTo("recording.error.upfrontFee");
        f.service.postUpfrontFee(f.actor,loan,"APPLICATION",UUID.randomUUID(),f.cash,"FEE-2");
        var preview=f.service.previewFunding(f.actor,ids,f.cash,"NMB-upfront");
        assertThat(preview.rows().getFirst().issue()).isNull();
        assertThat(preview.deductions()).isPositive();
        var key=f.service.confirmFunding(f.actor,UUID.randomUUID(),ids,f.cash,"NMB-upfront",preview.fingerprint(),Map.of());
        assertThat(service.transfer(f.actor,key,START).total()).isEqualByComparingTo(preview.payout());
    }
}
