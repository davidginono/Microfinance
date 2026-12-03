package com.sacco.mvp.accounting.loans;

import com.sacco.mvp.accounting.bankdisbursement.dto.BankDisbursements.*;
import com.sacco.mvp.accounting.bankdisbursement.repository.BankDisbursementRepository;
import com.sacco.mvp.accounting.bankdisbursement.service.*;
import com.sacco.mvp.domain.UserClaim;
import com.sacco.mvp.service.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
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
    private Form transfer(String ref,String numbers){
        var form=service.edit(f.actor,null);form.setAccountId(f.cash);form.setReference(ref);form.setEvidence("Synthetic bank advice 12");
        form.setNumbers(numbers);return form;
    }
    @Test void oneDebitShowsNetFundingOnlyAndKeepsOriginalVoucherEvidence(){
        f.chargePolicy("DEDUCT");var loan=f.chargedLoan();f.service.disburse(f.actor,f.chargedFunding(loan));
        var other=f.chargedLoan();f.service.disburse(f.actor,f.chargedFunding(other));
        var first=pv(loan);var second=pv(other);
        var form=transfer("NMB-48",first+"\n"+second);service.save(f.actor,form);
        var original=service.transfer(f.actor,form.getId(),START);
        assertThat(original.status()).isEqualTo("pending");assertThat(original.difference()).isNull();
        assertThat(original.total()).isEqualByComparingTo("1940");assertThat(original.count()).isEqualTo(2);
        var detail=service.details(f.actor,original,START,0).rows();
        assertThat(detail).extracting(Voucher::number).containsExactlyInAnyOrder(first,second);
        assertThat(detail).allSatisfy(v->assertThat(v.amount()).isEqualByComparingTo("970"));
        when(clock.now()).thenReturn(START.plusMinutes(1));
        var edit=service.edit(f.actor,form.getId());edit.setDebit(new BigDecimal("1941"));service.save(f.actor,edit);
        var mismatch=service.transfer(f.actor,form.getId(),clock.now());assertThat(mismatch.difference()).isEqualByComparingTo("1");
        assertThat(service.transfer(f.actor,form.getId(),START).status()).isEqualTo("pending");
        service.save(f.actor,edit); // Same actor and identical evidence after a lost response.
        edit.setDebit(new BigDecimal("2000"));assertThatThrownBy(()->service.save(f.actor,edit)).hasMessage("bankRecon.stale");
        when(clock.now()).thenReturn(START.plusMinutes(2));var confirm=service.edit(f.actor,form.getId());confirm.setDebit(new BigDecimal("1940"));service.save(f.actor,confirm);
        var filter=service.filter(DAY,DAY,"mb-4",clock.now(),0);
        assertThat(service.report(f.actor,filter).rows()).singleElement().satisfies(t->assertThat(t.status()).isEqualTo("agrees"));
        var foreign=f.operator("B2");assertThat(service.report(foreign,filter).rows()).isEmpty();
        assertThatThrownBy(()->service.transfer(foreign,form.getId(),clock.now())).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThat(service.candidates(foreign,f.cash,form.getId(),first,0)).isEmpty();
        var wrong=transfer("NMB-49",first);assertThatThrownBy(()->service.save(foreign,wrong)).hasMessage("bankRecon.unavailable");
        assertThatThrownBy(()->service.save(f.actor,wrong)).hasMessage("bankRecon.conflict");
        assertThat(service.export(f.actor,service.filter(DAY,DAY,"",clock.now(),0))).hasSize(1);
        var adjustment=f.adjustments().request(f.actor,f.adjustment(loan,"DISBURSEMENT_REVERSAL"));
        when(clock.now()).thenReturn(START.plusMinutes(3));f.adjustments().decide(f.operator("B1"),adjustment,UUID.randomUUID(),true,"Synthetic returned funds");
        assertThat(service.transfer(f.actor,form.getId(),clock.now()).status()).isEqualTo("review");
        assertThat(service.transfer(f.actor,form.getId(),filter.cutoff()).status()).isEqualTo("agrees");
        var pdf=new BankDisbursementPdf(service,new ReportExportLimiter(1),messages(),f.context.getBean(AuditService.class));
        try(var document=org.apache.pdfbox.Loader.loadPDF(pdf.build(f.actor,filter,form.getId(),Locale.ENGLISH))){
            assertThat(new org.apache.pdfbox.text.PDFTextStripper().getText(document)).contains(first,second,"1,940.00").doesNotContain("Details");
        }catch(java.io.IOException ex){throw new java.io.UncheckedIOException(ex);}
    }
    static org.springframework.context.MessageSource messages(){
        var m=new org.springframework.context.support.ResourceBundleMessageSource();m.setBasename("messages");m.setDefaultEncoding("UTF-8");return m;
    }
    @Test void onlyOneConcurrentTransferCanClaimAPaymentAndRejectedEditsRollBack()throws Exception{
        var number=pv(f.disbursed("D-1"));var a=transfer("R-1",number);var b=transfer("R-2",number);var gate=new CyclicBarrier(2);
        try(var pool=Executors.newFixedThreadPool(2)){
            var results=List.of(a,b).stream().map(form->pool.submit(()->{gate.await(10,TimeUnit.SECONDS);try{service.save(f.actor,form);return "saved";}
                catch(IllegalArgumentException error){return error.getMessage();}})).toList();
            assertThat(List.of(results.get(0).get(30,TimeUnit.SECONDS),results.get(1).get(30,TimeUnit.SECONDS))).containsExactlyInAnyOrder("saved","bankRecon.conflict");
        }
        var winner=service.report(f.actor,service.filter(DAY,DAY,"",clock.now(),0)).rows().getFirst();var edit=service.edit(f.actor,winner.id());
        edit.setNumbers("PV-2026-99999999");assertThatThrownBy(()->service.save(f.actor,edit)).hasMessage("bankRecon.unavailable");
        assertThat(service.transfer(f.actor,winner.id(),clock.now()).revision()).isOne();
        var restricted=EnumSet.allOf(UserClaim.class);restricted.remove(UserClaim.BANK_DISBURSEMENT_LINKS_UPDATE);
        when(f.context.getBean(UserClaimService.class).effectiveClaims(eq(f.actor.getMemberId()),anyCollection(),anyBoolean())).thenReturn(restricted);
        assertThatThrownBy(()->service.save(f.actor,edit)).isInstanceOf(AccessDeniedException.class);
        assertThat(service.transfer(f.actor,winner.id(),clock.now()).count()).isOne();
    }
}
