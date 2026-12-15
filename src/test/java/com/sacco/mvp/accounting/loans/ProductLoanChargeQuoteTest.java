package com.sacco.mvp.accounting.loans;

import com.sacco.mvp.accounting.charges.dto.LoanChargeDtos.*;
import com.sacco.mvp.accounting.charges.repository.LoanChargeRepository;
import com.sacco.mvp.accounting.charges.service.LoanChargeService;
import com.sacco.mvp.accounting.loans.dto.LoanRecordingDtos.RecordForm;
import com.sacco.mvp.accounting.service.GeneralLedgerService;
import com.sacco.mvp.domain.LoanProductSetting;
import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.service.ApplicationClock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class ProductLoanChargeQuoteTest {
    private final LoanChargeRepository repository=mock(LoanChargeRepository.class);
    private final GeneralLedgerService accounting=mock(GeneralLedgerService.class);
    private final ApplicationClock clock=mock(ApplicationClock.class);
    private final AppUserPrincipal actor=mock(AppUserPrincipal.class);
    private final LoanChargeService service=new LoanChargeService(repository,accounting,null,clock,null,null);
    private final UUID productId=UUID.randomUUID();
    private final LoanProductSetting product=LoanProductSetting.builder().id(productId).applicationFee(money("10"))
        .processingFeeRate(money("0.02")).insuranceRate(money("0.01")).build();
    @BeforeEach void policy(){
        var date=LocalDate.of(2026,9,1);
        when(actor.getSaccoId()).thenReturn("I1");when(clock.today()).thenReturn(date);
        when(repository.policy("I1",productId,date)).thenReturn(Optional.of(new Policy(UUID.randomUUID(),productId,
            date,true,Timing.DEDUCT,Timing.DEDUCT,UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),
            "Approved fee policy","Signed agreement","Licensed insurer","Verified licence",false,null)));
    }
    private RecordForm form(){
        var form=new RecordForm();
        form.setPrincipal(money("1000"));
        return form;
    }
    @Test void configuredProductsRetainTheirCalculatedFees(){
        var f=form();
        assertThat(service.quote(actor,f,product,true).terms()).extracting(Term::amount).containsExactly(money("10.00"),money("20.00"),money("10.00"));
    }
    @Test void topUpChargesAreOffByDefaultAndCanSelectAnIndividualFee(){
        var f=form();f.setTopUpSourceLoanId(UUID.randomUUID());
        assertThat(service.quote(actor,f,product,true).terms()).isEmpty();
        assertThat(service.quoteView(actor,f,product).fields()).isEmpty();
        product.setTopUpFeesEnabled(true);
        product.setTopUpInsuranceFee(true);
        product.setTopUpPercentageBasis(LoanProductSetting.TopUpPercentageBasis.COMBINED_NEW_PRINCIPAL);
        assertThat(service.quote(actor,f,product,true).terms()).extracting(Term::kind).containsExactly("INSURANCE");
        assertThat(service.quoteView(actor,f,product).fields()).extracting(field->field.code()).containsExactly("INSURANCE");
    }
    @Test void configuredPercentagesRemainVisibleWhenTheRoundedAmountIsZero(){
        var f=form();f.setPrincipal(money("0.01"));
        var quote=service.quoteView(actor,f,product);
        assertThat(quote.fields().get(1).percentage()).isEqualTo("2");assertThat(quote.fields().get(1).amount()).isEqualTo("0.00");
        assertThat(quote.fields().get(2).percentage()).isEqualTo("1");assertThat(quote.fields().get(2).amount()).isEqualTo("0.00");
    }
    private static BigDecimal money(String value){return new BigDecimal(value);}
}
