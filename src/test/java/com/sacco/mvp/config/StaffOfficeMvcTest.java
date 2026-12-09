package com.sacco.mvp.config;

import com.sacco.mvp.accounting.approval.service.VoucherWorkflowService;
import com.sacco.mvp.accounting.loans.service.*;
import com.sacco.mvp.accounting.service.AccountOfficeWorkService;
import com.sacco.mvp.clients.onboarding.service.OnboardingService;
import com.sacco.mvp.domain.*;
import com.sacco.mvp.lending.controls.service.CreditControlService;
import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.service.*;
import com.sacco.mvp.staffoffice.controller.StaffOfficeController;
import com.sacco.mvp.staffoffice.dto.OfficeWork;
import com.sacco.mvp.staffoffice.model.StaffOffice;
import com.sacco.mvp.staffoffice.service.StaffOfficeService;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.*;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import java.util.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringJUnitWebConfig({MvcSecurityTestConfiguration.class,StaffOfficeMvcTest.Config.class})
class StaffOfficeMvcTest {
    @Autowired WebApplicationContext context;
    @Autowired MemberDirectoryService members;
    @Autowired UserClaimService claims;
    @Autowired SaccoRegistryService institutions;
    @Autowired LoanGroupApprovalService reviews;
    @Autowired VoucherWorkflowService vouchers;
    MockMvc mvc;
    @BeforeEach void setup(){reset(members,claims,institutions,reviews,vouchers);mvc=MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();}
    AppUserPrincipal actor(Position role,String branch,UserClaim... permissions) {
        var member=Member.builder().id(UUID.randomUUID()).saccoId("I1").stationId(branch).position(role)
            .status(MemberStatus.ACTIVE).staffAccessStatus(StaffAccessStatus.ACTIVE).staffNo("NEW").build();
        when(members.find(member.getId())).thenReturn(Optional.of(member));
        when(claims.effectiveClaims(member.getId(),member.getActiveStaffRolesResolved(),false)).thenReturn(Set.of(permissions));
        when(institutions.findActiveSacco("I1")).thenReturn(Optional.of(RegisteredSacco.builder().saccoId("I1").active(true).build()));
        when(institutions.findStation("I1","B1")).thenReturn(Optional.of(SaccoStation.builder().stationId("B1").active(true).accessStatus(SaccoAccessStatus.ACTIVE).build()));
        return new AppUserPrincipal(member,Set.of(permissions));
    }
    @Test void oldVoucherQueueUrlsUseTheLoanQueueAndNeverLoadVouchers()throws Exception {
        var voucherOnly=actor(Position.LOAN_OFFICER,"B1",UserClaim.VOUCHER_WORKSPACE_VIEW,UserClaim.ACCOUNTING_JOURNALS_VIEW);
        String url="/staff/offices/loan-officer/queue";
        mvc.perform(get(url).with(user(voucherOnly)).param("source","voucher-reviews").header("X-Workspace-Request","1"))
            .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("MISSING_PERMISSION"))
            .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsStringIgnoringCase("Loan recording")));
        verifyNoInteractions(reviews,vouchers);

        var reviewer=actor(Position.LOAN_OFFICER,"B1",UserClaim.VOUCHER_WORKSPACE_VIEW,UserClaim.ACCOUNTING_JOURNALS_VIEW,
            UserClaim.LOAN_RECORDING_VIEW,UserClaim.LOAN_RECORDING_APPROVE);
        when(reviews.officeReviews(any(),eq(Position.LOAN_OFFICER),eq("LN-1"),eq("oldest"),eq(0),eq(OfficeWork.ReviewFilter.EMPTY)))
            .thenReturn(new OfficeWork.Page(List.of(new OfficeWork.Task("LN-1","Borrower","office.readyReview",null,"/finance/loan-records/1")),0,false));
        var result=mvc.perform(get(url).with(user(reviewer)).param("source","voucher-reviews").param("search","LN-1").param("sort","oldest"))
            .andExpect(status().isOk()).andReturn();
        var queue=(StaffOfficeService.View)result.getModelAndView().getModel().get("officeView");
        assertThat(queue.work().rows()).extracting(OfficeWork.Task::number).containsExactly("LN-1");
        verifyNoInteractions(vouchers);
    }
    @Test void assignedOfficesKeepQueuesAndRetireReportCatalogues()throws Exception {
        for(var office:StaffOffice.values()) {
            var staff=actor(office.getGroup(),"B1",UserClaim.LOAN_RECORDING_VIEW,UserClaim.LOAN_RECORDING_APPROVE);
            when(reviews.officeReviews(any(), eq(office.getGroup()), anyString(), anyString(), anyInt(), any()))
                .thenReturn(OfficeWork.Page.empty(0));
            mvc.perform(get(office.getBase()+"/queue").with(user(staff)).param("stationId","FOREIGN").param("saccoId","FOREIGN"))
                .andExpect(status().isOk()).andExpect(view().name("staff/office"))
                .andExpect(header().string("Cache-Control","no-store"));
            mvc.perform(get(office.getBase()+"/reports").with(user(staff))).andExpect(status().isNotFound());
        }
    }
    @Test void officeUrlsDenyPlatformRetiredUnassignedAndUnscopedSessions()throws Exception {
        var current=actor(Position.CUSTOMER_CARE,"B1");
        mvc.perform(get("/staff/offices/ict-manager/queue").with(user(current))).andExpect(status().isForbidden());
        mvc.perform(get("/staff/offices/customer-care/dashboard").with(user(actor(Position.ADMIN,"B1")))).andExpect(status().isForbidden());
        mvc.perform(get("/staff/offices/customer-care/dashboard").with(user(actor(Position.CUSTOMER_CARE,null)))).andExpect(status().isForbidden());
        var retired=MvcSecurityTestConfiguration.formerClient(Member.builder().id(UUID.randomUUID()).build(),Set.of());
        mvc.perform(get("/staff/offices/customer-care/dashboard").with(user(retired))).andExpect(status().isForbidden());
        mvc.perform(post("/staff/offices/customer-care/queue").with(user(current))).andExpect(status().isForbidden());
        mvc.perform(get("/staff/offices/customer-care/queue").with(user(current)).param("page","-1")).andExpect(status().isBadRequest());
        mvc.perform(get("/staff/offices/customer-care/queue").with(user(current)).param("search","x".repeat(101))).andExpect(status().isBadRequest());
    }
    @Test void oldAssignedDashboardsRedirectWithoutRenderingOrQueryingWork()throws Exception {
        for(var office:StaffOffice.values())
            mvc.perform(get(office.getBase()+"/dashboard").with(user(actor(office.getGroup(),"B1"))))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/staff/dashboard"));
    }
    @Test void queueCommandsRequireTheAssignedOfficeLiveClaimsAndCsrf()throws Exception {
        var reviewer=actor(Position.LOAN_OFFICER,"B1",UserClaim.LOAN_RECORDING_VIEW,UserClaim.LOAN_RECORDING_APPROVE);
        var loan=UUID.randomUUID();
        String path="/staff/offices/loan-officer/queue/"+loan;
        mvc.perform(post(path+"/decide").with(user(reviewer))).andExpect(status().isForbidden());
        mvc.perform(get("/staff/offices/chief-accountant/queue/"+loan+"/preview").with(user(reviewer))).andExpect(status().isForbidden());
        var member=members.find(reviewer.getMemberId()).orElseThrow();
        when(claims.effectiveClaims(member.getId(),member.getActiveStaffRolesResolved(),false)).thenReturn(Set.of(UserClaim.LOAN_RECORDING_VIEW));
        mvc.perform(get(path+"/preview").with(user(reviewer))).andExpect(status().isForbidden());
        mvc.perform(post(path+"/decide").with(user(reviewer)).with(csrf())
            .param("request",UUID.randomUUID().toString()).param("step","0").param("key",UUID.randomUUID().toString())
            .param("decision","APPROVE").param("reason","Checked")).andExpect(status().isForbidden());
        verifyNoInteractions(reviews);
    }
    @Configuration @EnableWebMvc @Import({StaffOfficeService.class,StaffOfficeController.class}) static class Config {
        @Bean("access") @Primary AccessControlService access(){return new AccessControlService();}
        @Bean SaccoRegistryService institutions(){return mock(SaccoRegistryService.class);}
        @Bean LoanGroupApprovalService reviews(){return mock(LoanGroupApprovalService.class);}
        @Bean LoanRecordingService loans(){return mock(LoanRecordingService.class);}
        @Bean VoucherWorkflowService vouchers(){return mock(VoucherWorkflowService.class);}
        @Bean AccountOfficeWorkService accounts(){return mock(AccountOfficeWorkService.class);}
        @Bean OnboardingService clients(){return mock(OnboardingService.class);}
        @Bean CreditControlService credit(){return mock(CreditControlService.class);}
        @Bean AdminOfficeWorkService administration(){return mock(AdminOfficeWorkService.class);}
        @Bean AdminService admin(){return mock(AdminService.class);}
    }
}
