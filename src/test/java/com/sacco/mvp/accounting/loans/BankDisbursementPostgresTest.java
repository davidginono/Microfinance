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
        var report=service.transfer(f.actor,key,START);
        assertThat(report.status()).isEqualTo("posted");
        assertThat(report.count()).isEqualTo(2);
        assertThat(report.total()).isEqualByComparingTo("1940");
        var numbers=List.of(pv(first),pv(second));
        assertThat(service.details(f.actor,report,START,0).rows()).extracting(Voucher::number).containsExactlyInAnyOrderElementsOf(numbers);
        var filter=service.filter(DAY,DAY,"mb-4",clock.now(),0);
        assertThat(service.report(f.actor,filter).rows()).hasSize(1);
        assertThat(service.report(f.operator("B2"),filter).rows()).isEmpty();
        var adjustment=f.adjustments().request(f.actor,f.adjustment(first,"DISBURSEMENT_REVERSAL"));
        when(clock.now()).thenReturn(START.plusMinutes(3));
        f.adjustments().decide(f.operator("B1"),adjustment,UUID.randomUUID(),true,"Synthetic returned funds");
        assertThat(service.transfer(f.actor,key,clock.now()).status()).isEqualTo("review");
        assertThat(service.transfer(f.actor,key,START).status()).isEqualTo("posted");
        var pdf=new BankDisbursementPdf(service,new ReportExportLimiter(1),messages(),f.context.getBean(AuditService.class));
        try(var document=org.apache.pdfbox.Loader.loadPDF(pdf.build(f.actor,filter,key,Locale.ENGLISH))){
            assertThat(new org.apache.pdfbox.text.PDFTextStripper().getText(document)).contains(numbers.get(0),numbers.get(1),"1,940.00");
        }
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
