package com.sacco.mvp.service.dto;

import com.sacco.mvp.domain.LoanProductSetting;
import com.sacco.mvp.domain.EarlyPayoffInterest;
import com.sacco.mvp.domain.InterestAccrualMode;
import lombok.Data;

@Data
public class LoanProductRepaymentForm {
    private com.sacco.mvp.accounting.penalties.dto.Penalties.Setup penalty = new com.sacco.mvp.accounting.penalties.dto.Penalties.Setup();
    private boolean topUpSettingsPresent;
    private boolean topUpAllowed;
    private boolean topUpFeesEnabled;
    private boolean topUpApplicationFee;
    private boolean topUpInsuranceFee;
    private boolean topUpProcessingFee;
    private LoanProductSetting.TopUpPercentageBasis topUpPercentageBasis;
    private EarlyPayoffInterest earlyPayoffInterest;
    private Boolean monthlyMinimum;
    private com.sacco.mvp.domain.RepaymentFrequency openEndedFrequency;
    private InterestAccrualMode interestAccrualMode;
}
