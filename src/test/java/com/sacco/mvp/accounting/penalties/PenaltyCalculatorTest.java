package com.sacco.mvp.accounting.penalties;

import com.sacco.mvp.accounting.penalties.dto.Penalties.*;
import com.sacco.mvp.accounting.penalties.service.PenaltyCalculator;
import com.sacco.mvp.domain.RepaymentFrequency;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class PenaltyCalculatorTest {
    private final LocalDate due=LocalDate.of(2026,1,30);
    private final BigDecimal zero=new BigDecimal("0.00");
    private final List<Instalment> schedule=List.of(new Instalment(1,due,new BigDecimal("100.50"),new BigDecimal("10.00")),
        new Instalment(2,due.plusMonths(1),new BigDecimal("100.50"),new BigDecimal("10.00")));
    private Loan loan(Scope scope,boolean repeat,RepaymentFrequency frequency,int grace,BigDecimal cap,LocalDate resumed) {
        var terms=new Terms(scope,Method.PERCENT,new BigDecimal("1.0000"),Basis.PRINCIPAL_INTEREST,grace,repeat,cap,null,null);
        return new Loan(null,"","",null,"DISBURSED",new Agreement(1,terms,frequency,true,"",""),1,1,1,null,resumed,null,new BigDecimal("1.00"),zero);
    }
    @Test void monthlyDatesUseOriginalAnchorAndHistoricPartialPaymentsWithoutCompounding() {
        var l=loan(Scope.LOAN,true,RepaymentFrequency.MONTHLY,0,null,null);
        var proposal=PenaltyCalculator.calculate(l,schedule,List.of(
            new Change(1,due.plusDays(2),new BigDecimal("50.00"),new BigDecimal("10.00"))),Set.of(),LocalDate.of(2026,3,31));
        assertThat(proposal.lines()).extracting(Line::date).containsExactly(due.plusDays(1),due.plusMonths(1),LocalDate.of(2026,3,31));
        assertThat(proposal.lines()).extracting(Line::amount).containsExactly(new BigDecimal("1.11"),new BigDecimal("0.51"),new BigDecimal("1.61"));
    }
    @Test void weeklyResumeSkipsStoppedDatesAndPostedDatesThenUsesRemainingCap() {
        var start=due.plusDays(4);
        var l=loan(Scope.INSTALMENT,true,RepaymentFrequency.WEEKLY,3,new BigDecimal("2.20"),start.plusDays(9));
        var result=PenaltyCalculator.calculate(l,schedule,List.of(),Set.of(new Period(1,start.plusWeeks(2))),start.plusWeeks(4));
        assertThat(result.lines()).extracting(Line::date).containsExactly(start.plusWeeks(3),start.plusWeeks(4));
        assertThat(result.total()).isEqualByComparingTo("1.20");
    }
    @Test void cureDropsUnpostedDatesAndReversalStartsNewSpell() {
        var l=loan(Scope.LOAN,false,RepaymentFrequency.MONTHLY,2,null,null);
        var paid=new Change(1,due.plusDays(5),new BigDecimal("100.50"),new BigDecimal("10.00"));
        assertThat(PenaltyCalculator.calculate(l,schedule,List.of(),Set.of(),due.plusDays(2)).lines()).isEmpty();
        assertThat(PenaltyCalculator.calculate(l,schedule,List.of(paid),Set.of(),due.plusDays(8)).lines()).isEmpty();
        var undo=new Change(1,due.plusDays(10),paid.principal().negate(),paid.interest().negate());
        assertThat(PenaltyCalculator.calculate(l,schedule,List.of(paid,undo),Set.of(),due.plusMonths(2)).lines())
            .extracting(Line::date).containsExactly(undo.date());
    }
    @Test void singleAssessmentIsPerInstalmentOrContinuousLoanArrears() {
        for(Scope scope:Scope.values()) {
            var l=loan(scope,false,RepaymentFrequency.MONTHLY,0,null,null);
            assertThat(PenaltyCalculator.calculate(l,schedule,List.of(),Set.of(),due.plusMonths(3)).lines())
                .hasSize(scope==Scope.LOAN?1:2);
        }
    }
}
