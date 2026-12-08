package com.sacco.mvp.service;

import com.sacco.mvp.domain.LoanStatus;
import com.sacco.mvp.domain.RegisteredSacco;
import com.sacco.mvp.domain.SaccoStation;
import com.sacco.mvp.repository.AuditLogRepository;
import com.sacco.mvp.repository.LoanApplicationRepository;
import com.sacco.mvp.repository.MemberRepository;
import com.sacco.mvp.repository.OutboxEventRepository;
import com.sacco.mvp.repository.RegisteredSaccoRepository;
import com.sacco.mvp.repository.SaccoSettingsRepository;
import com.sacco.mvp.repository.SaccoStationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import jakarta.el.ELProcessor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PlatformAdminServiceTest {
    @Mock private RegisteredSaccoRepository registeredSaccoRepository;
    @Mock private SaccoStationRepository saccoStationRepository;
    @Mock private MemberRepository memberRepository;
    @Mock private LoanApplicationRepository loanApplicationRepository;
    @Mock private AuditLogRepository auditLogRepository;
    @Mock private OutboxEventRepository outboxEventRepository;
    @Mock private SaccoSettingsRepository saccoSettingsRepository;
    @Mock private SaccoLogoStorageService saccoLogoStorageService;

    private PlatformAdminService platformAdminService;

    @BeforeEach
    void setUp() {
        platformAdminService = new PlatformAdminService(
            registeredSaccoRepository,
            saccoStationRepository,
            memberRepository,
            loanApplicationRepository,
            auditLogRepository,
            outboxEventRepository,
            saccoSettingsRepository,
            saccoLogoStorageService
        );
    }

    @Test
    void saccoDetailExposesScopedCountsAndResolvesTemplateBindings() throws Exception {
        OffsetDateTime now = OffsetDateTime.now();
        RegisteredSacco sacco = RegisteredSacco.builder()
            .saccoId("SACCO-1")
            .saccoName("Example SACCO")
            .active(true)
            .createdAt(now)
            .updatedAt(now)
            .build();
        SaccoStation station = SaccoStation.builder()
            .id(UUID.randomUUID())
            .saccoId("SACCO-1")
            .stationId("ST-1")
            .active(true)
            .createdAt(now)
            .updatedAt(now)
            .build();

        when(registeredSaccoRepository.findById("SACCO-1")).thenReturn(Optional.of(sacco));
        when(saccoStationRepository.findBySaccoIdAndActiveTrueOrderByStationIdAsc("SACCO-1"))
            .thenReturn(List.of(station));
        when(memberRepository.countByStatusForScope("SACCO-1", "ST-1")).thenReturn(List.of());
        var portfolio = mock(LoanApplicationRepository.SaccoLoanStatsProjection.class);
        when(portfolio.getTotalDisbursedPrincipal()).thenReturn(new BigDecimal("1000.00"));
        when(portfolio.getActiveExposure()).thenReturn(new BigDecimal("750.00"));
        when(portfolio.getOverduePrincipal()).thenReturn(new BigDecimal("90.00"));
        when(loanApplicationRepository.summarizeLoansForScope("SACCO-1", "ST-1")).thenReturn(Optional.of(portfolio));
        when(loanApplicationRepository.countByStatusForScope("SACCO-1", "ST-1"))
            .thenReturn(List.of(
                statusCount(LoanStatus.DISBURSED, 5),
                statusCount(LoanStatus.MANAGER_REJECTED, 2),
                statusCount(LoanStatus.CREDIT_COMMITTEE_REJECTED, 4),
                statusCount(LoanStatus.PAID, 1),
                statusCount(LoanStatus.DEFAULTED, 6),
                statusCount(LoanStatus.READY_FOR_MANAGER, 3)
            ));
        when(saccoSettingsRepository.findById("SACCO-1")).thenReturn(Optional.empty());
        when(auditLogRepository.searchEventLogViewScoped(
            isNull(), isNull(), isNull(), eq("SACCO-1"), eq("ST-1"), any()))
            .thenReturn(new PageImpl<>(List.of()));

        PlatformAdminService.SaccoDetailView detail = platformAdminService.saccoDetail(" sacco-1 ", "ST-1");

        assertThat(detail.getSummary().getHealthStatus()).isEqualTo("Watch");
        assertThat(detail.getSummary().getDefaultPercent()).isEqualByComparingTo("9.00");
        assertThat(detail.getTotalLoanApplicationCount()).isEqualTo(21);
        assertThat(detail.getLoanStatusCounts())
            .extracting(
                PlatformAdminService.LoanStatusCount::getStatus,
                PlatformAdminService.LoanStatusCount::getStatusLabel,
                PlatformAdminService.LoanStatusCount::getCount
            )
            .containsExactly(
                tuple(LoanStatus.DISBURSED, "Disbursed", 5L),
                tuple(LoanStatus.REJECTED, "Rejected", 6L)
            );
        verify(loanApplicationRepository).countByStatusForScope("SACCO-1", "ST-1");

        // Jasper precompilation does not resolve EL properties. Exercise the actual
        // template bindings, including branches that are not visible on the overview.
        var el = new ELProcessor();
        el.defineBean("saccoDetail", detail);
        String template = Files.readString(Path.of("src/main/webapp/WEB-INF/jsp/admin/sacco-detail.jsp"));
        var bindings = Pattern.compile("saccoDetail(?:\\.[A-Za-z][A-Za-z0-9_]*)+").matcher(template);
        var expressions = new java.util.LinkedHashSet<String>();
        while (bindings.find()) expressions.add(bindings.group());
        assertThat(expressions).isNotEmpty();
        for (String expression : expressions) {
            org.assertj.core.api.Assertions.assertThatCode(() -> el.eval(expression))
                .as("Institution details binding %s", expression).doesNotThrowAnyException();
        }
    }

    private static LoanApplicationRepository.StatusCountProjection statusCount(LoanStatus status, long total) {
        return new LoanApplicationRepository.StatusCountProjection() {
            @Override
            public LoanStatus getStatus() {
                return status;
            }

            @Override
            public long getTotal() {
                return total;
            }
        };
    }
}
