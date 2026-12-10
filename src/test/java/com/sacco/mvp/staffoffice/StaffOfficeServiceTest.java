package com.sacco.mvp.staffoffice;

import com.sacco.mvp.accounting.approval.service.VoucherWorkflowService;
import com.sacco.mvp.accounting.loans.service.*;
import com.sacco.mvp.accounting.service.AccountOfficeWorkService;
import com.sacco.mvp.clients.onboarding.service.OnboardingService;
import com.sacco.mvp.domain.*;
import com.sacco.mvp.lending.controls.service.CreditControlService;
import com.sacco.mvp.security.*;
import com.sacco.mvp.service.*;
import com.sacco.mvp.staffoffice.dto.OfficeWork;
import com.sacco.mvp.staffoffice.model.StaffOffice;
import com.sacco.mvp.staffoffice.service.StaffOfficeService;
import org.junit.jupiter.api.*;
import org.springframework.security.access.AccessDeniedException;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class StaffOfficeServiceTest {
    MemberDirectoryService members=mock(MemberDirectoryService.class);
    UserClaimService claims=mock(UserClaimService.class);
    SaccoRegistryService institutions=mock(SaccoRegistryService.class);
    LoanGroupApprovalService reviews=mock(LoanGroupApprovalService.class);
    LoanRecordingService loans=mock(LoanRecordingService.class);
    VoucherWorkflowService vouchers=mock(VoucherWorkflowService.class);
    AccountOfficeWorkService accounts=mock(AccountOfficeWorkService.class);
    OnboardingService clients=mock(OnboardingService.class);
    CreditControlService credit=mock(CreditControlService.class);
    AdminOfficeWorkService administration=mock(AdminOfficeWorkService.class);
    AdminService admin=mock(AdminService.class);
    StaffOfficeService service=new StaffOfficeService(members,claims,institutions,new AccessControlService(),reviews,loans,vouchers,accounts,clients,credit,administration,admin);
    Member member;
    AppUserPrincipal actor(StaffOffice office,UserClaim... permissions) {
        member=Member.builder().id(UUID.randomUUID()).saccoId("I1").stationId("B1").position(office.getGroup())
            .staffRoles(Set.of(office.getGroup())).status(MemberStatus.ACTIVE).staffAccessStatus(StaffAccessStatus.ACTIVE)
            .fullName("New staff").staffNo("STAFF-1").build();
        when(members.find(member.getId())).thenReturn(Optional.of(member));
        when(claims.effectiveClaims(member.getId(),member.getActiveStaffRolesResolved(),false)).thenReturn(Set.of(permissions));
        when(institutions.findActiveSacco("I1")).thenReturn(Optional.of(RegisteredSacco.builder().saccoId("I1").active(true).build()));
        when(institutions.findStation("I1","B1")).thenReturn(Optional.of(SaccoStation.builder().saccoId("I1").stationId("B1").active(true).accessStatus(SaccoAccessStatus.ACTIVE).build()));
        return new AppUserPrincipal(member,Set.of(permissions));
    }
    @Test void staffWithoutClaimsCanReachTheDashboardAndGetPermissionFeedbackForEveryOfficeQueue() {
        for(var office:StaffOffice.values()) {
            var a=actor(office);
            assertThatThrownBy(() -> service.queue(a,office.getSlug(),"","",0))
                .isInstanceOf(com.sacco.mvp.security.MissingPermissionException.class);
            assertThat(WorkspaceLanding.staffDashboard(a)).isEqualTo("/staff/dashboard");
        }
        verifyNoInteractions(reviews,loans,vouchers,accounts,clients,credit,administration,admin);
    }
    @Test void assignmentsAreOrderedAndHistoricalAliasesHaveOneOffice() {
        assertThat(StaffOffice.assigned(Set.of(Position.CHAIRPERSON,Position.FINANCE_MANAGER,Position.MINOR_ADMIN,Position.ICT_MANAGER,Position.LOAN_OFFICER)))
            .containsExactly(StaffOffice.LOAN_OFFICER,StaffOffice.FINANCE_MANAGER,StaffOffice.ICT_MANAGER);
        assertThat(StaffOffice.assigned(Set.of(Position.ADMIN,Position.ACCOUNTANT))).isEmpty();
        assertThat(StaffOffice.assigned(Set.of(Position.BOARD,Position.CREDIT_COMMITTEE,Position.DISBURSEMENT_OFFICER)))
            .containsExactly(StaffOffice.CREDIT_OFFICER,StaffOffice.ACCOUNTS_CLERK);
    }
    @Test void savedRequestsStayLocalAndRetiredOrUnassignedWorkspacesUseTheNewLanding() {
        var a=actor(StaffOffice.CUSTOMER_CARE);
        assertThat(WorkspaceLanding.afterLogin(a,"/manager/loan-applications")).isEqualTo("/staff/dashboard");
        assertThat(WorkspaceLanding.afterLogin(a,"/staff/offices/chief-accountant/queue")).isEqualTo("/staff/dashboard");
        assertThat(WorkspaceLanding.afterLogin(a,"http://localhost:8080/profile?tab=contact")).isEqualTo("/profile?tab=contact");
        assertThat(WorkspaceLanding.afterLogin(a,"//outside.invalid/path")).isEqualTo("/staff/dashboard");
        assertThat(WorkspaceLanding.afterLogin(a,"/%2Foutside.invalid/path")).isEqualTo("/staff/dashboard");
    }
    @Test void officeAndBranchChangesFailClosed() {
        var a=actor(StaffOffice.CUSTOMER_CARE);
        assertThatThrownBy(()->service.queue(a,"ict-manager","","",0)).isInstanceOf(AccessDeniedException.class);
        member.setStationId("B2");
        assertThatThrownBy(()->service.dashboard(a)).isInstanceOf(AccessDeniedException.class);
        member.setStationId("B1");member.setStaffRoles(Set.of(Position.CREDIT_OFFICER));member.setPosition(Position.CREDIT_OFFICER);
        assertThatThrownBy(()->service.dashboard(a)).isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(reviews,loans,vouchers,accounts,clients,credit,administration,admin);
    }
    @Test void suspendedStaffAndPlatformIdentitiesCannotEnterAnOffice() {
        var a=actor(StaffOffice.ICT_MANAGER);member.setStaffAccessStatus(StaffAccessStatus.NONE);
        assertThatThrownBy(()->service.dashboard(a)).isInstanceOf(AccessDeniedException.class);
        member.setStaffAccessStatus(StaffAccessStatus.ACTIVE);member.setStaffRoles(Set.of(Position.ADMIN));member.setPosition(Position.ADMIN);
        var platform=new AppUserPrincipal(member,Set.of());
        assertThat(WorkspaceLanding.staffDashboard(platform)).isEqualTo("/admin/dashboard");
        assertThatThrownBy(()->service.dashboard(platform)).isInstanceOf(AccessDeniedException.class);
    }
    @Test void revokedClaimsCannotLeaveReportsOrQueueSourcesVisible() {
        var a=actor(StaffOffice.CHIEF_ACCOUNTANT,UserClaim.FINANCIAL_REPORTS_VIEW,UserClaim.LOAN_REPORTS_VIEW,UserClaim.CLIENT_ONBOARDING_VIEW);
        when(claims.effectiveClaims(member.getId(),member.getActiveStaffRolesResolved(),false)).thenReturn(Set.of());
        var view=service.dashboard(a);
        assertThat(view.activities()).isEmpty();assertThat(view.administration()).isNull();
        verifyNoInteractions(reviews,loans,vouchers,accounts,clients,credit,administration,admin);
    }
    @Test void reviewQueuesDelegateOnceWithTheActorAndSelectedOffice() {
        var a=actor(StaffOffice.CREDIT_OFFICER,UserClaim.LOAN_RECORDING_VIEW,UserClaim.LOAN_RECORDING_REJECT);
        when(reviews.officeReviews(any(),eq(Position.CREDIT_OFFICER),eq("LN-2"),eq("oldest"),eq(2)))
            .thenReturn(OfficeWork.Page.empty(2));
        var view=service.queue(a,"credit-officer","LN-2","oldest",2);
        assertThat(view.work().page()).isEqualTo(2);
        verify(reviews).officeReviews(argThat(p->p.getMemberId().equals(a.getMemberId())&&p.getSaccoId().equals("I1")&&p.getStationId().equals("B1")),eq(Position.CREDIT_OFFICER),eq("LN-2"),eq("oldest"),eq(2));
        verifyNoInteractions(loans,vouchers,accounts,clients,credit,administration,admin);
    }
    @Test void oversizedFiltersNeverReachBusinessServices() {
        var a=actor(StaffOffice.CUSTOMER_CARE);
        assertThatThrownBy(()->service.queue(a,"customer-care","x".repeat(101),"",0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->service.queue(a,"customer-care","","",10001)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(reviews,loans,vouchers,accounts,clients,credit,administration,admin);
    }
    @Test void personalDashboardDeduplicatesSharedWorkAndRetainsEveryReviewGroup() {
        actor(StaffOffice.LOAN_OFFICER,UserClaim.LOAN_RECORDING_VIEW,UserClaim.LOAN_RECORDING_APPROVE,UserClaim.ACCOUNTING_ACCOUNTS_VIEW);
        member.setStaffRoles(Set.of(Position.LOAN_OFFICER,Position.ACCOUNTANT));
        when(claims.effectiveClaims(member.getId(),member.getActiveStaffRolesResolved(),false))
            .thenReturn(Set.of(UserClaim.LOAN_RECORDING_VIEW,UserClaim.LOAN_RECORDING_APPROVE,UserClaim.ACCOUNTING_ACCOUNTS_VIEW));
        var a=new AppUserPrincipal(member,Set.of(UserClaim.LOAN_RECORDING_VIEW,UserClaim.LOAN_RECORDING_APPROVE,UserClaim.ACCOUNTING_ACCOUNTS_VIEW));
        var dashboard=service.dashboard(a);
        assertThat(dashboard.activities().stream().map(s->s.key())).containsExactly("loan-reviews","accounts");
        assertThat(dashboard.activities().getFirst().destinations()).extracting(d->d.office()).containsExactly("loan-officer","chief-accountant");
        assertThat(dashboard.activities().getLast().destinations()).hasSize(1);
        verifyNoInteractions(reviews,loans,accounts,admin);
        when(reviews.officeReviews(any(),any(),eq(""),eq("number"),eq(0))).thenReturn(OfficeWork.Page.empty(0));
        assertThat(service.activity(a,"loan-reviews").entries()).hasSize(2);
        verify(reviews).officeReviews(any(),eq(Position.LOAN_OFFICER),eq(""),eq("number"),eq(0));
        verify(reviews).officeReviews(any(),eq(Position.ACCOUNTANT),eq(""),eq("number"),eq(0));
        when(accounts.read(any(),eq(false),eq(""),eq("number"),eq(0))).thenReturn(OfficeWork.Page.empty(0));
        service.activity(a,"accounts");verify(accounts,times(1)).read(any(),eq(false),eq(""),eq("number"),eq(0));
    }
    @Test void addingARoleKeepsPersonalScopeButStaleSessionsFailClosed() {
        var original=actor(StaffOffice.CUSTOMER_CARE);
        var scope=service.dashboard(original).layoutScope();
        member.setStaffRoles(Set.of(Position.CUSTOMER_CARE,Position.CREDIT_OFFICER));
        assertThatThrownBy(()->service.dashboard(original)).isInstanceOf(AccessDeniedException.class);
        var refreshed=new AppUserPrincipal(member,Set.of());
        when(claims.effectiveClaims(member.getId(),member.getActiveStaffRolesResolved(),false)).thenReturn(Set.of());
        assertThat(service.dashboard(refreshed).layoutScope()).isEqualTo(scope);
        assertThat(service.dashboard(refreshed).activities()).isEmpty();
    }
    @Test void administrationRequiresLiveClaimAndUsesOnlyAssignedScope() {
        var a=actor(StaffOffice.ICT_MANAGER,UserClaim.ADMIN_DASHBOARD_VIEW);
        service.dashboard(a);verify(admin).dashboard("I1","B1",a.getMemberId());
        when(claims.effectiveClaims(member.getId(),member.getActiveStaffRolesResolved(),false)).thenReturn(Set.of());
        service.dashboard(a);verifyNoMoreInteractions(admin);
        assertThatThrownBy(()->service.activity(a,"support"))
            .isInstanceOfSatisfying(com.sacco.mvp.security.MissingPermissionException.class, denied ->
                assertThat(denied.options()).containsExactly(List.of(UserClaim.SUPPORT_VIEW)));
        assertThatThrownBy(()->service.activity(a,"unknown")).isExactlyInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(administration);
    }
    @Test void loanViewWithoutDecisionClaimsDoesNotOpenAReviewQueue() {
        var a=actor(StaffOffice.LOAN_OFFICER,UserClaim.LOAN_RECORDING_VIEW);
        assertThat(service.dashboard(a).activities()).extracting(s->s.key()).doesNotContain("loan-reviews","loans");
        assertThatThrownBy(()->service.activity(a,"loan-reviews"))
            .isInstanceOfSatisfying(com.sacco.mvp.security.MissingPermissionException.class, denied ->
                assertThat(denied.options()).containsExactly(List.of(UserClaim.LOAN_RECORDING_APPROVE),
                    List.of(UserClaim.LOAN_RECORDING_REJECT), List.of(UserClaim.LOAN_RECORDING_VERIFY)));
        assertThatThrownBy(() -> service.queue(a,"loan-officer","","",0))
            .isInstanceOfSatisfying(com.sacco.mvp.security.MissingPermissionException.class, denied ->
                assertThat(denied.options()).containsExactly(List.of(UserClaim.LOAN_RECORDING_APPROVE),
                    List.of(UserClaim.LOAN_RECORDING_REJECT), List.of(UserClaim.LOAN_RECORDING_VERIFY)));
        verifyNoInteractions(reviews);
    }
    @Test void loanReviewCardIsIncludedBeforeOtherFinanceWorkAndOpensTheReviewerQueue() {
        var a=actor(StaffOffice.FINANCE_MANAGER,UserClaim.LOAN_RECORDING_VIEW,UserClaim.LOAN_RECORDING_APPROVE,
            UserClaim.VOUCHER_WORKSPACE_VIEW,UserClaim.ACCOUNTING_BUSINESS_VIEW,UserClaim.ACCOUNTING_ACCOUNTS_VIEW,
            UserClaim.ACCOUNTING_ACCOUNT_APPROVAL_VIEW,UserClaim.ACCOUNTING_ACCOUNT_APPROVAL_APPROVE);
        var pending=new OfficeWork.Page(List.of(new OfficeWork.Task("LN-1","Borrower","office.readyReview",null,"/finance/loan-records/1")),0,false);
        when(reviews.officeReviews(any(),eq(Position.FINANCE_MANAGER),anyString(),anyString(),anyInt())).thenReturn(pending);
        when(vouchers.officeWork(any(),any(),anyBoolean(),anyString(),anyString(),anyInt())).thenReturn(OfficeWork.Page.empty(0));
        when(accounts.read(any(),anyBoolean(),anyString(),anyString(),anyInt())).thenReturn(OfficeWork.Page.empty(0));
        var dashboard=service.dashboard(a);
        assertThat(dashboard.activities().getFirst().key()).isEqualTo("loan-reviews");
        assertThat(dashboard.activities()).hasSize(5);
        var summary=service.activity(a,"loan-reviews");
        assertThat(summary.entries().getFirst().shown()).isEqualTo(1);
        assertThat(dashboard.activities().stream().filter(activity->activity.key().equals("voucher-reviews"))
            .findFirst().orElseThrow().destinations().getFirst().href()).isEqualTo("/finance/approval?category=INITIATED");
        assertThat(dashboard.activities().getFirst().destinations().getFirst().href()).isEqualTo("/staff/offices/finance-manager/queue");
        var queue=service.queue(a,"finance-manager","","",0);
        assertThat(queue.work().rows().getFirst().href()).contains("office=finance-manager","officeSource=loan-reviews");
        verifyNoInteractions(vouchers,accounts);
    }
}
