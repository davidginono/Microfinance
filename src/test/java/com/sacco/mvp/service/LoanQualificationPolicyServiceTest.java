package com.sacco.mvp.service;

import com.sacco.mvp.domain.GroupLoanModel;
import com.sacco.mvp.domain.SaccoSettings;
import com.sacco.mvp.domain.SaccoStationPolicy;
import com.sacco.mvp.repository.SaccoSettingsRepository;
import com.sacco.mvp.repository.SaccoStationPolicyRepository;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LoanQualificationPolicyServiceTest {
    private static final String INSTITUTION = "MF-01";
    private static final String BRANCH = "BR-01";
    private final SaccoSettingsRepository settings = mock(SaccoSettingsRepository.class);
    private final SaccoStationPolicyRepository policies = mock(SaccoStationPolicyRepository.class);
    private final LoanQualificationPolicyService service = new LoanQualificationPolicyService(settings, policies);

    @Test
    void groupLoanModelUsesTheBranchPolicyAndDefaultsToMemberLoansWithoutARecord() {
        when(policies.findGroupLoanModel(INSTITUTION, BRANCH)).thenReturn(Optional.of(GroupLoanModel.SHARED));

        assertThat(service.lockGroupLoanModel(INSTITUTION, BRANCH)).isEqualTo(GroupLoanModel.SHARED);
        verify(policies).lockPolicyForRecording(INSTITUTION, BRANCH);
        assertThat(service.groupLoanModel(INSTITUTION, "BR-02")).isEqualTo(GroupLoanModel.MEMBER);
    }

    @Test
    void groupQualificationKeepsBranchOverridesAndInstitutionFallbacks() {
        when(settings.findById(INSTITUTION)).thenReturn(Optional.of(SaccoSettings.builder()
            .saccoId(INSTITUTION).applicantMaxDefaultedLoans(2).guarantorMaxDefaultedLoans(3)
            .guarantorMaxGuaranteedLoanAmount(new BigDecimal("4.00")).guarantorWithActiveLoanAllowed(true).build()));
        when(policies.findBySaccoIdAndStationId(INSTITUTION, BRANCH)).thenReturn(Optional.of(SaccoStationPolicy.builder()
            .applicantMaxDefaultedLoans(0).guarantorWithActiveLoanAllowed(false).build()));

        assertThat(service.groupPolicy(INSTITUTION, BRANCH))
            .isEqualTo(new LoanQualificationPolicyService.GroupQualificationPolicy(null, 3, 4, false));
    }
}
