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
    private RecordForm configured(){
        var form=new RecordForm();
        form.setProductId(UUID.randomUUID());
        form.setPrincipal(new BigDecimal("1000.00"));
        form.setTenureValue(6);
        return form;
    }
    @Test void retiredModeAndInternalProductCannotBeQuoted(){
        when(actor.getSaccoId()).thenReturn("I1");
        var form=configured();
        form.setLoanMode("CUSTOM");
        assertThatThrownBy(()->service.interestQuote(actor,form)).hasMessage("recording.error.product");
        verifyNoInteractions(products);
        form.setLoanMode("CONFIGURED");
        var reference=LoanProductSetting.builder().id(form.getProductId()).customRecordingConfiguration(true)
            .interestRate(BigDecimal.ZERO).interestMethod(InterestMethod.FLAT_RATE).active(true).build();
        when(products.findByIdAndSaccoId(form.getProductId(),"I1")).thenReturn(Optional.of(reference));
        assertThatThrownBy(()->service.interestQuote(actor,form)).hasMessage("recording.error.product");
    }
    @Test void everyRecordingStepRejectsRetiredTerms(){
        var form=configured();
        form.setLoanMode("CUSTOM");
        for (String step : List.of("loan","guarantors","collateral","attachments")) {
            assertThatThrownBy(()->service.validateStep(actor,form,step,List.of(),null))
                .as(step).hasMessage("recording.error.product");
        }
        verifyNoInteractions(products);
    }
    @Test void missingTenureIsAValidationErrorBeforeAnyRecordIsWritten(){
        var f=configured();f.setClientId(UUID.randomUUID());f.setTenureValue(null);f.setMonths(null);
        assertThatThrownBy(()->service.preview(actor,f)).hasMessage("recording.error.terms");
        verifyNoInteractions(products);
    }
    @Test void configuredProductUsesItsOwnRateAndRejectsInactiveOrOutOfScopeProducts(){
        when(actor.getSaccoId()).thenReturn("I1");var id=UUID.randomUUID();var p=LoanProductSetting.builder().id(id).loanType(LoanType.CUSTOMIZED_LOAN).productName("Business loan").interestRate(new BigDecimal("0.24")).interestMethod(InterestMethod.REDUCING_BALANCE).active(true).minRepaymentMonths(1).maxRepaymentMonths(12).build();when(products.findByIdAndSaccoId(id,"I1")).thenReturn(Optional.of(p));
        var f=configured();f.setLoanMode("CONFIGURED");f.setProductId(id);f.setInterestAmount(new BigDecimal("9000"));assertThat(service.interestQuote(actor,f).interest()).isLessThan(new BigDecimal("120.00"));
        p.setActive(false);assertThatThrownBy(()->service.interestQuote(actor,f)).hasMessage("recording.error.product");
        f.setProductId(UUID.randomUUID());assertThatThrownBy(()->service.interestQuote(actor,f)).hasMessage("recording.error.product");
    }
}
