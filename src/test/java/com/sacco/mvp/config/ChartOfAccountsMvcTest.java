package com.sacco.mvp.config;

import com.sacco.mvp.accounting.controller.ChartOfAccountsPageController;
import com.sacco.mvp.accounting.dto.AccountOnboardingForm;
import com.sacco.mvp.accounting.dto.GeneralLedgerDtos.*;
import com.sacco.mvp.accounting.service.GeneralLedgerService;
import com.sacco.mvp.domain.*;
import com.sacco.mvp.security.AppUserPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import java.util.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringJUnitWebConfig({MvcSecurityTestConfiguration.class,ChartOfAccountsMvcTest.Config.class})
class ChartOfAccountsMvcTest {
    @Autowired WebApplicationContext context;
    @Autowired GeneralLedgerService ledger;
    MockMvc mvc;
    AppUserPrincipal accountant;
    UUID parent=UUID.randomUUID();
    @BeforeEach void setup() {
        reset(ledger);mvc=MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var member=Member.builder().id(UUID.randomUUID()).memberNo("COA-TEST").saccoId("I1").stationId("B1")
            .fullName("Accountant").position(Position.ACCOUNTANT).staffAccessStatus(StaffAccessStatus.ACTIVE).status(MemberStatus.ACTIVE).build();
        accountant=new AppUserPrincipal(member,Set.of(UserClaim.ACCOUNTING_ACCOUNTS_VIEW,UserClaim.ACCOUNTING_ACCOUNTS_CREATE));
        lenient().when(ledger.chartParents(any(),anyBoolean(),anyString(),anyInt())).thenReturn(new Page<>(List.of(),0,false));
        lenient().when(ledger.chartParent(any(),eq(parent),anyBoolean())).thenReturn(new Account(parent,"121000","Equipment","ASSET","DEBIT","HEADING","OTHER",UUID.randomUUID(),true));
    }
    @Test void chartPreservesSearchAndFilters() throws Exception {
        when(ledger.chart(any(),any(),eq(1),eq(30),eq("code"),eq("asc"))).thenReturn(new Page<>(List.of(),1,false));
        mvc.perform(get("/finance/accounts").param("search","Land").param("type","ASSET").param("kind","POSTING").param("state","ACTIVE").param("page","1").with(user(accountant)))
            .andExpect(status().isOk()).andExpect(view().name("accounting/accounts"))
            .andExpect(model().attribute("filter",new AccountFilter("Land","ASSET","POSTING","ACTIVE")));
    }
    @Test void conflictingDefaultCodesShowAnErrorWithoutRedirectingBackToInitialization() throws Exception {
        when(ledger.chartDefaultsMissing(any())).thenThrow(new IllegalArgumentException("accounting.error.mainGroupConflict"));
        mvc.perform(get("/finance/accounts").with(user(accountant)))
            .andExpect(status().isConflict()).andExpect(header().doesNotExist("Location"))
            .andExpect(view().name("accounting/error")).andExpect(model().attribute("accountingError","accounting.error.mainGroupConflict"));
        mvc.perform(get("/finance/accounts/groups/new").with(user(accountant)))
            .andExpect(status().isConflict()).andExpect(header().doesNotExist("Location")).andExpect(view().name("accounting/error"));
    }
    @Test void defaultSetupIsAutomaticButOnlyPostsWithCsrfAndPreservesTheDestination() throws Exception {
        when(ledger.chartDefaultsMissing(accountant)).thenReturn(true);
        mvc.perform(get("/finance/accounts?type=ASSET").with(user(accountant)))
            .andExpect(status().isOk()).andExpect(view().name("accounting/account-defaults"))
            .andExpect(model().attribute("setupReturnTo","/finance/accounts?type=ASSET"));
        verify(ledger,never()).provisionChartDefaults(any());
        var reader=new AppUserPrincipal(Member.builder().id(accountant.getMemberId()).memberNo("READER").saccoId("I1").stationId("B1")
            .position(Position.ACCOUNTANT).staffAccessStatus(StaffAccessStatus.ACTIVE).status(MemberStatus.ACTIVE).build(),Set.of(UserClaim.ACCOUNTING_ACCOUNTS_VIEW));
        mvc.perform(post("/finance/accounts/defaults").with(user(reader)).param("returnTo","/finance/accounts"))
            .andExpect(status().isForbidden());
        mvc.perform(post("/finance/accounts/defaults").with(user(reader)).with(csrf()).param("returnTo","/finance/accounts?type=ASSET"))
            .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/finance/accounts?type=ASSET"));
        verify(ledger).provisionChartDefaults(reader);
        clearInvocations(ledger);
        mvc.perform(post("/finance/accounts/defaults").with(user(reader)).with(csrf()).param("returnTo","https://example.com/finance/accounts"))
            .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/finance/accounts"));
        verifyNoInteractions(ledger);
    }
    @Test void chartPassesRequestedPageSizeWithoutDroppingFilters() throws Exception {
        when(ledger.chart(any(),any(),eq(2),eq(50),eq("code"),eq("asc"))).thenReturn(new Page<>(List.of(),2,false));
        mvc.perform(get("/finance/accounts").param("search","cash").param("state","ACTIVE").param("page","2").param("size","50").with(user(accountant)))
            .andExpect(status().isOk()).andExpect(model().attribute("tablePageSize",50));
        verify(ledger).chart(eq(accountant),eq(new AccountFilter("cash","","","ACTIVE")),eq(2),eq(50),eq("code"),eq("asc"));
    }
    @Test void childFragmentPreservesParentFiltersAndBoundedPageWithoutRenderingTheShell() throws Exception {
        when(ledger.chart(any(),any(),eq(2),eq(25),eq("code"),eq("asc"))).thenReturn(new Page<>(List.of(),2,true));
        mvc.perform(get("/finance/accounts/children").param("parentId",parent.toString()).param("page","2")
                .param("search","Bank").param("state","ACTIVE").header("X-Requested-With","XMLHttpRequest").with(user(accountant)))
            .andExpect(status().isOk()).andExpect(view().name("accounting/account-rows"))
            .andExpect(header().string("X-COA-Children","true")).andExpect(header().string("Cache-Control","no-store"))
            .andExpect(model().attribute("childFragment",true));
        verify(ledger).chart(eq(accountant),eq(new AccountFilter("Bank","","","ACTIVE",parent)),eq(2),eq(25),eq("code"),eq("asc"));
    }
    @Test void childFragmentRejectsForeignParentsAndMissingViewClaimsWithoutPageRedirects() throws Exception {
        when(ledger.chart(any(),any(),anyInt(),eq(25),anyString(),anyString())).thenThrow(new IllegalArgumentException("accounting.error.parent"));
        mvc.perform(get("/finance/accounts/children").param("parentId",parent.toString()).with(user(accountant)))
            .andExpect(status().isBadRequest()).andExpect(header().doesNotExist("Location"));
        clearInvocations(ledger);
        var noView=new AppUserPrincipal(Member.builder().id(UUID.randomUUID()).memberNo("NO-COA-VIEW").saccoId("I1").stationId("B1")
            .position(Position.ACCOUNTANT).staffAccessStatus(StaffAccessStatus.ACTIVE).status(MemberStatus.ACTIVE).build(),Set.of(UserClaim.ACCOUNTANT_QUEUE_VIEW));
        mvc.perform(get("/finance/accounts/children").param("parentId",parent.toString()).with(user(noView)))
            .andExpect(status().isForbidden());
        verifyNoInteractions(ledger);
    }
    @Test void chartAndChildrenPreserveRequestedSort() throws Exception {
        when(ledger.chart(any(),any(),eq(0),eq(30),eq("name"),eq("desc"))).thenReturn(new Page<>(List.of(),0,false));
        mvc.perform(get("/finance/accounts").param("sort","name").param("direction","desc").with(user(accountant)))
            .andExpect(status().isOk()).andExpect(model().attribute("sort","name")).andExpect(model().attribute("direction","desc"));
        mvc.perform(get("/finance/accounts/children").param("parentId",parent.toString()).param("sort","status").param("direction","desc").with(user(accountant))).andExpect(status().isOk());
        verify(ledger).chart(eq(accountant),eq(new AccountFilter("","","","",parent)),eq(0),eq(25),eq("status"),eq("desc"));
    }
    @Test void createsVersionAndIgnoresSubmittedInstitutionClassificationAndActiveState() throws Exception {
        UUID version=UUID.randomUUID();when(ledger.onboardVersion(any(),any(),eq(false),eq(true))).thenReturn(version);
        mvc.perform(post("/finance/accounts/posting").with(user(accountant)).with(csrf()).param("parentId",parent.toString())
            .param("code","411001").param("name","Income tax").param("normalBalance","DEBIT").param("incomeTaxExpense","true").param("saccoId","FOREIGN")
            .param("type","INCOME").param("active","false"))
            .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/finance/accounts/versions/"+version));
        verify(ledger).onboardVersion(eq(accountant),argThat(f->f.getName().equals("Income tax") && f.getParentId().equals(parent) && Boolean.TRUE.equals(f.getIncomeTaxExpense())),eq(false),eq(true));
    }
    @Test void duplicatePreservesValuesAndShowsInlineCodeError() throws Exception {
        when(ledger.onboardVersion(any(),any(),eq(false),eq(true))).thenThrow(new IllegalArgumentException("accounting.error.duplicate"));
        var result=mvc.perform(post("/finance/accounts/posting").with(user(accountant)).with(csrf()).param("parentId",parent.toString())
            .param("code","121001").param("name","Land").param("nameSw","Ardhi"))
            .andExpect(status().isOk()).andExpect(view().name("accounting/account-form"))
            .andExpect(model().attributeHasFieldErrors("accountForm","code")).andReturn();
        assertThat(((AccountOnboardingForm)result.getModelAndView().getModel().get("accountForm")).getNameSw()).isEqualTo("Ardhi");
    }
    @Test void invalidParentBindingDoesNotCallTheMutation() throws Exception {
        mvc.perform(post("/finance/accounts/groups").with(user(accountant)).with(csrf()).param("parentId","invalid").param("name","Assets"))
            .andExpect(status().isOk()).andExpect(model().attributeHasFieldErrors("accountForm","parentId"));
        verify(ledger,never()).onboardVersion(any(),any(),anyBoolean(),anyBoolean());
    }
    @Test void mainGroupSetupIsUnavailableAndSaveRequiresCsrfAndStaffAccess() throws Exception {
        mvc.perform(post("/finance/accounts/initialize").with(user(accountant))).andExpect(status().isForbidden());
        mvc.perform(post("/finance/accounts/posting").with(user(accountant))).andExpect(status().isForbidden());
        mvc.perform(post("/finance/accounts/initialize").with(user(accountant)).with(csrf())).andExpect(status().isNotFound());
        verify(ledger,never()).initializeChart(any());
        var member=Member.builder().id(UUID.randomUUID()).memberNo("CLIENT").saccoId("I1").stationId("B1").fullName("Client").status(MemberStatus.ACTIVE).build();
        var client=com.sacco.mvp.config.MvcSecurityTestConfiguration.formerClient(member,Set.of(UserClaim.ACCOUNTING_ACCOUNTS_VIEW));
        mvc.perform(get("/finance/accounts").with(user(client))).andExpect(status().isForbidden());
    }
    @Test void readOnlyAccountantCannotOpenOrSubmitCreationForms() throws Exception {
        var reader=new AppUserPrincipal(Member.builder().id(UUID.randomUUID()).memberNo("READER").saccoId("I1").stationId("B1")
            .position(Position.ACCOUNTANT).staffAccessStatus(StaffAccessStatus.ACTIVE).status(MemberStatus.ACTIVE).build(),Set.of(UserClaim.ACCOUNTING_ACCOUNTS_VIEW));
        mvc.perform(get("/finance/accounts/groups/new").with(user(reader))).andExpect(status().isForbidden());
        mvc.perform(post("/finance/accounts/groups").with(user(reader)).with(csrf())).andExpect(status().isForbidden());
    }
    @Test void childRegisterRetainsParentSearchAndPageAndAllowsReadOnlyViewing() throws Exception {
        var root=new Account(parent,"100000","Assets","ASSET","DEBIT","HEADING","OTHER",null,true);
        when(ledger.chartPath(any(),eq(parent))).thenReturn(List.of(root));
        when(ledger.chart(any(),any(),eq(1),eq(30),eq("code"),eq("asc"))).thenReturn(new Page<>(List.of(),1,false));
        var reader=new AppUserPrincipal(Member.builder().id(UUID.randomUUID()).memberNo("READER").saccoId("I1").stationId("B1")
            .position(Position.ACCOUNTANT).staffAccessStatus(StaffAccessStatus.ACTIVE).status(MemberStatus.ACTIVE).build(),Set.of(UserClaim.ACCOUNTING_ACCOUNTS_VIEW));
        mvc.perform(get("/finance/accounts").param("parentId",parent.toString()).param("search","assets").param("state","ACTIVE").param("page","1").with(user(reader)))
            .andExpect(status().isOk()).andExpect(view().name("accounting/accounts"))
            .andExpect(model().attribute("selectedGroup",root)).andExpect(model().attribute("groupPath",List.of(root)))
            .andExpect(model().attribute("filter",new AccountFilter("assets","","","ACTIVE",parent)));
        verify(ledger).chart(eq(reader),eq(new AccountFilter("assets","","","ACTIVE",parent)),eq(1),eq(30),eq("code"),eq("asc"));
    }
    @Test void foreignGroupAndInvalidParentCannotLoadChildRows() throws Exception {
        when(ledger.chartPath(any(),eq(parent))).thenThrow(new IllegalArgumentException("accounting.error.parent"));
        mvc.perform(get("/finance/accounts").param("parentId",parent.toString()).with(user(accountant)))
            .andExpect(redirectedUrl("/finance/accounts")).andExpect(flash().attribute("accountingError","accounting.error.parent"));
        verify(ledger,never()).chart(any(),any(),anyInt());
        clearInvocations(ledger);
        mvc.perform(get("/finance/accounts").param("parentId","invalid").with(user(accountant)))
            .andExpect(redirectedUrl("/finance/accounts")).andExpect(flash().attribute("accountingError","accounting.error.validation"));
        verifyNoInteractions(ledger);
    }
    @Configuration @EnableWebMvc
    static class Config {
        @Bean("access") @org.springframework.context.annotation.Primary
        com.sacco.mvp.service.AccessControlService access(){return new com.sacco.mvp.service.AccessControlService();}
        @Bean GeneralLedgerService ledger(){return mock(GeneralLedgerService.class);}
        @Bean ChartOfAccountsPageController chartController(GeneralLedgerService ledger){return new ChartOfAccountsPageController(ledger);}
    }
}
