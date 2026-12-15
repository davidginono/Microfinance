package com.sacco.mvp.service;

import tools.jackson.databind.ObjectMapper;
import com.sacco.mvp.domain.AdminIncident;
import com.sacco.mvp.domain.ApprovalWorkflowStage;
import com.sacco.mvp.domain.GroupLoanModel;
import com.sacco.mvp.domain.IncidentSeverity;
import com.sacco.mvp.domain.IncidentStatus;
import com.sacco.mvp.domain.Member;
import com.sacco.mvp.domain.MemberStatus;
import com.sacco.mvp.domain.Notification;
import com.sacco.mvp.domain.InterestAccrualMode;
import com.sacco.mvp.domain.InterestMethod;
import com.sacco.mvp.domain.RepaymentFrequency;
import com.sacco.mvp.domain.LoanProductSetting;
import com.sacco.mvp.domain.LoanProductStatus;
import com.sacco.mvp.domain.LoanType;
import com.sacco.mvp.domain.MemberAccessClaim;
import com.sacco.mvp.domain.Position;
import com.sacco.mvp.domain.RegisteredSacco;
import com.sacco.mvp.domain.SaccoSettings;
import com.sacco.mvp.domain.SaccoStation;
import com.sacco.mvp.domain.SaccoStationPolicy;
import com.sacco.mvp.domain.SmsUnitStatus;
import com.sacco.mvp.domain.StaffAccessStatus;
import com.sacco.mvp.domain.StationSmsAccount;
import com.sacco.mvp.domain.UserClaim;
import com.sacco.mvp.domain.UserSettings;
import com.sacco.mvp.repository.AdminIncidentRepository;
import com.sacco.mvp.repository.AuditLogRepository;
import com.sacco.mvp.repository.GuarantorRequestRepository;
import com.sacco.mvp.repository.LoanApplicationRepository;
import com.sacco.mvp.repository.LoanProductBoardReviewerRepository;
import com.sacco.mvp.repository.LoanProductSettingRepository;
import com.sacco.mvp.repository.ManagerReviewRepository;
import com.sacco.mvp.repository.MemberAccessClaimRepository;
import com.sacco.mvp.repository.MemberRepository;
import com.sacco.mvp.repository.NotificationRepository;
import com.sacco.mvp.repository.OutboxEventRepository;
import com.sacco.mvp.repository.RegisteredSaccoRepository;
import com.sacco.mvp.repository.SaccoSettingsRepository;
import com.sacco.mvp.repository.SaccoStationPolicyRepository;
import com.sacco.mvp.repository.SaccoStationRepository;
import com.sacco.mvp.repository.StationSmsAccountRepository;
import com.sacco.mvp.repository.UserSettingsRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.data.domain.PageImpl;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.OffsetDateTime;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AdminServiceTest {
    @Test
    void savingBranchQualificationRulesPreservesTheModelWhenItIsOmitted() {
        var admin = UUID.randomUUID();
        var policy = SaccoStationPolicy.builder().id(UUID.randomUUID()).saccoId("SACCO-01").stationId("ST-1").build();
        when(saccoStationPolicyRepository.findBySaccoIdAndStationId("SACCO-01", "ST-1")).thenReturn(Optional.of(policy));

        adminService.updateStationQualificationPolicies("SACCO-01", "ST-1", admin, 1, true, null, null, 30, GroupLoanModel.SHARED);
        assertThat(policy.getGroupLoanModel()).isEqualTo(GroupLoanModel.SHARED);

        adminService.updateStationQualificationPolicies("SACCO-01", "ST-1", admin, 0, true, null, null, 30, null);
        assertThat(policy.getGroupLoanModel()).isEqualTo(GroupLoanModel.SHARED);
        assertThat(policy.getApplicantMaxDefaultedLoans()).isZero();
    }
    private final com.sacco.mvp.accounting.loans.service.LoanGroupApprovalService groupApprovals = org.mockito.Mockito.mock(com.sacco.mvp.accounting.loans.service.LoanGroupApprovalService.class);
    private final com.sacco.mvp.accounting.charges.service.LoanChargeService loanCharges = org.mockito.Mockito.mock(com.sacco.mvp.accounting.charges.service.LoanChargeService.class);
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"daniel.manager"})
    void userAccessShowsUsernameOrEmailRatherThanStaffNumberAsLoginId(String username) {
        UUID id = UUID.randomUUID();
        Member member = Member.builder().id(id).saccoId("TEST").stationId("BR-1")
            .position(Position.MANAGER).memberAccount(false).staffNo("10001")
            .email("manager@example.invalid").username(username).status(MemberStatus.ACTIVE).build();
        when(memberRepository.findUserAccessByScope("TEST", "BR-1", id)).thenReturn(Optional.of(member));
        var view = adminService.userAccess("TEST", "BR-1", id);
        assertThat(view.getLoginId()).isEqualTo(username == null ? "manager@example.invalid" : username);
        assertThat(view.getStaffMemberNumber()).isEqualTo("10001");
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value = MemberStatus.class, names = {"INVITED", "INACTIVE"})
    void resendStaffInvitationPreservesIdentityRolesAndClaims(MemberStatus status) {
        UUID id = UUID.randomUUID(), actor = UUID.randomUUID();
        Member member = Member.builder().id(id).saccoId("SACCO-01").stationId("ST-1")
            .memberNo("STAFF-10002").staffNo("10002").fullName("Staff Example").email("staff@example.invalid")
            .position(Position.MANAGER).staffRoles(new LinkedHashSet<>(List.of(Position.MANAGER)))
            .memberAccount(false).status(status).passwordHash("OTP_ONLY_LOGIN").build();
        when(memberRepository.findForStaffInvitation(id, "SACCO-01", "ST-1")).thenReturn(Optional.of(member));

        adminService.resendStaffInvitation("SACCO-01", "ST-1", actor, Set.of(Position.MINOR_ADMIN), id);

        assertThat(member.getStatus()).isEqualTo(MemberStatus.INVITED);
        assertThat(member.getStaffNo()).isEqualTo("10002");
        assertThat(member.getPasswordHash()).isEqualTo("OTP_ONLY_LOGIN");
        assertThat(member.getStaffRolesResolved()).containsExactly(Position.MANAGER);
        assertThat(issuedInvitationCount.get()).isEqualTo(1);
        assertThat(lastInvitedMember.get()).isSameAs(member);
        assertThat(lastInvitedBy.get()).isEqualTo(actor);
        verifyNoInteractions(memberAccessClaimRepository);
        verify(auditLogRepository).save(argThat(log -> "ADMIN_RESEND_STAFF_INVITE".equals(log.getAction())));
    }

    @Test
    void resendStaffInvitationRejectsRecordOutsideSelectedScope() {
        UUID id = UUID.randomUUID();
        when(memberRepository.findForStaffInvitation(id, "SACCO-01", "ST-1")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> adminService.resendStaffInvitation("SACCO-01", "ST-1", UUID.randomUUID(), Set.of(Position.MINOR_ADMIN), id))
            .isInstanceOf(IllegalArgumentException.class).hasMessage("admin.users.invite.notFound");
        assertThat(issuedInvitationCount.get()).isZero();
        verify(memberRepository, never()).save(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"active", "accepted", "client", "super-admin"})
    void resendStaffInvitationCannotResetAcceptedAccountsClientsOrElevatedStaff(String scenario) {
        UUID id = UUID.randomUUID();
        Position role = scenario.equals("super-admin") ? Position.ADMIN : Position.MANAGER;
        Member member = Member.builder().id(id).saccoId("SACCO-01").stationId("ST-1")
            .position(role).staffRoles(new LinkedHashSet<>(List.of(role)))
            .memberAccount(scenario.equals("client"))
            .status(scenario.equals("active") ? MemberStatus.ACTIVE : MemberStatus.INACTIVE)
            .passwordHash(scenario.equals("accepted") ? "encoded-password" : "OTP_ONLY_LOGIN").build();
        when(memberRepository.findForStaffInvitation(id, "SACCO-01", "ST-1")).thenReturn(Optional.of(member));
        assertThatThrownBy(() -> adminService.resendStaffInvitation("SACCO-01", "ST-1", UUID.randomUUID(), Set.of(Position.MINOR_ADMIN), id))
            .isInstanceOf(IllegalStateException.class);
        assertThat(issuedInvitationCount.get()).isZero();
        verify(memberRepository, never()).save(any());
    }

    @Test
    void cancelledUnacceptedStaffCannotBeActivatedThroughStatusSave() {
        UUID id = UUID.randomUUID();
        Member member = Member.builder().id(id).saccoId("SACCO-01").stationId("ST-1")
            .position(Position.MANAGER).staffRoles(new LinkedHashSet<>(List.of(Position.MANAGER)))
            .memberAccount(false).status(MemberStatus.INACTIVE).passwordHash("OTP_ONLY_LOGIN").build();
        when(memberRepository.findById(id)).thenReturn(Optional.of(member));
        assertThatThrownBy(() -> adminService.updateUser("SACCO-01", "ST-1", UUID.randomUUID(), Set.of(Position.MINOR_ADMIN),
            id, List.of(Position.MANAGER), MemberStatus.ACTIVE, List.of()))
            .isInstanceOf(IllegalStateException.class).hasMessage("admin.users.invite.activationRequired");
        verify(memberRepository, never()).save(any());
    }

    @Mock private MemberRepository memberRepository;
    @Mock private UserSettingsRepository userSettingsRepository;
    @Mock private LoanApplicationRepository loanApplicationRepository;
    @Mock private LoanProductSettingRepository loanProductSettingRepository;
    @Mock private LoanProductBoardReviewerRepository loanProductBoardReviewerRepository;
    @Mock private RegisteredSaccoRepository registeredSaccoRepository;
    @Mock private SaccoSettingsRepository saccoSettingsRepository;
    @Mock private SaccoStationRepository saccoStationRepository;
    @Mock private SaccoStationPolicyRepository saccoStationPolicyRepository;
    @Mock private NotificationRepository notificationRepository;
    @Mock private OutboxEventRepository outboxEventRepository;
    @Mock private AuditLogRepository auditLogRepository;
    @Mock private StationSmsAccountRepository stationSmsAccountRepository;
    @Mock private AdminIncidentRepository adminIncidentRepository;
    @Mock private GuarantorRequestRepository guarantorRequestRepository;
    @Mock private ManagerReviewRepository managerReviewRepository;
    @Mock private MemberAccessClaimRepository memberAccessClaimRepository;

    private AdminService adminService;
    private AtomicInteger issuedInvitationCount;
    private AtomicInteger revokedInvitationCount;
    private AtomicReference<Member> lastInvitedMember;
    private AtomicReference<UUID> lastInvitedBy;
    private AtomicReference<UUID> lastRevokedMemberId;
    private AtomicReference<UUID> lastRevokedBy;

    @BeforeEach
    void setUp() {
        issuedInvitationCount = new AtomicInteger();
        revokedInvitationCount = new AtomicInteger();
        lastInvitedMember = new AtomicReference<>();
        lastInvitedBy = new AtomicReference<>();
        lastRevokedMemberId = new AtomicReference<>();
        lastRevokedBy = new AtomicReference<>();
        ObjectMapper objectMapper = new ObjectMapper();
        UserClaimService userClaimService = new UserClaimService(memberAccessClaimRepository, userSettingsRepository, objectMapper);
        RoleDirectoryService roleDirectoryService = new RoleDirectoryService(memberRepository, userClaimService);
        ApplicationClock applicationClock = new ApplicationClock("Africa/Nairobi");
        AuditService auditService = new AuditService(auditLogRepository, objectMapper, applicationClock);
        AdminAlertService adminAlertService = new AdminAlertService(
            roleDirectoryService,
            notificationRepository,
            adminIncidentRepository,
            objectMapper
        );
        NotificationViewService notificationViewService = new NotificationViewService(objectMapper, memberRepository, new AccessControlService(), applicationClock);
        SaccoConfigurationService saccoConfigurationService = new SaccoConfigurationService(loanProductSettingRepository);
        NameSignatureService nameSignatureService = new NameSignatureService();
        SaccoRegistryService saccoRegistryService = new SaccoRegistryService(
            registeredSaccoRepository,
            saccoStationRepository,
            saccoSettingsRepository,
            null,
            org.mockito.Mockito.mock(SmsUnitTransactionService.class),
            auditService,
            org.mockito.Mockito.mock(org.springframework.jdbc.core.JdbcTemplate.class)
        );
        MinorAdminInvitationService minorAdminInvitationService = new MinorAdminInvitationService(
            null,
            memberRepository,
            null,
            null,
            null,
            nameSignatureService,
            org.mockito.Mockito.mock(org.springframework.context.MessageSource.class)
        ) {
            @Override
            public com.sacco.mvp.domain.MinorAdminInvitation issueInvitation(Member member, UUID invitedBy) {
                issuedInvitationCount.incrementAndGet();
                lastInvitedMember.set(member);
                lastInvitedBy.set(invitedBy);
                return null;
            }

            @Override
            public void revokeInvitation(UUID memberId, UUID revokedBy) {
                revokedInvitationCount.incrementAndGet();
                lastRevokedMemberId.set(memberId);
                lastRevokedBy.set(revokedBy);
            }
        };
        AtomicInteger staffNumberSequence = new AtomicInteger(10000);
        lenient().when(memberRepository.nextStaffNumberValue())
            .thenAnswer(invocation -> (long) staffNumberSequence.getAndIncrement());
        lenient().when(memberAccessClaimRepository.findByIdMemberId(any()))
            .thenReturn(List.of());

        adminService = new AdminService(
            memberRepository,
            userSettingsRepository,
            loanApplicationRepository,
            loanProductSettingRepository,
            org.mockito.Mockito.mock(LoanProductRequiredAttachmentService.class),
            loanProductBoardReviewerRepository,
            saccoSettingsRepository,
            saccoStationRepository,
            saccoStationPolicyRepository,
            notificationRepository,
            outboxEventRepository,
            auditLogRepository,
            stationSmsAccountRepository,
            adminIncidentRepository,
            guarantorRequestRepository,
            managerReviewRepository,
            auditService,
            adminAlertService,
            notificationViewService,
            userClaimService,
            roleDirectoryService,
            saccoConfigurationService,
            saccoRegistryService,
            minorAdminInvitationService,
            objectMapper,
            nameSignatureService,
            applicationClock,
            org.mockito.Mockito.mock(com.sacco.mvp.accounting.loans.service.LoanProductAccountService.class),
            loanCharges,
            groupApprovals, org.mockito.Mockito.mock(com.sacco.mvp.accounting.penalties.service.PenaltyPolicyService.class)
        );
    }

    @Test
    void dashboardReadsSelectedStationSmsBalanceWithoutCreatingAccount() {
        StationSmsAccount account = StationSmsAccount.builder()
            .id(UUID.randomUUID())
            .saccoId("SACCO-1")
            .stationId("ST-1")
            .availableUnits(17)
            .status(SmsUnitStatus.LOW)
            .build();
        when(outboxEventRepository.findRecentFailedForScope("SACCO-1", "ST-1"))
            .thenReturn(List.of());
        when(auditLogRepository.searchEventLogViewScoped(any(), any(), any(), eq("SACCO-1"), eq("ST-1"), any()))
            .thenReturn(new PageImpl<>(List.of()));
        when(adminIncidentRepository.findTop50BySaccoIdAndCreatedAtAfterOrderByCreatedAtDesc(eq("SACCO-1"), any()))
            .thenReturn(List.of());
        when(memberRepository.countByStatusForScope("SACCO-1", "ST-1")).thenReturn(List.of());
        when(stationSmsAccountRepository.findBySaccoIdAndStationId("SACCO-1", "ST-1")).thenReturn(Optional.of(account));

        AdminService.AdminDashboard dashboard = adminService.dashboard("SACCO-1", "ST-1", UUID.randomUUID());

        assertThat(dashboard.getSmsBalance().getAvailableUnits()).isEqualTo(17);
        assertThat(dashboard.getSmsBalance().getStationId()).isEqualTo("ST-1");
        assertThat(dashboard.getSmsBalance().getStatusLabel()).isEqualTo("Low");
        verify(stationSmsAccountRepository, never()).save(any());
    }

    @Test
    void usersPageSearchesByUserIdPrefixAndSeparatesStaffNumber() {
        UUID accountId = UUID.fromString("12345678-1234-1234-1234-123456789abc");
        Member staff = Member.builder()
            .id(accountId)
            .saccoId("SACCO-1")
            .stationId("ST-1")
            .memberNo("10002")
            .fullName("Loan Officer")
            .email("officer@example.com")
            .phone("255712345678")
            .position(Position.LOAN_OFFICER)
            .staffRoles(new LinkedHashSet<>(List.of(Position.LOAN_OFFICER)))
            .memberAccount(false)
            .status(MemberStatus.INVITED)
            .createdAt(OffsetDateTime.now())
            .build();

        when(memberRepository.findUserAccessPageByUserId(eq("SACCO-1"), eq("ST-1"), eq("1234"), any()))
            .thenReturn(new PageImpl<>(List.of(staff)));

        AdminService.UserAccessView row = adminService
            .usersPage("SACCO-1", "ST-1", "userId", "1234", 0, 25)
            .getContent()
            .get(0);

        assertThat(row.getUserIdLabel()).isEqualTo("12345678");
        assertThat(row.getMemberNumber()).isEqualTo("-");
        assertThat(row.getStaffMemberNumber()).isEqualTo("10002");
        assertThat(row.getPhone()).isEqualTo("255712345678");
        assertThat(row.getDisplayStatus()).isEqualTo("Invite email sent - waiting");
        verify(memberRepository, never()).findUserAccessPageByName(any(), any(), any(), any());
    }

    @Test
    void usersPageSearchesByNameAndSeparatesMemberNumber() {
        UUID accountId = UUID.fromString("87654321-1234-1234-1234-123456789abc");
        Member member = Member.builder()
            .id(accountId)
            .saccoId("SACCO-1")
            .stationId("ST-1")
            .memberNo("MEM001")
            .fullName("Member User")
            .email("member@example.com")
            .phone("255798765432")
            .position(Position.MEMBER)
            .memberAccount(true)
            .status(MemberStatus.ACTIVE)
            .createdAt(OffsetDateTime.now())
            .build();

        when(memberRepository.findUserAccessPageByName(eq("SACCO-1"), eq("ST-1"), eq("member"), any()))
            .thenReturn(new PageImpl<>(List.of(member)));

        AdminService.UserAccessView row = adminService
            .usersPage("SACCO-1", "ST-1", "name", " Member ", 0, 25)
            .getContent()
            .get(0);

        assertThat(row.getUserIdLabel()).isEqualTo("87654321");
        assertThat(row.getMemberNumber()).isEqualTo("MEM001");
        assertThat(row.getStaffMemberNumber()).isEqualTo("-");
        assertThat(row.getPhone()).isEqualTo("255798765432");
        assertThat(row.getDisplayStatus()).isEqualTo("ACTIVE");
        verify(memberRepository, never()).findUserAccessPageByUserId(any(), any(), any(), any());
    }

    @Test
    void userAccessLoadsSingleUserInsideSaccoAndStationScope() {
        UUID accountId = UUID.fromString("12345678-1234-1234-1234-123456789abc");
        Member staff = Member.builder()
            .id(accountId)
            .saccoId("SACCO-1")
            .stationId("ST-1")
            .memberNo("STAFF-10002")
            .staffNo("10002")
            .fullName("Manager User")
            .email("manager@example.com")
            .phone("255712345678")
            .position(Position.MANAGER)
            .staffRoles(new LinkedHashSet<>(List.of(Position.MANAGER)))
            .memberAccount(false)
            .status(MemberStatus.ACTIVE)
            .createdAt(OffsetDateTime.now())
            .build();

        when(memberRepository.findUserAccessByScope("SACCO-1", "ST-1", accountId))
            .thenReturn(Optional.of(staff));

        AdminService.UserAccessView view = adminService.userAccess("SACCO-1", "ST-1", accountId);

        assertThat(view.getAccountId()).isEqualTo(accountId);
        assertThat(view.getStaffMemberNumber()).isEqualTo("10002");
        assertThat(view.getRoleSummary()).isEqualTo("General Manager");
    }

    @Test
    void activeStaffGroupChangesKeepStaffAccessWithoutBorrowerAcknowledgement() {
        UUID id = UUID.randomUUID();
        OffsetDateTime previous = OffsetDateTime.now().minusDays(2);
        Member member = Member.builder().id(id).saccoId("SACCO-01").stationId("ST-1")
            .memberNo("STAFF-1").memberAccount(false).position(Position.MANAGER)
            .staffRoles(new LinkedHashSet<>(List.of(Position.MANAGER)))
            .staffNo("12345").staffAccessStatus(StaffAccessStatus.ACTIVE).status(MemberStatus.ACTIVE)
            .staffAccessAssignedAt(previous).staffAccessActivatedAt(previous).build();
        when(memberRepository.findById(id)).thenReturn(Optional.of(member));
        when(memberRepository.save(any(Member.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(userSettingsRepository.existsById(id)).thenReturn(true);

        adminService.updateUser("SACCO-01", "ST-1", UUID.randomUUID(),
            Set.of(Position.MINOR_ADMIN), id, List.of(Position.MANAGER, Position.FINANCE_MANAGER), MemberStatus.ACTIVE);

        assertThat(member.getStaffAccessStatus()).isEqualTo(StaffAccessStatus.ACTIVE);
        assertThat(member.getActiveStaffRolesResolved()).contains(Position.MANAGER,Position.FINANCE_MANAGER);
        assertThat(issuedInvitationCount.get()).isZero();

    }

    @Test void openEndedProductKeepsTheConfiguredInstallmentAndAccrualPeriods() {
        var actor = new com.sacco.mvp.security.AppUserPrincipal(Member.builder().id(UUID.randomUUID()).saccoId("SACCO-01")
            .stationId("ST-1").position(Position.ICT_MANAGER).staffAccessStatus(StaffAccessStatus.ACTIVE).status(MemberStatus.ACTIVE).build(),
            Set.of(UserClaim.LOAN_PRODUCTS_CREATE));
        when(loanProductSettingRepository.save(any())).thenAnswer(call -> call.getArgument(0));
        var terms = new com.sacco.mvp.service.dto.LoanProductRepaymentForm();
        terms.setMonthlyMinimum(true);
        terms.setOpenEndedFrequency(RepaymentFrequency.BIWEEKLY);
        terms.setInterestAccrualMode(InterestAccrualMode.DAILY);
        var product = adminService.createLoanProductTenure("SACCO-01",actor.getMemberId(),"OPEN","Open loan","Open loan",1,
            new BigDecimal("100"),new BigDecimal("1000"),0,BigDecimal.ZERO,BigDecimal.ZERO,BigDecimal.ZERO,
            new BigDecimal("0.24"),InterestMethod.REDUCING_BALANCE,null,null,false,true,true,false,
            LoanProductStatus.ACTIVE,null,"MONTHS",null,null,actor,null,false,null,new com.sacco.mvp.service.dto.LoanProductDocumentsForm(),terms);
        assertThat(product.isMonthlyMinimum()).isTrue();
        assertThat(product.getResolvedRepaymentFrequency()).isEqualTo(RepaymentFrequency.BIWEEKLY);
        assertThat(product.getInterestAccrualMode()).isEqualTo(InterestAccrualMode.DAILY);
    }

    @Test void creatingProductSavesTheInitialWorkflowForTheGeneratedProduct() {
        var actor = new com.sacco.mvp.security.AppUserPrincipal(Member.builder().id(UUID.randomUUID()).saccoId("SACCO-01")
            .stationId("ST-1").position(Position.ICT_MANAGER).staffAccessStatus(StaffAccessStatus.ACTIVE).status(MemberStatus.ACTIVE).build(),
            Set.of(UserClaim.LOAN_PRODUCTS_CREATE,UserClaim.APPROVAL_FLOW_CONFIGURE));
        var approval = new com.sacco.mvp.accounting.loans.dto.LoanRecordingDtos.GroupRuleForm();
        var suppliedProduct=UUID.randomUUID();approval.setProductId(suppliedProduct);approval.setExpectedRevision(99);
        approval.setGroups(List.of(Position.CREDIT_OFFICER));approval.setApprovals(List.of(2));
        when(loanProductSettingRepository.save(any())).thenAnswer(call -> call.getArgument(0));
        var topUp=new com.sacco.mvp.service.dto.LoanProductRepaymentForm();
        topUp.setTopUpSettingsPresent(true);topUp.setTopUpAllowed(true);topUp.setTopUpFeesEnabled(true);
        topUp.setTopUpProcessingFee(true);
        var product=adminService.createLoanProductTenure("SACCO-01",actor.getMemberId(),"WORKFLOW","Workflow Loan","Staff approval",1,
            new BigDecimal("100"),new BigDecimal("1000"),0,BigDecimal.ZERO,BigDecimal.ZERO,BigDecimal.ZERO,
            BigDecimal.ZERO,InterestMethod.FLAT_RATE,1,12,false,true,true,false,
            LoanProductStatus.ACTIVE,null,"MONTHS",null,null,actor,approval,true,new BigDecimal("75.50"),new com.sacco.mvp.service.dto.LoanProductDocumentsForm(),topUp);
        assertThat(approval.getProductId()).isEqualTo(product.getId()).isNotEqualTo(suppliedProduct);
        assertThat(approval.getExpectedRevision()).isZero();
        verify(groupApprovals).saveRule(actor,approval);
        assertThat(product.isTopUpAllowed()).isTrue();
        assertThat(product.isTopUpFeesEnabled()).isTrue();
        assertThat(product.isTopUpProcessingFee()).isTrue();
        assertThat(product.isTopUpApplicationFee()).isFalse();
        assertThat(product.isTopUpInsuranceFee()).isFalse();
        assertThat(product.getTopUpPercentageBasis()).isEqualTo(LoanProductSetting.TopUpPercentageBasis.ADDITIONAL_AMOUNT);
        assertThat(product.getMinTenure()).isEqualTo(1);
        assertThat(product.getMaxTenure()).isEqualTo(12);
        assertThat(product.isCollateralRequired()).isTrue();
        assertThat(product.getResolvedMinCollateralCoverageRatio()).isEqualByComparingTo("0.7550");
    }

    @Test void creatingProductRejectsChargesWithoutAnApprovedPolicy() {
        var actor=new com.sacco.mvp.security.AppUserPrincipal(Member.builder().id(UUID.randomUUID()).saccoId("SACCO-01")
            .stationId("ST-1").position(Position.ICT_MANAGER).staffAccessStatus(StaffAccessStatus.ACTIVE).status(MemberStatus.ACTIVE).build(),
            Set.of(UserClaim.LOAN_PRODUCTS_CREATE,UserClaim.LOAN_PRODUCTS_CONFIGURE,UserClaim.ACCOUNTING_ACCOUNTS_UPDATE));
        assertThatThrownBy(()->adminService.createLoanProductTenure("SACCO-01",actor.getMemberId(),"CHARGES","Fee loan","Charges",1,
            new BigDecimal("100"),new BigDecimal("1000"),0,BigDecimal.TEN,BigDecimal.ZERO,new BigDecimal("0.01"),
            BigDecimal.ZERO,InterestMethod.FLAT_RATE,1,12,false,true,true,false,
            LoanProductStatus.ACTIVE,null,"MONTHS",null,null,actor,null,false,null,new com.sacco.mvp.service.dto.LoanProductDocumentsForm(),null))
            .hasMessage("charges.error.policy");
        verify(loanProductSettingRepository,never()).save(any());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void unchangedOrReducedRolesKeepAcknowledgement(boolean removeRole) {
        UUID id = UUID.randomUUID();
        OffsetDateTime acknowledgedAt = OffsetDateTime.now().minusDays(2);
        Member member = Member.builder().id(id).saccoId("SACCO-01").stationId("ST-1")
            .memberNo("STAFF-1").memberAccount(false).position(Position.MANAGER)
            .staffRoles(new LinkedHashSet<>(List.of(Position.MANAGER, Position.BOARD)))
            .staffNo("12345").staffAccessStatus(StaffAccessStatus.ACTIVE).status(MemberStatus.ACTIVE)
            .staffAccessAssignedAt(acknowledgedAt).staffAccessActivatedAt(acknowledgedAt).build();
        when(memberRepository.findById(id)).thenReturn(Optional.of(member));
        when(userSettingsRepository.existsById(id)).thenReturn(true);

        adminService.updateUser("SACCO-01", "ST-1", UUID.randomUUID(),
            Set.of(Position.MINOR_ADMIN), id,
            removeRole ? List.of(Position.MANAGER) : List.of(Position.MANAGER, Position.BOARD), MemberStatus.ACTIVE);

        assertThat(member.getStaffAccessStatus()).isEqualTo(StaffAccessStatus.ACTIVE);
        assertThat(member.getStaffAccessActivatedAt()).isEqualTo(acknowledgedAt);
        verify(notificationRepository, never()).save(any(Notification.class));
    }

    @Test
    void userAccessRejectsUsersOutsideSaccoOrStationScope() {
        UUID accountId = UUID.randomUUID();
        when(memberRepository.findUserAccessByScope("SACCO-1", "ST-1", accountId))
            .thenReturn(Optional.empty());

        assertThatThrownBy(() -> adminService.userAccess("SACCO-1", "ST-1", accountId))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("Member not found in this SACCO.");
    }

    @Test
    void saccoDetailMembersPageUsesCombinedSearchAndAccountLabels() {
        UUID accountId = UUID.fromString("abcdef12-1234-1234-1234-123456789abc");
        Member staffMember = Member.builder()
            .id(accountId)
            .saccoId("SACCO-1")
            .stationId("ST-1")
            .memberNo("MBR100")
            .fullName("Dual Access User")
            .email("dual@example.com")
            .phone("255700000001")
            .position(Position.MANAGER)
            .staffRoles(new LinkedHashSet<>(List.of(Position.MANAGER)))
            .memberAccount(true)
            .status(MemberStatus.ACTIVE)
            .createdAt(OffsetDateTime.now())
            .build();

        when(memberRepository.findSaccoDetailMemberPage(eq("SACCO-1"), eq("ST-1"), eq("dual"), any()))
            .thenReturn(new PageImpl<>(List.of(staffMember)));

        AdminService.UserAccessView row = adminService
            .saccoDetailMembersPage("SACCO-1", "ST-1", " Dual ", 0, 25)
            .getContent()
            .get(0);

        assertThat(row.getAccountId()).isEqualTo(accountId);
        assertThat(row.getLoginId()).isEqualTo("dual@example.com");
        assertThat(row.getMembershipLabel()).isEqualTo("Client record");
        assertThat(row.getRoleSummary()).isEqualTo("General Manager");
        assertThat(row.getPhone()).isEqualTo("255700000001");
    }

    @Test
    void outboxEventsSearchesByLoanApplicationId() {
        when(outboxEventRepository.searchMonitorView(isNull(), isNull(), isNull(), eq("abc123"), any()))
            .thenReturn(new PageImpl<>(List.of()));

        adminService.outboxEvents(0, 25, null, null, null, " abc123 ");

        verify(outboxEventRepository).searchMonitorView(isNull(), isNull(), isNull(), eq("abc123"), any());
        verify(outboxEventRepository, never()).searchMonitorViewScoped(any(), any(), any(), any(), any(), any(), any());
    }

    private void stubActiveRoleDirectory(String saccoId, List<Member> activeMembers) {
        lenient().when(memberRepository.findBySaccoIdAndStatusOrderByFullNameAsc(saccoId, MemberStatus.ACTIVE))
            .thenReturn(activeMembers);
        activeMembers.forEach(member -> lenient().when(memberRepository.findById(member.getId())).thenReturn(Optional.of(member)));
        lenient().when(memberRepository.findActiveRoleMembers(eq(saccoId), any())).thenAnswer(invocation -> {
            Position position = invocation.getArgument(1);
            return activeMembers.stream()
                .filter(member -> member.getStaffRolesResolved().contains(position))
                .toList();
        });
        lenient().when(memberRepository.findActiveRoleMembersInStation(eq(saccoId), any(), any())).thenAnswer(invocation -> {
            String stationId = invocation.getArgument(1);
            Position position = invocation.getArgument(2);
            return activeMembers.stream()
                .filter(member -> stationId == null || stationId.equalsIgnoreCase(member.getStationId()))
                .filter(member -> member.getStaffRolesResolved().contains(position))
                .toList();
        });
        lenient().when(memberRepository.findActiveMembersWithClaimInStation(eq(saccoId), any(), any())).thenAnswer(invocation -> {
            String stationId = invocation.getArgument(1);
            String claimName = invocation.getArgument(2);
            UserClaim claim = UserClaim.valueOf(claimName);
            return activeMembers.stream()
                .filter(member -> stationId == null || stationId.equalsIgnoreCase(member.getStationId()))
                .filter(member -> UserClaim.defaultClaims(member.getStaffRolesResolved(), member.isMemberAccess()).contains(claim))
                .toList();
        });
        lenient().when(memberRepository.findActiveMembersWithAnyClaimInStation(eq(saccoId), any(), any())).thenAnswer(invocation ->
            membersWithAnyClaim(activeMembers, invocation.getArgument(1), invocation.getArgument(2)));
        lenient().when(memberRepository.countActiveMembersWithAnyClaimInStation(eq(saccoId), any(), any())).thenAnswer(invocation ->
            (long) membersWithAnyClaim(activeMembers, invocation.getArgument(1), invocation.getArgument(2)).size());
    }

    private static List<Member> membersWithAnyClaim(List<Member> activeMembers,
                                                    String stationId,
                                                    Collection<String> claimNames) {
        Set<UserClaim> wanted = claimNames.stream().map(UserClaim::valueOf).collect(java.util.stream.Collectors.toSet());
        return activeMembers.stream()
            .filter(member -> stationId == null || stationId.equalsIgnoreCase(member.getStationId()))
            .filter(member -> {
                Set<UserClaim> granted = UserClaim.defaultClaims(member.getStaffRolesResolved(), member.isMemberAccess());
                return wanted.stream().anyMatch(granted::contains);
            })
            .toList();
    }

    @Test
    void staffOnlyAccountCannotBecomeMemberByClearingRoles() {
        UUID id = UUID.randomUUID();
        Member member = Member.builder().id(id).saccoId("SACCO-01").stationId("ST-1")
            .memberAccount(false).position(Position.CHAIRPERSON).status(MemberStatus.ACTIVE).build();
        when(memberRepository.findById(id)).thenReturn(Optional.of(member));
        assertThatThrownBy(() -> adminService.updateUser("SACCO-01", "ST-1", UUID.randomUUID(),
            Set.of(Position.MINOR_ADMIN), id, List.of(), MemberStatus.ACTIVE, null))
            .hasMessage("Select at least one staff role for the user.");
        verify(memberRepository, never()).save(any());
        verifyNoInteractions(memberAccessClaimRepository);
    }

    @Test
    void aLegacyDualAccountCannotBeEditedAsStaff() {
        UUID id = UUID.randomUUID();
        Member member = Member.builder().id(id).saccoId("SACCO-01").stationId("ST-1")
            .memberAccount(true).position(Position.MINOR_ADMIN).status(MemberStatus.ACTIVE).build();
        when(memberRepository.findById(id)).thenReturn(Optional.of(member));
        assertThatThrownBy(() -> adminService.updateUser("SACCO-01", "ST-1", id,
            Set.of(Position.MINOR_ADMIN), id, List.of(), MemberStatus.ACTIVE, null))
            .isInstanceOf(org.springframework.security.access.AccessDeniedException.class).hasMessage("Client records cannot have staff access");
        verify(memberRepository, never()).save(any());
    }

    private LoanProductSetting createProductWithStage(ApprovalWorkflowStage stage, List<UUID> reviewers) {
        return createProductWithStage(stage, reviewers, null);
    }

    private LoanProductSetting createProductWithStage(ApprovalWorkflowStage stage, List<UUID> reviewers, Integer maximumActiveLoans) {
        return adminService.createLoanProduct("SACCO-01",UUID.randomUUID(),"ELIGIBILITY","Eligibility Loan","Workflow eligibility",1,new BigDecimal("100"),new BigDecimal("1000"),0,BigDecimal.ZERO,BigDecimal.ZERO,BigDecimal.ZERO,BigDecimal.ZERO,InterestMethod.FLAT_RATE,1,12,maximumActiveLoans != null,true,true,false,LoanProductStatus.ACTIVE,maximumActiveLoans);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value = ApprovalWorkflowStage.class,
        names = {"MANAGER", "LOAN_OFFICER", "CHAIRPERSON", "BOARD", "CREDIT_COMMITTEE", "ACCOUNTANT"})
    void enabledWorkflowStageAcceptsActiveApproverAndIgnoresDisabledStageSelections(ApprovalWorkflowStage stage) {
        Position role = Position.valueOf(stage.name());
        Member approver = Member.builder().id(UUID.randomUUID()).saccoId("SACCO-01").fullName("Approver")
            .position(role).status(MemberStatus.ACTIVE).staffAccessStatus(StaffAccessStatus.ACTIVE).build();
        Member teller = Member.builder().id(UUID.randomUUID()).saccoId("SACCO-01").fullName("Teller")
            .position(Position.DISBURSEMENT_OFFICER).status(MemberStatus.ACTIVE)
            .staffAccessStatus(StaffAccessStatus.ACTIVE).build();
        stubActiveRoleDirectory("SACCO-01", List.of(approver, teller));
        when(loanProductSettingRepository.save(any())).thenAnswer(call -> call.getArgument(0));
        assertThat(createProductWithStage(stage, List.of(approver.getId()))).isNotNull();
        verify(loanProductSettingRepository).save(any());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {0, 11})
    void createLoanProductRejectsInvalidActiveLoanLimitBeforeSaving(int limit) {
        assertThatThrownBy(() -> createProductWithStage(ApprovalWorkflowStage.MANAGER, List.of(), limit))
            .hasMessage("Allowed active loans must be between 1 and 10.");
        verify(loanProductSettingRepository, never()).save(any());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {1, 10})
    void createLoanProductPersistsActiveLoanLimit(int limit) {
        Member approver = Member.builder().id(UUID.randomUUID()).saccoId("SACCO-01").fullName("Approver")
            .position(Position.MANAGER).status(MemberStatus.ACTIVE).staffAccessStatus(StaffAccessStatus.ACTIVE).build();
        Member teller = Member.builder().id(UUID.randomUUID()).saccoId("SACCO-01").fullName("Teller")
            .position(Position.DISBURSEMENT_OFFICER).status(MemberStatus.ACTIVE)
            .staffAccessStatus(StaffAccessStatus.ACTIVE).build();
        stubActiveRoleDirectory("SACCO-01", List.of(approver, teller));
        when(loanProductSettingRepository.save(any())).thenAnswer(call -> call.getArgument(0));
        LoanProductSetting product = createProductWithStage(ApprovalWorkflowStage.MANAGER, List.of(), limit);
        assertThat(product.getMaximumActiveLoans()).isEqualTo(limit);
        assertThat(product.isApplicationWithActiveLoanAllowed()).isTrue();
    }

    @Test
    void platformSupportIncidentsExcludeSystemAlerts() {
        AdminIncident supportIncident = AdminIncident.builder()
            .id(UUID.randomUUID())
            .saccoId("SACCO-01")
            .category("SUPPORT_MESSAGE")
            .source("Workspace Admin Support")
            .subject("Station login issue")
            .message("Users cannot sign in at the branch.")
            .severity(IncidentSeverity.MEDIUM)
            .status(IncidentStatus.OPEN)
            .createdAt(OffsetDateTime.now())
            .updatedAt(OffsetDateTime.now())
            .build();
        AdminIncident systemAlert = AdminIncident.builder()
            .id(UUID.randomUUID())
            .category("SYSTEM_ALERT")
            .source("Web Request")
            .subject("Unhandled application error")
            .message("Stack trace omitted")
            .severity(IncidentSeverity.HIGH)
            .status(IncidentStatus.OPEN)
            .createdAt(OffsetDateTime.now().minusMinutes(1))
            .updatedAt(OffsetDateTime.now().minusMinutes(1))
            .build();
        when(adminIncidentRepository.findRecentForReview(any(), any(), any(), any()))
            .thenReturn(List.of(systemAlert, supportIncident));

        List<AdminIncident> incidents = adminService.platformSupportIncidents(null, null, null, null);

        assertThat(incidents).containsExactly(supportIncident);
    }

    @Test
    void memberSupportArchiveReportsWhenStationAdminReadsIncidentNotification() {
        UUID memberId = UUID.randomUUID();
        UUID incidentId = UUID.randomUUID();
        AdminIncident incident = AdminIncident.builder()
            .id(incidentId)
            .saccoId("SACCO-01")
            .reportedByMemberId(memberId)
            .category("SUPPORT_MESSAGE")
            .source("Member Support")
            .subject("Loan page issue")
            .message("I cannot open my application.")
            .severity(IncidentSeverity.MEDIUM)
            .status(IncidentStatus.OPEN)
            .createdAt(OffsetDateTime.now())
            .updatedAt(OffsetDateTime.now())
            .build();
        Notification notification = Notification.builder()
            .id(UUID.randomUUID())
            .recipientMemberId(UUID.randomUUID())
            .type("SUPPORT_MESSAGE")
            .payload("{\"details\":{\"incidentId\":\"" + incidentId + "\"}}")
            .readAt(OffsetDateTime.now())
            .createdAt(OffsetDateTime.now())
            .build();
        when(adminIncidentRepository.findSupportArchivePage(
            eq(memberId), eq("Member Support"), isNull(), isNull(), any()))
            .thenReturn(new PageImpl<>(List.of(incident)));
        when(notificationRepository.findReadSupportIncidentIds(Set.of(incidentId)))
            .thenReturn(List.of(incidentId));

        List<AdminService.SupportArchiveView> archive = adminService.memberSupportArchive(memberId);

        assertThat(archive).hasSize(1);
        assertThat(archive.get(0).isReadBySuperAdmin()).isTrue();
    }

    @Test
    void suspendAndRestoreStationAccessUpdatesStationAndAuditsChange() {
        UUID adminId = UUID.randomUUID();
        SaccoStation station = SaccoStation.builder()
            .id(UUID.randomUUID())
            .saccoId("SACCO-01")
            .stationId("AR704")
            .active(true)
            .createdAt(OffsetDateTime.now())
            .updatedAt(OffsetDateTime.now())
            .build();

        when(saccoStationRepository.findBySaccoIdAndStationId("SACCO-01", "AR704")).thenReturn(Optional.of(station));
        when(saccoStationRepository.save(any(SaccoStation.class))).thenAnswer(invocation -> invocation.getArgument(0));

        adminService.suspendStationAccess("SACCO-01", "AR704", adminId, "Payment overdue", java.time.LocalDate.of(2026, 5, 31));

        assertThat(station.isAccessSuspended()).isTrue();
        assertThat(station.getAccessRestrictionReason()).isEqualTo("Payment overdue");
        assertThat(station.getPaymentDueDate()).isEqualTo(java.time.LocalDate.of(2026, 5, 31));
        assertThat(station.getAccessSuspendedByMemberId()).isEqualTo(adminId);
        verify(auditLogRepository).save(argThat(log -> "PLATFORM_SUSPEND_STATION_ACCESS".equals(log.getAction())));

        adminService.restoreStationAccess("SACCO-01", "AR704", adminId);

        assertThat(station.isAccessSuspended()).isFalse();
        assertThat(station.getPaymentDueDate()).isNull();
        assertThat(station.getAccessRestrictionReason()).isNull();
        assertThat(station.getAccessSuspendedByMemberId()).isNull();
        verify(auditLogRepository).save(argThat(log -> "PLATFORM_RESTORE_STATION_ACCESS".equals(log.getAction())));
    }

    @Test
    void createUserRejectsEmailAlreadyUsedByAnyAccount() {
        when(memberRepository.existsByEmailIgnoreCase("existing@example.com")).thenReturn(true);

        assertThatThrownBy(() -> adminService.createUser(
            "SACCO-01",
            "ST-1",
            UUID.randomUUID(),
            Set.of(Position.ADMIN),
            "Mary Jane Manager",
            " Existing@Example.com ",
            "255700000005",
            List.of(Position.MANAGER)
        ))
            .isInstanceOf(IllegalStateException.class)
            .hasMessage("That email address is already in use.");

        verify(memberRepository).existsByEmailIgnoreCase("existing@example.com");
        verify(memberRepository, never()).save(any(Member.class));
        assertThat(issuedInvitationCount.get()).isZero();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "Asha Mushi", "Asha Jane Mary Mushi", "Asha 123 Mushi", "Asha <Jane> Mushi"})
    void staffRegistrationRequiresExactlyThreeNamesBeforeLookingUpContacts(String name) {
        assertThatThrownBy(() -> adminService.createUser("I1", "B1", UUID.randomUUID(), Set.of(Position.ADMIN),
            name, "asha@example.invalid", "255712345678", List.of(Position.CREDIT_OFFICER)))
            .hasMessage("staffRegistration.nameInvalid");
        verifyNoInteractions(memberRepository);
    }

    @Test
    void contactAvailabilityNormalizesContactsAndReturnsNoAccountDetails() {
        var actor = staffRegistrar();
        when(memberRepository.existsByEmailIgnoreCase("asha@example.invalid")).thenReturn(true);
        when(memberRepository.existsByPhone("255712345678")).thenReturn(true);
        assertThat(adminService.staffContactAvailable(actor, "email", " Asha@Example.Invalid ")).isFalse();
        assertThat(adminService.staffContactAvailable(actor, "phone", "0712345678")).isFalse();
        assertThat(adminService.staffContactAvailable(actor, "email", "new@example.invalid")).isTrue();
        verify(memberRepository, never()).findByEmailIgnoreCase(any());
        verify(memberRepository, never()).findByPhone(any());
    }

    @Test
    void contactAvailabilityRejectsInvalidValuesAndStaleAssignments() {
        var actor = staffRegistrar();
        for (var request : List.of(new String[]{"email", "bad"}, new String[]{"email", "x".repeat(161)},
            new String[]{"phone", "invalid255712345678"}, new String[]{"phone", ""}, new String[]{"other", "value"})) {
            assertThatThrownBy(() -> adminService.staffContactAvailable(actor, request[0], request[1]))
                .isInstanceOf(IllegalArgumentException.class);
        }
        verify(memberRepository, never()).existsByEmailIgnoreCase(any());
        verify(memberRepository, never()).existsByPhone(any());
        when(memberRepository.findById(actor.getMemberId())).thenReturn(Optional.of(Member.builder()
            .id(actor.getMemberId()).saccoId("I1").stationId("OTHER").status(MemberStatus.ACTIVE)
            .staffAccessStatus(StaffAccessStatus.ACTIVE).build()));
        assertThatThrownBy(() -> adminService.staffContactAvailable(actor, "email", "asha@example.invalid"))
            .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
    }

    @Test
    void contactAvailabilityRequiresAnExplicitCreateClaim() {
        assertThatThrownBy(() -> adminService.staffContactAvailable(null, "email", "asha@example.invalid"))
            .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        var member = Member.builder().id(UUID.randomUUID()).saccoId("I1").stationId("B1")
            .position(Position.ICT_MANAGER).staffAccessStatus(StaffAccessStatus.ACTIVE).status(MemberStatus.ACTIVE).build();
        var actor = new com.sacco.mvp.security.AppUserPrincipal(member, Set.of());
        assertThatThrownBy(() -> adminService.staffContactAvailable(actor, "email", "asha@example.invalid"))
            .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        verifyNoInteractions(memberRepository);
    }

    private com.sacco.mvp.security.AppUserPrincipal staffRegistrar() {
        var member = Member.builder().id(UUID.randomUUID()).saccoId("I1").stationId("B1")
            .position(Position.ICT_MANAGER).staffAccessStatus(StaffAccessStatus.ACTIVE).status(MemberStatus.ACTIVE).build();
        when(memberRepository.findById(member.getId())).thenReturn(Optional.of(member));
        return new com.sacco.mvp.security.AppUserPrincipal(member, Set.of(UserClaim.USER_ACCESS_CREATE));
    }

    @Test
    void updateUserAllowsSaccosAdminToOverlapWithEveryStaffRoleAndDefaultClaims() {
        UUID accountId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        Member member = Member.builder()
            .id(accountId)
            .saccoId("SACCO-01")
            .stationId("ST-1")
            .memberNo("MINOR001")
            .fullName("SACCOS Admin")
            .email("minor@example.com")
            .status(MemberStatus.ACTIVE)
            .position(Position.MINOR_ADMIN)
            .staffRoles(new LinkedHashSet<>(List.of(Position.MINOR_ADMIN)))
            .memberAccount(false)
            .createdAt(OffsetDateTime.now().minusDays(1))
            .build();
        UserSettings settings = UserSettings.builder()
            .memberId(accountId)
            .language("en")
            .notificationPrefs("{}")
            .createdAt(OffsetDateTime.now().minusDays(1))
            .updatedAt(OffsetDateTime.now().minusDays(1))
            .build();

        when(memberRepository.findById(accountId)).thenReturn(Optional.of(member));
        when(memberRepository.existsBySaccoIdAndStationIdIgnoreCaseAndPositionAndIdNot("SACCO-01", "ST-1", Position.MINOR_ADMIN, accountId)).thenReturn(false);
        when(userSettingsRepository.existsById(accountId)).thenReturn(true);
        when(userSettingsRepository.findById(accountId)).thenReturn(Optional.of(settings));
        when(memberRepository.save(any(Member.class))).thenAnswer(invocation -> invocation.getArgument(0));

        List<Position> staffRoles = List.of(
            Position.MINOR_ADMIN,
            Position.MANAGER,
            Position.CHAIRPERSON,
            Position.BOARD,
            Position.CREDIT_COMMITTEE,
            Position.LOAN_OFFICER,
            Position.ACCOUNTANT,
            Position.DISBURSEMENT_OFFICER
        );

        adminService.updateUser(
            "SACCO-01",
            "ST-1",
            adminId,
            Set.of(Position.MINOR_ADMIN),
            accountId,
            staffRoles,
            MemberStatus.ACTIVE,
            null
        );

        verify(memberRepository).save(argThat(saved ->
            saved.getStaffRolesResolved().containsAll(staffRoles.stream().map(Position::userGroup).toList())
                && saved.getPosition() == Position.MINOR_ADMIN
        ));
        verify(memberAccessClaimRepository, never()).deleteAll(any());
        verify(memberAccessClaimRepository).save(claimNamed(UserClaim.WORKSPACE_SETTINGS_CONFIGURE));
        verify(memberAccessClaimRepository,never()).save(claimNamed(UserClaim.MANAGER_QUEUE_APPROVE));
        verify(memberAccessClaimRepository,never()).save(claimNamed(UserClaim.CHAIRPERSON_QUEUE_APPROVE));
        verify(memberAccessClaimRepository,never()).save(claimNamed(UserClaim.BOARD_QUEUE_APPROVE));
        verify(memberAccessClaimRepository,never()).save(claimNamed(UserClaim.CREDIT_COMMITTEE_QUEUE_APPROVE));
        verify(memberAccessClaimRepository,never()).save(claimNamed(UserClaim.LOAN_OFFICER_QUEUE_ASSIGN));
        verify(memberAccessClaimRepository,never()).save(claimNamed(UserClaim.ACCOUNTANT_QUEUE_APPROVE));
        verify(memberAccessClaimRepository,never()).save(claimNamed(UserClaim.DISBURSEMENT_QUEUE_DISBURSE));
    }

    @Test
    void updateUserRejectsSuperAdminOverlappingWithOtherRoles() {
        UUID accountId = UUID.randomUUID();
        Member member = Member.builder()
            .id(accountId)
            .saccoId("SACCO-01")
            .stationId("ST-1")
            .memberNo("ADMIN001")
            .fullName("Super Admin")
            .email("admin@example.com")
            .status(MemberStatus.ACTIVE)
            .position(Position.ADMIN)
            .staffRoles(new LinkedHashSet<>(List.of(Position.ADMIN)))
            .memberAccount(false)
            .createdAt(OffsetDateTime.now().minusDays(1))
            .build();

        when(memberRepository.findById(accountId)).thenReturn(Optional.of(member));

        assertThatThrownBy(() -> adminService.updateUser(
            "SACCO-01",
            "ST-1",
            UUID.randomUUID(),
            Set.of(Position.ADMIN),
            accountId,
            List.of(Position.ADMIN, Position.MANAGER),
            MemberStatus.ACTIVE
        ))
            .isInstanceOf(IllegalStateException.class)
            .hasMessage("Super Admin accounts cannot be combined with any other staff role.");

        verify(memberRepository, never()).save(any(Member.class));
    }

    @Test
    void updateUserRemovesMemberOnlyClaimsFromStaffOnlyAccounts() {
        UUID accountId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        Member member = Member.builder()
            .id(accountId)
            .saccoId("SACCO-01")
            .stationId("ST-1")
            .memberNo("MGR001")
            .fullName("Manager User")
            .email("manager@example.com")
            .status(MemberStatus.ACTIVE)
            .position(Position.MANAGER)
            .staffRoles(new LinkedHashSet<>(List.of(Position.MANAGER)))
            .memberAccount(false)
            .createdAt(OffsetDateTime.now().minusDays(1))
            .build();
        UserSettings settings = UserSettings.builder()
            .memberId(accountId)
            .language("en")
            .notificationPrefs("{}")
            .createdAt(OffsetDateTime.now().minusDays(1))
            .updatedAt(OffsetDateTime.now().minusDays(1))
            .build();

        when(memberRepository.findById(accountId)).thenReturn(Optional.of(member));
        when(memberRepository.save(any(Member.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(userSettingsRepository.existsById(accountId)).thenReturn(true);
        when(userSettingsRepository.findById(accountId)).thenReturn(Optional.of(settings));
        when(userSettingsRepository.save(any(UserSettings.class))).thenAnswer(invocation -> invocation.getArgument(0));

        adminService.updateUser(
            "SACCO-01",
            "ST-1",
            adminId,
            Set.of(Position.ADMIN),
            accountId,
            List.of(Position.MANAGER),
            MemberStatus.ACTIVE,
            List.of(UserClaim.MEMBER_LOANS_VIEW, UserClaim.GUARANTOR_REQUESTS_VIEW, UserClaim.LOAN_RECORDING_APPROVE)
        );

        verify(memberAccessClaimRepository).save(claimNamed(UserClaim.LOAN_RECORDING_APPROVE));
        verify(memberAccessClaimRepository,never()).save(claimNamed(UserClaim.MANAGER_QUEUE_VIEW));
        verify(memberAccessClaimRepository, never()).save(claimNamed(UserClaim.MEMBER_LOANS_VIEW));
        verify(memberAccessClaimRepository, never()).save(claimNamed(UserClaim.GUARANTOR_REQUESTS_VIEW));
    }

    @Test
    void updateUserKeepsInstitutionAdminDefaultsWhenTheyAreOmitted() {
        UUID accountId = UUID.randomUUID();
        Member member = Member.builder()
            .id(accountId)
            .saccoId("SACCO-01")
            .stationId("ST-1")
            .memberNo("ADMIN002")
            .fullName("SACCOS Admin")
            .email("admin@example.com")
            .status(MemberStatus.ACTIVE)
            .position(Position.MINOR_ADMIN)
            .staffRoles(new LinkedHashSet<>(List.of(Position.MINOR_ADMIN)))
            .memberAccount(false)
            .createdAt(OffsetDateTime.now().minusDays(1))
            .build();
        when(memberRepository.findById(accountId)).thenReturn(Optional.of(member));
        adminService.updateUser("SACCO-01","ST-1",accountId,Set.of(Position.MINOR_ADMIN),accountId,
            List.of(Position.ICT_MANAGER),MemberStatus.ACTIVE,
            List.of(UserClaim.PLATFORM_SETTINGS_UPDATE, UserClaim.SMS_USAGE_ADD, UserClaim.VOUCHER_RULE_CONFIGURE));
        verify(memberRepository).save(member);
        for(var claim:UserClaim.lockedClaims(Set.of(Position.MINOR_ADMIN))) {
            verify(memberAccessClaimRepository).save(claimNamed(claim));
        }
        verify(memberAccessClaimRepository).save(claimNamed(UserClaim.VOUCHER_RULE_CONFIGURE));
        verify(memberAccessClaimRepository, never()).save(claimNamed(UserClaim.PLATFORM_SETTINGS_UPDATE));
        verify(memberAccessClaimRepository, never()).save(claimNamed(UserClaim.SMS_USAGE_ADD));
    }

    @Test
    void updateUserAllowsExistingMinorAdminToKeepSameSlot() {
        UUID accountId = UUID.randomUUID();
        Member member = Member.builder()
            .id(accountId)
            .saccoId("SACCO-01")
            .stationId("ST-1")
            .memberNo("MINOR001")
            .fullName("SACCOS Admin")
            .email("minor@example.com")
            .position(Position.MINOR_ADMIN)
            .staffRoles(new LinkedHashSet<>(List.of(Position.MINOR_ADMIN)))
            .memberAccount(false)
            .status(MemberStatus.ACTIVE)
            .rank(1)
            .createdAt(OffsetDateTime.now())
            .build();
        UserSettings settings = UserSettings.builder()
            .memberId(accountId)
            .language("en")
            .notificationPrefs("{}")
            .createdAt(OffsetDateTime.now())
            .updatedAt(OffsetDateTime.now())
            .build();

        when(memberRepository.findById(accountId)).thenReturn(Optional.of(member));
        when(memberRepository.existsBySaccoIdAndStationIdIgnoreCaseAndPositionAndIdNot("SACCO-01", "ST-1", Position.MINOR_ADMIN, accountId)).thenReturn(false);
        when(memberRepository.save(any(Member.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(userSettingsRepository.findById(accountId)).thenReturn(Optional.of(settings));
        when(userSettingsRepository.save(any(UserSettings.class))).thenAnswer(invocation -> invocation.getArgument(0));

        adminService.updateUser(
            "SACCO-01",
            "ST-1",
            UUID.randomUUID(),
            Set.of(Position.ADMIN),
            accountId,
            List.of(Position.MINOR_ADMIN),
            MemberStatus.ACTIVE
        );

        verify(memberRepository).save(member);
        verify(userSettingsRepository, times(2)).save(any(UserSettings.class));
    }

    @Test
    void updateMinorAdminRejectsOccupiedSaccoStation() {
        UUID accountId = UUID.randomUUID();
        Member member = Member.builder()
            .id(accountId)
            .saccoId("SACCO-01")
            .stationId("ST-1")
            .memberNo("MINOR001")
            .fullName("SACCOS Admin")
            .email("minor@example.com")
            .position(Position.MINOR_ADMIN)
            .staffRoles(new LinkedHashSet<>(List.of(Position.MINOR_ADMIN)))
            .memberAccount(false)
            .status(MemberStatus.ACTIVE)
            .createdAt(OffsetDateTime.now())
            .build();
        RegisteredSacco registeredSacco = RegisteredSacco.builder()
            .saccoId("SACCO-01")
            .saccoName("SACCO One")
            .active(true)
            .createdAt(OffsetDateTime.now())
            .updatedAt(OffsetDateTime.now())
            .build();
        SaccoStation station = SaccoStation.builder()
            .id(UUID.randomUUID())
            .saccoId("SACCO-01")
            .stationId("ST-2")
            .active(true)
            .createdAt(OffsetDateTime.now())
            .updatedAt(OffsetDateTime.now())
            .build();

        when(memberRepository.findById(accountId)).thenReturn(Optional.of(member));
        when(registeredSaccoRepository.findById("SACCO-01")).thenReturn(Optional.of(registeredSacco));
        when(saccoStationRepository.findBySaccoIdAndStationIdAndActiveTrue("SACCO-01", "ST-2")).thenReturn(Optional.of(station));
        when(memberRepository.existsBySaccoIdAndStationIdIgnoreCaseAndPositionAndIdNot("SACCO-01", "ST-2", Position.MINOR_ADMIN, accountId)).thenReturn(true);

        assertThatThrownBy(() -> adminService.updateMinorAdmin(
            UUID.randomUUID(),
            accountId,
            "SACCO-01",
            "ST-2",
            "SACCOS Admin",
            "minor@example.com",
            null
        ))
            .isInstanceOf(IllegalStateException.class)
            .hasMessage("Each SACCO station can only have one SACCOS Admin account. Update the existing one instead.");

        verify(memberRepository, never()).save(any(Member.class));
    }

    @Test
    void updateMinorAdminAllowsMoveToOpenStationInSameSacco() {
        UUID accountId = UUID.randomUUID();
        Member member = Member.builder()
            .id(accountId)
            .saccoId("SACCO-01")
            .stationId("ST-1")
            .memberNo("MINOR001")
            .fullName("SACCOS Admin")
            .email("minor@example.com")
            .position(Position.MINOR_ADMIN)
            .staffRoles(new LinkedHashSet<>(List.of(Position.MINOR_ADMIN)))
            .memberAccount(false)
            .status(MemberStatus.ACTIVE)
            .rank(1)
            .createdAt(OffsetDateTime.now())
            .build();
        RegisteredSacco registeredSacco = RegisteredSacco.builder()
            .saccoId("SACCO-01")
            .saccoName("SACCO One")
            .active(true)
            .createdAt(OffsetDateTime.now())
            .updatedAt(OffsetDateTime.now())
            .build();
        SaccoStation station = SaccoStation.builder()
            .id(UUID.randomUUID())
            .saccoId("SACCO-01")
            .stationId("ST-2")
            .active(true)
            .createdAt(OffsetDateTime.now())
            .updatedAt(OffsetDateTime.now())
            .build();

        when(memberRepository.findById(accountId)).thenReturn(Optional.of(member));
        when(registeredSaccoRepository.findById("SACCO-01")).thenReturn(Optional.of(registeredSacco));
        when(saccoStationRepository.findBySaccoIdAndStationIdAndActiveTrue("SACCO-01", "ST-2")).thenReturn(Optional.of(station));
        when(memberRepository.existsBySaccoIdAndStationIdIgnoreCaseAndPositionAndIdNot("SACCO-01", "ST-2", Position.MINOR_ADMIN, accountId)).thenReturn(false);
        when(memberRepository.existsByEmailIgnoreCaseAndIdNot("minor2@example.com", accountId)).thenReturn(false);
        when(memberRepository.save(any(Member.class))).thenAnswer(invocation -> invocation.getArgument(0));

        adminService.updateMinorAdmin(
            UUID.randomUUID(),
            accountId,
            "SACCO-01",
            "ST-2",
            "SACCOS Admin Two",
            "minor2@example.com",
            "255712345679"
        );

        assertThat(member.getStationId()).isEqualTo("ST-2");
        assertThat(member.getMemberNo()).isEqualTo("MINOR001");
        assertThat(member.getEmail()).isEqualTo("minor2@example.com");
        verify(memberRepository).save(member);
    }

    @Test
    void updateUserRejectsStationScopedLegacyMemberFromAnotherSacco() {
        UUID accountId = UUID.randomUUID();
        Member member = Member.builder()
            .id(accountId)
            .saccoId("SACCO-ARUSHA-001")
            .stationId("AR704")
            .memberNo("MEM007")
            .fullName("Agnes Member")
            .email("agnes@example.com")
            .position(Position.MEMBER)
            .staffRoles(new LinkedHashSet<>())
            .memberAccount(true)
            .status(MemberStatus.ACTIVE)
            .rank(7)
            .createdAt(OffsetDateTime.now())
            .build();
        UserSettings settings = UserSettings.builder()
            .memberId(accountId)
            .language("en")
            .notificationPrefs("{}")
            .createdAt(OffsetDateTime.now())
            .updatedAt(OffsetDateTime.now())
            .build();

        when(memberRepository.findById(accountId)).thenReturn(Optional.of(member));
        assertThatThrownBy(() -> adminService.updateUser(
            "TAHA SACCOS",
            "AR704",
            UUID.randomUUID(),
            Set.of(Position.MINOR_ADMIN),
            accountId,
            List.of(Position.MANAGER),
            MemberStatus.ACTIVE
        ))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("Member not found in this SACCO");

        assertThat(member.getSaccoId()).isEqualTo("SACCO-ARUSHA-001");
        assertThat(member.getStationId()).isEqualTo("AR704");
        verify(memberRepository, never()).save(member);
    }

    @Test
    void updateUserRejectsManualActivationForInvitedStaff() {
        UUID accountId = UUID.randomUUID();
        Member member = Member.builder()
            .id(accountId)
            .saccoId("SACCO-01")
            .stationId("ST-1")
            .memberNo("10002")
            .fullName("Invited Staff")
            .email("invited@example.com")
            .position(Position.MANAGER)
            .staffRoles(new LinkedHashSet<>(List.of(Position.MANAGER)))
            .memberAccount(false)
            .status(MemberStatus.INVITED)
            .createdAt(OffsetDateTime.now())
            .build();

        when(memberRepository.findById(accountId)).thenReturn(Optional.of(member));

        assertThatThrownBy(() -> adminService.updateUser(
            "SACCO-01",
            "ST-1",
            UUID.randomUUID(),
            Set.of(Position.MINOR_ADMIN),
            accountId,
            List.of(Position.MANAGER),
            MemberStatus.ACTIVE
        ))
            .isInstanceOf(IllegalStateException.class)
            .hasMessage("Invited staff accounts become active only after the invite form is completed.");

        verify(memberRepository, never()).save(any(Member.class));
    }

    @Test
    void updateUserRejectsManualDeactivationForInvitedStaff() {
        UUID accountId = UUID.randomUUID();
        Member member = Member.builder()
            .id(accountId)
            .saccoId("SACCO-01")
            .stationId("ST-1")
            .memberNo("10002")
            .fullName("Invited Staff")
            .email("invited@example.com")
            .position(Position.MANAGER)
            .staffRoles(new LinkedHashSet<>(List.of(Position.MANAGER)))
            .memberAccount(false)
            .status(MemberStatus.INVITED)
            .createdAt(OffsetDateTime.now())
            .build();

        when(memberRepository.findById(accountId)).thenReturn(Optional.of(member));

        assertThatThrownBy(() -> adminService.updateUser(
            "SACCO-01",
            "ST-1",
            UUID.randomUUID(),
            Set.of(Position.MINOR_ADMIN),
            accountId,
            List.of(Position.MANAGER),
            MemberStatus.INACTIVE
        ))
            .isInstanceOf(IllegalStateException.class)
            .hasMessage("Invited staff accounts become active only after the invite form is completed.");

        verify(memberRepository, never()).save(any(Member.class));
    }

    @Test
    void updateUserRejectsMovingActiveStaffBackToInvited() {
        UUID accountId = UUID.randomUUID();
        Member member = Member.builder()
            .id(accountId)
            .saccoId("SACCO-01")
            .stationId("ST-1")
            .memberNo("10002")
            .fullName("Active Staff")
            .email("active@example.com")
            .position(Position.MANAGER)
            .staffRoles(new LinkedHashSet<>(List.of(Position.MANAGER)))
            .memberAccount(false)
            .status(MemberStatus.ACTIVE)
            .createdAt(OffsetDateTime.now())
            .build();

        when(memberRepository.findById(accountId)).thenReturn(Optional.of(member));

        assertThatThrownBy(() -> adminService.updateUser(
            "SACCO-01",
            "ST-1",
            UUID.randomUUID(),
            Set.of(Position.MINOR_ADMIN),
            accountId,
            List.of(Position.MANAGER),
            MemberStatus.INVITED
        ))
            .isInstanceOf(IllegalStateException.class)
            .hasMessage("Staff accounts cannot be manually moved back to invited status.");

        verify(memberRepository, never()).save(any(Member.class));
    }

    @Test
    void updateUserAllowsRoleAndClaimEditsForInvitedStaffWhenStatusRemainsInvited() {
        UUID accountId = UUID.randomUUID();
        Member member = Member.builder()
            .id(accountId)
            .saccoId("SACCO-01")
            .stationId("ST-1")
            .memberNo("10002")
            .fullName("Invited Staff")
            .email("invited@example.com")
            .position(Position.MANAGER)
            .staffRoles(new LinkedHashSet<>(List.of(Position.MANAGER)))
            .memberAccount(false)
            .status(MemberStatus.INVITED)
            .createdAt(OffsetDateTime.now())
            .build();
        UserSettings settings = UserSettings.builder()
            .memberId(accountId)
            .language("en")
            .notificationPrefs("{}")
            .createdAt(OffsetDateTime.now())
            .updatedAt(OffsetDateTime.now())
            .build();

        when(memberRepository.findById(accountId)).thenReturn(Optional.of(member));
        when(memberRepository.save(any(Member.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(userSettingsRepository.existsById(accountId)).thenReturn(true);
        when(userSettingsRepository.findById(accountId)).thenReturn(Optional.of(settings));

        adminService.updateUser(
            "SACCO-01",
            "ST-1",
            UUID.randomUUID(),
            Set.of(Position.MINOR_ADMIN),
            accountId,
            List.of(Position.LOAN_OFFICER),
            MemberStatus.INVITED,
            List.of(UserClaim.LOAN_RECORDING_APPROVE)
        );

        assertThat(member.getStatus()).isEqualTo(MemberStatus.INVITED);
        assertThat(member.getStaffRolesResolved()).contains(Position.LOAN_OFFICER);
        verify(memberRepository).save(member);
        verify(memberAccessClaimRepository).save(claimNamed(UserClaim.LOAN_RECORDING_APPROVE));
    }

    private MemberAccessClaim claimNamed(UserClaim claim) {
        return argThat(saved -> saved != null
            && saved.getId() != null
            && claim.name().equals(saved.getId().getClaimName()));
    }

    @Test
    void reinviteMinorAdminRestoresPlaceholderPassword() {
        UUID accountId = UUID.randomUUID();
        Member member = Member.builder()
            .id(accountId)
            .saccoId("SACCO-01")
            .stationId("ST-1")
            .memberNo("MINOR001")
            .fullName("SACCOS Admin")
            .email("minor@example.com")
            .position(Position.MINOR_ADMIN)
            .staffRoles(new LinkedHashSet<>(List.of(Position.MINOR_ADMIN)))
            .memberAccount(false)
            .status(MemberStatus.INACTIVE)
            .passwordHash("$2a$10$existingHashValue")
            .createdAt(OffsetDateTime.now())
            .build();

        when(memberRepository.findById(accountId)).thenReturn(Optional.of(member));
        when(memberRepository.existsBySaccoIdAndStationIdIgnoreCaseAndPositionAndIdNot("SACCO-01", "ST-1", Position.MINOR_ADMIN, accountId)).thenReturn(false);
        when(memberRepository.save(any(Member.class))).thenAnswer(invocation -> invocation.getArgument(0));

        adminService.reinviteMinorAdmin(UUID.randomUUID(), accountId);

        org.assertj.core.api.Assertions.assertThat(member.getStatus()).isEqualTo(MemberStatus.INVITED);
        org.assertj.core.api.Assertions.assertThat(member.getPasswordHash()).isEqualTo("OTP_ONLY_LOGIN");
        verify(memberRepository).save(member);
    }

    @Test
    void resendMinorAdminInvitationOnlyWorksForPendingMinorAdmin() {
        UUID accountId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        Member member = Member.builder()
            .id(accountId)
            .saccoId("SACCO-01")
            .stationId("ST-1")
            .memberNo("MINOR001")
            .fullName("SACCOS Admin")
            .email("minor@example.com")
            .position(Position.MINOR_ADMIN)
            .staffRoles(new LinkedHashSet<>(List.of(Position.MINOR_ADMIN)))
            .memberAccount(false)
            .status(MemberStatus.INVITED)
            .createdAt(OffsetDateTime.now())
            .build();

        when(memberRepository.findById(accountId)).thenReturn(Optional.of(member));
        when(memberRepository.existsBySaccoIdAndStationIdIgnoreCaseAndPositionAndIdNot("SACCO-01", "ST-1", Position.MINOR_ADMIN, accountId)).thenReturn(false);

        adminService.resendMinorAdminInvitation(adminId, accountId);

        assertThat(issuedInvitationCount.get()).isEqualTo(1);
        assertThat(lastInvitedMember.get()).isEqualTo(member);
        assertThat(lastInvitedBy.get()).isEqualTo(adminId);
    }

    @Test
    void resendMinorAdminInvitationRejectsOccupiedSaccoStation() {
        UUID accountId = UUID.randomUUID();
        Member member = Member.builder()
            .id(accountId)
            .saccoId("SACCO-01")
            .stationId("ST-1")
            .memberNo("MINOR001")
            .fullName("SACCOS Admin")
            .email("minor@example.com")
            .position(Position.MINOR_ADMIN)
            .staffRoles(new LinkedHashSet<>(List.of(Position.MINOR_ADMIN)))
            .memberAccount(false)
            .status(MemberStatus.INVITED)
            .createdAt(OffsetDateTime.now())
            .build();

        when(memberRepository.findById(accountId)).thenReturn(Optional.of(member));
        when(memberRepository.existsBySaccoIdAndStationIdIgnoreCaseAndPositionAndIdNot("SACCO-01", "ST-1", Position.MINOR_ADMIN, accountId)).thenReturn(true);

        assertThatThrownBy(() -> adminService.resendMinorAdminInvitation(UUID.randomUUID(), accountId))
            .isInstanceOf(IllegalStateException.class)
            .hasMessage("Each SACCO station can only have one SACCOS Admin account. Update the existing one instead.");

        assertThat(issuedInvitationCount.get()).isZero();
    }

    @Test
    void revokeMinorAdminInvitationMarksAccountInactive() {
        UUID accountId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        Member member = Member.builder()
            .id(accountId)
            .saccoId("SACCO-01")
            .stationId("ST-1")
            .memberNo("MINOR001")
            .fullName("SACCOS Admin")
            .email("minor@example.com")
            .position(Position.MINOR_ADMIN)
            .staffRoles(new LinkedHashSet<>(List.of(Position.MINOR_ADMIN)))
            .memberAccount(false)
            .status(MemberStatus.INVITED)
            .createdAt(OffsetDateTime.now())
            .build();

        when(memberRepository.findById(accountId)).thenReturn(Optional.of(member));
        when(memberRepository.save(any(Member.class))).thenAnswer(invocation -> invocation.getArgument(0));

        adminService.revokeMinorAdminInvitation(adminId, accountId);

        assertThat(member.getStatus()).isEqualTo(MemberStatus.INACTIVE);
        assertThat(revokedInvitationCount.get()).isEqualTo(1);
        assertThat(lastRevokedMemberId.get()).isEqualTo(accountId);
        assertThat(lastRevokedBy.get()).isEqualTo(adminId);
        verify(memberRepository).save(member);
    }

    @Test
    void cancelStaffInvitationMarksAccountInactive() {
        UUID accountId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        Member member = Member.builder()
            .id(accountId)
            .saccoId("SACCO-01")
            .stationId("ST-1")
            .memberNo("STAFF-10002")
            .staffNo("10002")
            .fullName("Loan Officer")
            .email("loan.officer@example.com")
            .position(Position.LOAN_OFFICER)
            .staffRoles(new LinkedHashSet<>(List.of(Position.LOAN_OFFICER)))
            .memberAccount(false)
            .status(MemberStatus.INVITED)
            .passwordHash("OTP_ONLY_LOGIN")
            .createdAt(OffsetDateTime.now())
            .build();

        when(memberRepository.findById(accountId)).thenReturn(Optional.of(member));
        when(memberRepository.save(any(Member.class))).thenAnswer(invocation -> invocation.getArgument(0));

        adminService.cancelStaffInvitation("SACCO-01", "ST-1", adminId, Set.of(Position.ADMIN), accountId);

        assertThat(member.getStatus()).isEqualTo(MemberStatus.INACTIVE);
        assertThat(revokedInvitationCount.get()).isEqualTo(1);
        assertThat(lastRevokedMemberId.get()).isEqualTo(accountId);
        assertThat(lastRevokedBy.get()).isEqualTo(adminId);
        verify(memberRepository).save(member);
    }

    @Test
    void cancelStaffInvitationRejectsStaffOutsideStationScope() {
        UUID accountId = UUID.randomUUID();
        Member member = Member.builder()
            .id(accountId)
            .saccoId("SACCO-01")
            .stationId("ST-2")
            .memberNo("STAFF-10003")
            .staffNo("10003")
            .fullName("Board Member")
            .email("board@example.com")
            .position(Position.BOARD)
            .staffRoles(new LinkedHashSet<>(List.of(Position.BOARD)))
            .memberAccount(false)
            .status(MemberStatus.INVITED)
            .passwordHash("OTP_ONLY_LOGIN")
            .createdAt(OffsetDateTime.now())
            .build();

        when(memberRepository.findById(accountId)).thenReturn(Optional.of(member));

        assertThatThrownBy(() -> adminService.cancelStaffInvitation("SACCO-01", "ST-1", UUID.randomUUID(), Set.of(Position.MINOR_ADMIN), accountId))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("Staff member not found in this station.");

        assertThat(revokedInvitationCount.get()).isZero();
        verify(memberRepository, never()).save(any(Member.class));
    }

    @Test
    void deactivateMinorAdminOnlyWorksForActiveAccount() {
        UUID accountId = UUID.randomUUID();
        Member member = Member.builder()
            .id(accountId)
            .saccoId("SACCO-01")
            .stationId("ST-1")
            .memberNo("MINOR001")
            .fullName("SACCOS Admin")
            .email("minor@example.com")
            .position(Position.MINOR_ADMIN)
            .staffRoles(new LinkedHashSet<>(List.of(Position.MINOR_ADMIN)))
            .memberAccount(false)
            .status(MemberStatus.ACTIVE)
            .createdAt(OffsetDateTime.now())
            .build();

        when(memberRepository.findById(accountId)).thenReturn(Optional.of(member));
        when(memberRepository.save(any(Member.class))).thenAnswer(invocation -> invocation.getArgument(0));

        adminService.deactivateMinorAdmin(UUID.randomUUID(), accountId);

        assertThat(member.getStatus()).isEqualTo(MemberStatus.INACTIVE);
        verify(memberRepository).save(member);
    }

    @Test
    void reinviteMinorAdminRejectsActiveAccount() {
        UUID accountId = UUID.randomUUID();
        Member member = Member.builder()
            .id(accountId)
            .saccoId("SACCO-01")
            .stationId("ST-1")
            .memberNo("MINOR001")
            .fullName("SACCOS Admin")
            .email("minor@example.com")
            .position(Position.MINOR_ADMIN)
            .staffRoles(new LinkedHashSet<>(List.of(Position.MINOR_ADMIN)))
            .memberAccount(false)
            .status(MemberStatus.ACTIVE)
            .createdAt(OffsetDateTime.now())
            .build();

        when(memberRepository.findById(accountId)).thenReturn(Optional.of(member));

        assertThatThrownBy(() -> adminService.reinviteMinorAdmin(UUID.randomUUID(), accountId))
            .isInstanceOf(IllegalStateException.class)
            .hasMessage("That account is already active.");

        verify(memberRepository, never()).save(any(Member.class));
    }

    @Test
    void createUserForNonMinorAdminStaffAlsoIssuesInvitation() {
        UUID adminId = UUID.randomUUID();
        when(memberRepository.nextStaffNumberValue()).thenReturn(10002L);
        when(memberRepository.existsByEmailIgnoreCase("manager@example.com")).thenReturn(false);
        when(memberRepository.save(any(Member.class))).thenAnswer(invocation -> invocation.getArgument(0));

        adminService.createUser(
            "SACCO-01",
            null,
            adminId,
            Set.of(Position.ADMIN),
            "Mary Jane Manager",
            "manager@example.com",
            "255700000001",
            List.of(Position.MANAGER)
        );

        org.assertj.core.api.Assertions.assertThat(issuedInvitationCount.get()).isEqualTo(1);
        org.assertj.core.api.Assertions.assertThat(lastInvitedBy.get()).isEqualTo(adminId);
        org.assertj.core.api.Assertions.assertThat(lastInvitedMember.get()).isNotNull();
        org.assertj.core.api.Assertions.assertThat(lastInvitedMember.get().getStaffNo()).isEqualTo("10002");
        org.assertj.core.api.Assertions.assertThat(lastInvitedMember.get().getMemberNo()).isEqualTo("STAFF-10002");
        org.assertj.core.api.Assertions.assertThat(lastInvitedMember.get().getStatus()).isEqualTo(MemberStatus.INVITED);
        org.assertj.core.api.Assertions.assertThat(lastInvitedMember.get().getPasswordHash()).isEqualTo("OTP_ONLY_LOGIN");
        assertThat(lastInvitedMember.get().getFullName()).isEqualTo("MARY JANE MANAGER");
        assertThat(lastInvitedMember.get().getSignatureText()).isNull();
        assertThat(lastInvitedMember.get().getSignatureRegisteredAt()).isNull();
        var contactLocks = inOrder(memberRepository);
        contactLocks.verify(memberRepository).lockClientRegistrationIdentity("CLIENT_REGISTRATION_EMAIL/manager@example.com");
        contactLocks.verify(memberRepository).lockClientRegistrationIdentity("CLIENT_REGISTRATION_PHONE/255700000001");
        contactLocks.verify(memberRepository).existsByEmailIgnoreCase("manager@example.com");
        verify(memberAccessClaimRepository, never()).deleteAll(any());
        verify(memberAccessClaimRepository,never()).save(claimNamed(UserClaim.LOAN_RECORDING_APPROVE));
        verify(memberAccessClaimRepository).save(claimNamed(UserClaim.LOAN_DOCUMENTS_VIEW));
    }

    @Test
    void createUserSkipsGeneratedStaffNumberAlreadyInUse() {
        UUID adminId = UUID.randomUUID();
        when(memberRepository.nextStaffNumberValue()).thenReturn(10002L, 10003L);
        when(memberRepository.existsByStaffNoIgnoreCase("10002")).thenReturn(true);
        when(memberRepository.existsByEmailIgnoreCase("manager@example.com")).thenReturn(false);
        when(memberRepository.save(any(Member.class))).thenAnswer(invocation -> invocation.getArgument(0));

        adminService.createUser(
            "SACCO-01",
            null,
            adminId,
            Set.of(Position.ADMIN),
            "Mary Jane Manager",
            "manager@example.com",
            "255700000001",
            List.of(Position.MANAGER)
        );

        org.assertj.core.api.Assertions.assertThat(lastInvitedMember.get()).isNotNull();
        org.assertj.core.api.Assertions.assertThat(lastInvitedMember.get().getStaffNo()).isEqualTo("10003");
        org.assertj.core.api.Assertions.assertThat(lastInvitedMember.get().getMemberNo()).isEqualTo("STAFF-10003");
    }

    @Test
    void createUserRejectsExistingClientContactsWithoutIssuingStaffAccess() {
        when(memberRepository.existsByEmailIgnoreCase("client@example.com")).thenReturn(true);
        assertThatThrownBy(() -> adminService.createUser("SACCO-01","ST-1",UUID.randomUUID(),Set.of(Position.ADMIN),
            "Existing Client Member","client@example.com","255700000003",List.of(Position.MANAGER)))
            .isInstanceOf(IllegalStateException.class).hasMessage("That email address is already in use.");
        assertThat(issuedInvitationCount.get()).isZero();
        verify(memberRepository,never()).save(any(Member.class));
    }

    @Test
    void createUserRejectsMissingPhoneBeforeSaving() {
        assertThatThrownBy(() -> adminService.createUser(
            "SACCO-01",
            null,
            UUID.randomUUID(),
            Set.of(Position.ADMIN),
            "No Phone Staff",
            "no-phone@example.com",
            null,
            List.of(Position.MANAGER)
        ))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("staffRegistration.phoneInvalid");

        verify(memberRepository, never()).save(any(Member.class));
    }

    @Test
    void registerMinorAdminIssuesPasswordSetupInvitation() {
        UUID adminId = UUID.randomUUID();
        RegisteredSacco registeredSacco = RegisteredSacco.builder()
            .saccoId("SACCO-01")
            .saccoName("SACCO One")
            .active(true)
            .createdAt(OffsetDateTime.now())
            .updatedAt(OffsetDateTime.now())
            .build();
        SaccoStation station = SaccoStation.builder()
            .id(UUID.randomUUID())
            .saccoId("SACCO-01")
            .stationId("ST-1")
            .active(true)
            .createdAt(OffsetDateTime.now())
            .updatedAt(OffsetDateTime.now())
            .build();
        when(registeredSaccoRepository.findById("SACCO-01")).thenReturn(Optional.of(registeredSacco));
        when(saccoStationRepository.findBySaccoIdAndStationIdAndActiveTrue("SACCO-01", "ST-1")).thenReturn(Optional.of(station));
        when(memberRepository.existsBySaccoIdAndStationIdIgnoreCaseAndPosition("SACCO-01", "ST-1", Position.MINOR_ADMIN)).thenReturn(false);
        when(memberRepository.nextStaffNumberValue()).thenReturn(10001L);
        when(memberRepository.existsByEmailIgnoreCase("minor@example.com")).thenReturn(false);
        when(memberRepository.save(any(Member.class))).thenAnswer(invocation -> invocation.getArgument(0));

        adminService.registerMinorAdmin(
            adminId,
            "SACCO-01",
            "ST-1",
            "SACCOS Admin",
            "minor@example.com",
            "255712345678"
        );

        org.assertj.core.api.Assertions.assertThat(issuedInvitationCount.get()).isEqualTo(1);
        org.assertj.core.api.Assertions.assertThat(lastInvitedBy.get()).isEqualTo(adminId);
        org.assertj.core.api.Assertions.assertThat(lastInvitedMember.get()).isNotNull();
        org.assertj.core.api.Assertions.assertThat(lastInvitedMember.get().getStaffNo()).isEqualTo("10001");
        org.assertj.core.api.Assertions.assertThat(lastInvitedMember.get().getMemberNo()).isEqualTo("STAFF-10001");
        org.assertj.core.api.Assertions.assertThat(lastInvitedMember.get().getStationId()).isEqualTo("ST-1");
        org.assertj.core.api.Assertions.assertThat(lastInvitedMember.get().getStatus()).isEqualTo(MemberStatus.INVITED);
        org.assertj.core.api.Assertions.assertThat(lastInvitedMember.get().getPasswordHash()).isEqualTo("OTP_ONLY_LOGIN");
    }

    @Test
    void changeMinorAdminReleasesCurrentAdminAndInvitesReplacement() {
        UUID adminId = UUID.randomUUID();
        UUID currentAdminId = UUID.randomUUID();
        RegisteredSacco registeredSacco = RegisteredSacco.builder()
            .saccoId("SACCO-01")
            .saccoName("SACCO One")
            .active(true)
            .createdAt(OffsetDateTime.now())
            .updatedAt(OffsetDateTime.now())
            .build();
        SaccoStation station = SaccoStation.builder()
            .id(UUID.randomUUID())
            .saccoId("SACCO-01")
            .stationId("ST-1")
            .active(true)
            .createdAt(OffsetDateTime.now())
            .updatedAt(OffsetDateTime.now())
            .build();
        Member currentAdmin = Member.builder()
            .id(currentAdminId)
            .saccoId("SACCO-01")
            .stationId("ST-1")
            .memberNo("STAFF-10000")
            .staffNo("10000")
            .fullName("Current Admin")
            .email("current@example.com")
            .phone("255712345677")
            .position(Position.MINOR_ADMIN)
            .staffRoles(new LinkedHashSet<>(List.of(Position.MINOR_ADMIN)))
            .memberAccount(false)
            .staffAccessStatus(StaffAccessStatus.ACTIVE)
            .status(MemberStatus.ACTIVE)
            .createdAt(OffsetDateTime.now().minusDays(1))
            .build();

        when(registeredSaccoRepository.findById("SACCO-01")).thenReturn(Optional.of(registeredSacco));
        when(saccoStationRepository.findBySaccoIdAndStationIdAndActiveTrue("SACCO-01", "ST-1")).thenReturn(Optional.of(station));
        when(memberRepository.findBySaccoIdAndStationIdIgnoreCaseAndPosition("SACCO-01", "ST-1", Position.MINOR_ADMIN))
            .thenReturn(Optional.of(currentAdmin));
        when(memberRepository.existsBySaccoIdAndStationIdIgnoreCaseAndPosition("SACCO-01", "ST-1", Position.MINOR_ADMIN)).thenReturn(false);
        when(memberRepository.existsByEmailIgnoreCase("replacement@example.com")).thenReturn(false);
        when(memberRepository.existsByPhone("255712345678")).thenReturn(false);
        when(memberRepository.save(any(Member.class))).thenAnswer(invocation -> invocation.getArgument(0));

        Member replacement = adminService.changeMinorAdmin(
            adminId,
            "SACCO-01",
            "ST-1",
            "Replacement Admin",
            "replacement@example.com",
            "255712345678"
        );

        assertThat(currentAdmin.getStatus()).isEqualTo(MemberStatus.INACTIVE);
        assertThat(currentAdmin.getPosition()).isEqualTo(Position.MEMBER);
        assertThat(currentAdmin.getStaffRoles()).isEmpty();
        assertThat(currentAdmin.getStaffAccessStatus()).isEqualTo(StaffAccessStatus.NONE);
        assertThat(replacement.getStatus()).isEqualTo(MemberStatus.INVITED);
        assertThat(replacement.getStaffRolesResolved()).containsExactlyInAnyOrder(Position.MINOR_ADMIN,Position.ICT_MANAGER);
        assertThat(replacement.getStationId()).isEqualTo("ST-1");
        assertThat(replacement.getEmail()).isEqualTo("replacement@example.com");
        assertThat(issuedInvitationCount.get()).isEqualTo(1);
        assertThat(lastInvitedMember.get()).isEqualTo(replacement);
        assertThat(lastInvitedBy.get()).isEqualTo(adminId);
        assertThat(revokedInvitationCount.get()).isEqualTo(1);
        assertThat(lastRevokedMemberId.get()).isEqualTo(currentAdminId);
        verify(memberRepository).flush();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(ints = 6)
    void updateLoanProductPersistsCurrentConfiguration(Integer displayOrder) {
        UUID productId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        LoanProductSetting product = LoanProductSetting.builder()
            .id(productId)
            .saccoId("SACCO-01")
            .loanType(LoanType.DEVELOPMENT_LOAN)
            .productCode("DEV_LOAN")
            .productName("Development Loan")
            .displayOrder(4)
            .minimumAmount(new BigDecimal("100000.00"))
            .maximumAmount(new BigDecimal("1000000.00"))
            .guarantorsRequired(2)
            .insuranceRate(new BigDecimal("0.0150"))
            .interestRate(new BigDecimal("0.1000"))
            .interestMethod(InterestMethod.FLAT_RATE)
            .minRepaymentMonths(3)
            .maxRepaymentMonths(12)
            .allowApplicationWithActiveLoan(false)
            .managerReviewRequired(true)
            .committeeReviewRequired(false)
            .committeeMinimumVotes(0)
            .committeeApprovalThreshold(0)
            .productStatus(LoanProductStatus.ACTIVE)
            .active(true)
            .createdAt(OffsetDateTime.now().minusDays(2))
            .updatedAt(OffsetDateTime.now().minusDays(1))
            .build();
        when(loanProductSettingRepository.findById(productId)).thenReturn(Optional.of(product));
        when(loanProductSettingRepository.save(any(LoanProductSetting.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(loanProductSettingRepository.existsBySaccoIdAndProductCodeIgnoreCaseAndIdNot("SACCO-01", "DEV_GROWTH", productId)).thenReturn(false);
        stubActiveRoleDirectory("SACCO-01", List.of(
            Member.builder().id(UUID.randomUUID()).saccoId("SACCO-01").fullName("Workflow Approver")
                .position(Position.MANAGER).staffRoles(new LinkedHashSet<>(List.of(Position.MANAGER, Position.ACCOUNTANT)))
                .status(MemberStatus.ACTIVE).staffAccessStatus(StaffAccessStatus.ACTIVE).build(),
            Member.builder()
                .id(UUID.randomUUID())
                .saccoId("SACCO-01")
                .memberNo("DISB-1")
                .fullName("Disbursement Officer")
                .status(MemberStatus.ACTIVE)
                .position(Position.DISBURSEMENT_OFFICER)
                .staffRoles(new LinkedHashSet<>(List.of(Position.DISBURSEMENT_OFFICER)))
                .build()
        ));

        adminService.updateLoanProduct("SACCO-01",adminId,productId,"DEV_GROWTH","Growth Loan","Updated",displayOrder,
            new BigDecimal("250000.00"),new BigDecimal("2500000.00"),1,
            BigDecimal.ZERO,new BigDecimal("0.0200"),BigDecimal.ZERO,new BigDecimal("0.1200"),InterestMethod.REDUCING_BALANCE,
            6,24,true,true,false,true,LoanProductStatus.ACTIVE,null);

        verify(loanProductSettingRepository).save(product);
        assertThat(product.getProductCode()).isEqualTo("DEV_GROWTH");
        assertThat(product.getProductName()).isEqualTo("Growth Loan");
        assertThat(product.getDisplayOrder()).isEqualTo(displayOrder == null ? 4 : displayOrder);
    }

    @Test
    void updateLoanApplicationFeePersistsSaccoWideSetting() {
        UUID adminId = UUID.randomUUID();
        SaccoSettings settings = SaccoSettings.builder()
            .saccoId("SACCO-01")
            .applicationFee(new BigDecimal("15000.00"))
            .requiredGuarantors(3)
            .boardSize(3)
            .boardQuorum(2)
            .defaultLanguage("en")
            .createdAt(OffsetDateTime.now().minusDays(2))
            .updatedAt(OffsetDateTime.now().minusDays(1))
            .build();

        when(saccoSettingsRepository.findById("SACCO-01")).thenReturn(Optional.of(settings));
        when(saccoSettingsRepository.save(any(SaccoSettings.class))).thenAnswer(invocation -> invocation.getArgument(0));

        adminService.updateLoanApplicationFee("SACCO-01", adminId, new BigDecimal("22000.00"));

        verify(saccoSettingsRepository).save(settings);
        assertThat(settings.getApplicationFee()).isEqualByComparingTo("22000.00");
    }

}
