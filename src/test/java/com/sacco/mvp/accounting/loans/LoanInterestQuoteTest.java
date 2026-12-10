package com.sacco.mvp.accounting.loans;

import com.sacco.mvp.accounting.loans.dto.LoanRecordingDtos.RecordForm;
import com.sacco.mvp.accounting.loans.service.LoanRecordingService;
import com.sacco.mvp.accounting.service.GeneralLedgerService;
import com.sacco.mvp.domain.*;
import com.sacco.mvp.repository.LoanProductSettingRepository;
import com.sacco.mvp.security.AppUserPrincipal;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.util.*;
import static org.mockito.Mockito.*;
import static org.assertj.core.api.Assertions.*;

class LoanInterestQuoteTest {
    private final GeneralLedgerService guard=mock(GeneralLedgerService.class);
    private final LoanProductSettingRepository products=mock(LoanProductSettingRepository.class);
    private final AppUserPrincipal actor=mock(AppUserPrincipal.class);
    private final LoanRecordingService service=new LoanRecordingService(null,null,products,null,null,null,guard,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null);
    @org.junit.jupiter.api.BeforeEach void configuredCustomWorkflow(){when(products.findBySaccoIdAndCustomRecordingConfigurationTrue(any())).thenReturn(Optional.of(LoanProductSetting.builder().id(UUID.randomUUID()).saccoId("I1").productName("Customised loan").customRecordingConfiguration(true).active(true).productStatus(LoanProductStatus.ACTIVE).build()));}
    private RecordForm custom(){var f=new RecordForm();f.setLoanMode("CUSTOM");f.setPrincipal(new BigDecimal("1000.00"));f.setInterestPercent(new BigDecimal("12"));f.setTenureValue(6);return f;}
    @Test void customTermsIgnoreStoredProductPricingAndLimits(){
        var reference=LoanProductSetting.builder().id(UUID.randomUUID()).customRecordingConfiguration(true).active(true).productStatus(LoanProductStatus.ACTIVE)
            .interestRate(new BigDecimal("0.99")).minimumAmount(new BigDecimal("50000")).maximumAmount(new BigDecimal("60000"))
            .minRepaymentMonths(12).maxRepaymentMonths(24).build();
        when(products.findBySaccoIdAndCustomRecordingConfigurationTrue(any())).thenReturn(Optional.of(reference));
        var f=custom();f.setInterestPercent(new BigDecimal("17.125"));
        assertThat(service.interestQuote(actor,f).interest()).isEqualByComparingTo("171.25");
        f.setInterestEntry("AMOUNT");f.setInterestAmount(new BigDecimal("8.19"));
        assertThat(service.interestQuote(actor,f).interest()).isEqualByComparingTo("8.19");
    }
    @Test void recorderCanChooseWholeLoanAnnualOrAmountInterest(){
        var f=custom();assertThat(service.interestQuote(actor,f).interest()).isEqualByComparingTo("120.00");
        f.setInterestBasis("ANNUAL");assertThat(service.interestQuote(actor,f).interest()).isEqualByComparingTo("60.00");
        f.setInterestEntry("AMOUNT");f.setInterestAmount(new BigDecimal("17.03"));assertThat(service.interestQuote(actor,f).interest()).isEqualByComparingTo("17.03");
        f.setInterestAmount(new BigDecimal("-1"));assertThatThrownBy(()->service.interestQuote(actor,f)).hasMessage("recording.error.amount");
        verify(guard,times(4)).requireActor(actor,"LOAN_RECORDING_CREATE");
    }
    @Test void previewScheduleReconcilesForDaysMonthsAndYearsWithoutInventingDueDates(){
        for(var unit:List.of("DAYS","MONTHS","YEARS")){
            var f=custom();f.setTenureUnit(unit);f.setTenureValue(unit.equals("DAYS")?14:unit.equals("MONTHS")?6:1);
            var quote=service.interestQuote(actor,f);
            assertThat(quote.schedule()).isNotEmpty().allSatisfy(row->assertThat(row.date()).isNull());
            assertThat(quote.schedule().stream().map(row->row.principal()).reduce(BigDecimal.ZERO,BigDecimal::add)).isEqualByComparingTo(f.getPrincipal());
            assertThat(quote.schedule().stream().map(row->row.interest()).reduce(BigDecimal.ZERO,BigDecimal::add)).isEqualByComparingTo(quote.interest());
            assertThat(quote.schedule()).allSatisfy(row->assertThat(row.amount()).isEqualByComparingTo(row.principal().add(row.interest())));
            assertThat(quote.schedule().getFirst().beginningBalance()).isEqualByComparingTo(f.getPrincipal().add(quote.interest()));
            assertThat(quote.schedule()).allSatisfy(row->assertThat(row.endingBalance()).isEqualByComparingTo(row.beginningBalance().subtract(row.principal()).subtract(row.interest())));
            assertThat(quote.schedule().getLast().endingBalance()).isZero();
        }
    }
    @Test void reducingBalanceUsesAnnualOrWholeLoanRatesAndRejectsAmountEntry(){
        var f=custom();f.setCustomMethod(InterestMethod.REDUCING_BALANCE);f.setInterestBasis("ANNUAL");
        var quote=service.interestQuote(actor,f);
        assertThat(quote.method()).isEqualTo("REDUCING_BALANCE");
        assertThat(quote.schedule().getFirst().beginningBalance()).isEqualByComparingTo(f.getPrincipal().add(quote.interest()));
        assertThat(quote.schedule()).allSatisfy(row->assertThat(row.beginningBalance().subtract(row.principal()).subtract(row.interest())).isEqualByComparingTo(row.endingBalance()));
        assertThat(quote.interest()).isLessThan(new BigDecimal("60.00"));
        assertThat(quote.schedule().getFirst().interest()).isEqualByComparingTo("10.00");
        assertThat(quote.schedule().getLast().interest()).isLessThan(quote.schedule().getFirst().interest());
        assertThat(quote.schedule().stream().map(row->row.principal()).reduce(BigDecimal.ZERO,BigDecimal::add)).isEqualByComparingTo("1000.00");
        f.setInterestBasis("WHOLE_LOAN");var whole=service.interestQuote(actor,f);
        assertThat(whole.rate()).isEqualByComparingTo("0.12");
        assertThat(whole.schedule().getFirst().interest()).isEqualByComparingTo("20.00");
        assertThat(whole.interest()).isBetween(quote.interest(),new BigDecimal("120.00"));
        assertThat(whole.schedule().getLast().interest()).isLessThan(whole.schedule().getFirst().interest());
        assertThat(whole.schedule().stream().map(row->row.principal()).reduce(BigDecimal.ZERO,BigDecimal::add)).isEqualByComparingTo("1000.00");
        f.setInterestBasis("ANNUAL");f.setInterestEntry("AMOUNT");f.setInterestAmount(new BigDecimal("17.03"));assertThatThrownBy(()->service.interestQuote(actor,f)).hasMessage("recording.error.terms");
    }
    @Test void wholeLoanReducingRateRequiresExplicitTenureAndValidPercentage(){
        var f=custom();f.setCustomMethod(InterestMethod.REDUCING_BALANCE);f.setTenureValue(null);
        assertThatThrownBy(()->service.interestQuote(actor,f)).hasMessage("recording.error.terms");
        f.setTenureValue(6);f.setInterestPercent(new BigDecimal("-1"));
        assertThatThrownBy(()->service.interestQuote(actor,f)).hasMessage("recording.error.terms");
        f.setInterestPercent(new BigDecimal("10001"));
        assertThatThrownBy(()->service.interestQuote(actor,f)).hasMessage("recording.error.terms");
        f.setInterestPercent(BigDecimal.ZERO);assertThat(service.interestQuote(actor,f).interest()).isEqualByComparingTo("0.00");
    }
    @Test void customPricingRequiresInstitutionWorkflowAndCannotMasqueradeAsConfiguredProduct(){
        when(actor.getSaccoId()).thenReturn("I1");
        when(products.findBySaccoIdAndCustomRecordingConfigurationTrue("I1")).thenReturn(Optional.empty());
        assertThatThrownBy(()->service.interestQuote(actor,custom())).hasMessage("recording.error.customConfiguration");
        var configuration=LoanProductSetting.builder().id(UUID.randomUUID()).customRecordingConfiguration(true).active(true).productStatus(LoanProductStatus.ACTIVE).build();
        when(products.findByIdAndSaccoId(configuration.getId(),"I1")).thenReturn(Optional.of(configuration));
        var f=custom();f.setLoanMode("CONFIGURED");f.setProductId(configuration.getId());
        assertThatThrownBy(()->service.interestQuote(actor,f)).hasMessage("recording.error.product");
    }
    @Test void missingTenureIsAValidationErrorBeforeAnyRecordIsWritten(){
        var f=custom();f.setClientId(UUID.randomUUID());f.setTenureValue(null);f.setMonths(null);
        assertThatThrownBy(()->service.preview(actor,f)).hasMessage("recording.error.terms");
        verifyNoInteractions(products);
    }
    @Test void configuredProductUsesItsOwnRateAndRejectsInactiveOrOutOfScopeProducts(){
        when(actor.getSaccoId()).thenReturn("I1");var id=UUID.randomUUID();var p=LoanProductSetting.builder().id(id).productName("Business loan").interestRate(new BigDecimal("0.24")).interestMethod(InterestMethod.REDUCING_BALANCE).active(true).minRepaymentMonths(1).maxRepaymentMonths(12).build();when(products.findByIdAndSaccoId(id,"I1")).thenReturn(Optional.of(p));
        var f=custom();f.setLoanMode("CONFIGURED");f.setProductId(id);f.setInterestAmount(new BigDecimal("9000"));assertThat(service.interestQuote(actor,f).interest()).isLessThan(new BigDecimal("120.00"));
        p.setActive(false);assertThatThrownBy(()->service.interestQuote(actor,f)).hasMessage("recording.error.product");
        f.setProductId(UUID.randomUUID());assertThatThrownBy(()->service.interestQuote(actor,f)).hasMessage("recording.error.product");
    }
}
