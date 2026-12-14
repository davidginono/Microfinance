package com.sacco.mvp.accounting.reports;

import com.sacco.mvp.accounting.management.dto.ManagementReports.*;
import com.sacco.mvp.accounting.management.service.ManagementReportService;
import com.sacco.mvp.accounting.service.GeneralLedgerService;
import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.domain.UserClaim;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class ReportProductChoicesTest {
    final ManagementReportRepository repository=mock(ManagementReportRepository.class);
    final GeneralLedgerService guard=mock(GeneralLedgerService.class);
    final AppUserPrincipal actor=mock(AppUserPrincipal.class);
    final ManagementReportService service=new ManagementReportService(repository,guard,null,null,messages());
    final Set<UserClaim> reportGrants=EnumSet.of(UserClaim.FINANCIAL_REPORTS_VIEW,UserClaim.LOAN_REPORTS_VIEW,
        UserClaim.DAILY_COLLECTIONS_VIEW,UserClaim.CASH_BOOK_VIEW);
    @org.junit.jupiter.api.BeforeEach void grants(){
        when(guard.actorClaims(actor)).thenReturn(reportGrants);
    }
    static org.springframework.context.MessageSource messages(){var messages=new org.springframework.context.support.ResourceBundleMessageSource();messages.setBasename("messages");messages.setDefaultEncoding("UTF-8");return messages;}
    @Test void reportReadersUseTheScopedPagedProductLookup(){
        var choice=new Choice(UUID.randomUUID(),"","Education Loan");
        when(repository.products(actor,"Education",2,null,"Customised loans")).thenReturn(List.of(choice));
        assertThat(service.choices(actor,Kind.DISBURSED_LOANS_AUDIT,"products","Education",2)).containsExactly(choice);
        verify(guard).actorClaims(actor);
        verifyNoMoreInteractions(guard);
    }
    @Test void invalidSearchAndNonLoanReportsCannotUseProductChoices(){
        assertThatThrownBy(()->service.choices(actor,Kind.CASHBOOK,"products","",0)).hasMessage("management.error.parameters");
        assertThatThrownBy(()->service.choices(actor,Kind.DISBURSED_LOANS_AUDIT,"products","",-1)).hasMessage("management.error.parameters");
        assertThatThrownBy(()->service.choices(actor,Kind.DISBURSED_LOANS_AUDIT,"products","x".repeat(101),0)).hasMessage("management.error.parameters");
        verifyNoInteractions(repository);
    }
    @Test void unknownOrOtherInstitutionSelectedProductIsRejected(){
        UUID id=UUID.randomUUID();when(repository.products(actor,"",0,id,"Customised loans")).thenReturn(List.of());
        assertThatThrownBy(()->service.selectedProduct(actor,Kind.EXPECTED_REPAYMENTS,id)).hasMessage("management.error.product");
    }
    @Test void customisedChoiceAndRestoredSelectionUseTheCurrentLanguage(){
        UUID id=UUID.randomUUID();
        var previous=org.springframework.context.i18n.LocaleContextHolder.getLocaleContext();
        try {
            for(var language:List.of(Locale.ENGLISH,Locale.forLanguageTag("sw"))){
                org.springframework.context.i18n.LocaleContextHolder.setLocale(language);
                String label=language.getLanguage().equals("sw")?"Mikopo maalumu":"Customised loans";
                var choice=new Choice(id,"",label);
                when(repository.products(actor,"",0,null,label)).thenReturn(List.of(choice));
                when(repository.products(actor,"",0,id,label)).thenReturn(List.of(choice));
                assertThat(service.choices(actor,Kind.LOAN_PORTFOLIO,"products","",0)).containsExactly(choice);
                assertThat(service.selectedProduct(actor,Kind.LOAN_PORTFOLIO,id)).isEqualTo(choice);
            }
        } finally {org.springframework.context.i18n.LocaleContextHolder.setLocaleContext(previous);}
    }

    @Test void portfolioStaffLookupReturnsOnlyTheCurrentOfficerWithoutBranchWideAccess(){
        var id=UUID.randomUUID();
        when(actor.getMemberId()).thenReturn(id);
        when(actor.getFullName()).thenReturn("Example officer");
        when(actor.getStaffNo()).thenReturn("10031");
        assertThat(service.choices(actor,Kind.LOAN_PORTFOLIO,"staff","10031",0)).extracting(Choice::id).containsExactly(id);
        assertThat(service.choices(actor,Kind.LOAN_PORTFOLIO,"staff","10031",1)).isEmpty();
        verifyNoInteractions(repository);
    }

    @Test void staffLookupUsesReportClaimsAndRejectsUnsupportedReportsOrUnknownStaff(){
        reportGrants.add(UserClaim.OTHER_OFFICER_PORTFOLIOS_VIEW);
        var choice=new Choice(UUID.randomUUID(),"10031","Synthetic officer");
        when(repository.staff(actor,"10031",1,null)).thenReturn(List.of(choice));
        assertThat(service.choices(actor,Kind.LOAN_PORTFOLIO,"staff","10031",1)).containsExactly(choice);
        verify(guard).actorClaims(actor);

        assertThatThrownBy(()->service.choices(actor,Kind.DAILY_COLLECTIONS,"staff","",0)).hasMessage("management.error.staff");
        assertThatThrownBy(()->service.choices(actor,Kind.CASHBOOK,"staff","",0)).hasMessage("management.error.staff");
        assertThatThrownBy(()->service.selectedStaff(actor,Kind.EXPECTED_REPAYMENTS,UUID.randomUUID())).hasMessage("management.error.staff");
        verify(repository,never()).staff(actor,"",0,null);
    }
}
