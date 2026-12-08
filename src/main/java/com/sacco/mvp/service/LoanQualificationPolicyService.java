package com.sacco.mvp.service;

import com.sacco.mvp.domain.GroupLoanModel;
import com.sacco.mvp.domain.SaccoSettings;
import com.sacco.mvp.domain.SaccoStationPolicy;
import com.sacco.mvp.repository.SaccoSettingsRepository;
import com.sacco.mvp.repository.SaccoStationPolicyRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

@Service
@RequiredArgsConstructor
public class LoanQualificationPolicyService {
    private final SaccoSettingsRepository saccoSettingsRepository;
    private final SaccoStationPolicyRepository saccoStationPolicyRepository;

    @Transactional(readOnly = true)
    public GroupLoanModel groupLoanModel(String institution, String branch) {
        return saccoStationPolicyRepository.findGroupLoanModel(institution, branch).orElse(GroupLoanModel.MEMBER);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public GroupLoanModel lockGroupLoanModel(String institution, String branch) {
        saccoStationPolicyRepository.lockPolicyForRecording(institution, branch);
        return groupLoanModel(institution, branch);
    }

    /** Resolve once for a group command; participant exposure is supplied by a bounded batch read. */
    public GroupQualificationPolicy groupPolicy(String saccoId,String stationId) {
        var settings=saccoSettingsRepository.findById(saccoId).orElse(null);
        if(settings==null)return new GroupQualificationPolicy(null,null,null);
        SaccoStationPolicy branchPolicy = stationId == null || stationId.isBlank() ? null
            : saccoStationPolicyRepository.findBySaccoIdAndStationId(saccoId, stationId).orElse(null);
        var applicantDefaults = firstNonNull(branchPolicy == null ? null : branchPolicy.getApplicantMaxDefaultedLoans(),
            settings.getApplicantMaxDefaultedLoans());
        var guarantorDefaults = firstNonNull(branchPolicy == null ? null : branchPolicy.getGuarantorMaxDefaultedLoans(),
            settings.getGuarantorMaxDefaultedLoans());
        var guaranteeLimit = firstNonNull(branchPolicy == null ? null : branchPolicy.getGuarantorMaxGuaranteedLoanAmount(),
            settings.getGuarantorMaxGuaranteedLoanAmount());
        var allowActiveLoans = firstNonNull(branchPolicy == null ? null : branchPolicy.getGuarantorWithActiveLoanAllowed(),
            settings.getGuarantorWithActiveLoanAllowed());
        return new GroupQualificationPolicy(positive(applicantDefaults), positive(guarantorDefaults),
            positiveGuaranteeCount(guaranteeLimit), !Boolean.FALSE.equals(allowActiveLoans));
    }

    public record GroupQualificationPolicy(Integer applicantDefaultLimit,Integer guarantorDefaultLimit,Integer guaranteeCountLimit,boolean guarantorActiveLoanAllowed) {
        public GroupQualificationPolicy(Integer applicantDefaultLimit,Integer guarantorDefaultLimit,Integer guaranteeCountLimit){this(applicantDefaultLimit,guarantorDefaultLimit,guaranteeCountLimit,true);}
    }

    private <T> T firstNonNull(T primary, T fallback) {
        return primary == null ? fallback : primary;
    }

    private Integer positive(Integer value) {
        return value == null || value <= 0 ? null : value;
    }

    private Integer positiveGuaranteeCount(BigDecimal value) {
        return value == null || value.compareTo(BigDecimal.ZERO) <= 0 ? null : value.intValue();
    }
}
