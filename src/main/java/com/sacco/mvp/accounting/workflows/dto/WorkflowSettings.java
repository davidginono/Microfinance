package com.sacco.mvp.accounting.workflows.dto;

import com.sacco.mvp.domain.Position;
import java.util.UUID;

public final class WorkflowSettings {
    private WorkflowSettings() {}

    public enum Area {
        OPENING, ACCOUNTS, YEAR_CLOSE, LOANS, PENALTIES, ADJUSTMENTS, FEE_RECOVERY, CLIENT_EXIT
    }

    public enum Operation {
        OPENING(Area.OPENING,"ACCOUNTING_OPENING_BALANCES_APPROVE","ACCOUNTING_OPENING_BALANCES_CONFIGURE"),
        ACCOUNT_CREATE(Area.ACCOUNTS,"ACCOUNTING_ACCOUNT_APPROVAL_APPROVE","ACCOUNTING_ACCOUNT_RULES_CONFIGURE"),
        ACCOUNT_UPDATE(Area.ACCOUNTS,"ACCOUNTING_ACCOUNT_APPROVAL_APPROVE","ACCOUNTING_ACCOUNT_RULES_CONFIGURE"),
        ACCOUNT_DEACTIVATE(Area.ACCOUNTS,"ACCOUNTING_ACCOUNT_APPROVAL_APPROVE","ACCOUNTING_ACCOUNT_RULES_CONFIGURE"),
        ACCOUNT_REACTIVATE(Area.ACCOUNTS,"ACCOUNTING_ACCOUNT_APPROVAL_APPROVE","ACCOUNTING_ACCOUNT_RULES_CONFIGURE"),
        YEAR_CLOSE(Area.YEAR_CLOSE,"FINANCIAL_YEARS_CLOSE","FINANCIAL_YEARS_CONFIGURE"),
        PROVISION(Area.ADJUSTMENTS,"LOAN_ADJUSTMENTS_APPROVE",null),
        WRITE_OFF(Area.ADJUSTMENTS,"LOAN_ADJUSTMENTS_APPROVE",null),
        WRITE_BACK(Area.ADJUSTMENTS,"LOAN_ADJUSTMENTS_APPROVE",null),
        DISBURSEMENT_REVERSAL(Area.ADJUSTMENTS,"LOAN_ADJUSTMENTS_APPROVE",null),
        FEE_RECOVERY(Area.FEE_RECOVERY,"LOAN_FEE_RECOVERY_APPROVE",null),
        CLIENT_EXIT(Area.CLIENT_EXIT,"CLIENT_EXIT_CONFIRM",null);

        public final Area area;
        public final String decisionClaim;
        public final String configureClaim;

        Operation(Area area,String decisionClaim,String configureClaim) {
            this.area=area;
            this.decisionClaim=decisionClaim;
            this.configureClaim=configureClaim;
        }

        public String viewClaims() {
            return switch(area) {
                case OPENING -> "ACCOUNTING_OPENING_BALANCES_VIEW";
                case ACCOUNTS -> "ACCOUNTING_ACCOUNT_APPROVAL_VIEW,ACCOUNTING_ACCOUNTS_VIEW";
                case ADJUSTMENTS -> "LOAN_ADJUSTMENTS_VIEW";
                case FEE_RECOVERY -> "LOAN_RECORDING_VIEW";
                case CLIENT_EXIT -> "CLIENT_ONBOARDING_VIEW";
                case YEAR_CLOSE -> "FINANCIAL_YEARS_VIEW";
                default -> throw new IllegalStateException("Unsupported approval operation");
            };
        }

        public boolean institutionWide() {return area==Area.ACCOUNTS || area==Area.YEAR_CLOSE;}
        public boolean permitsDirect() {return area==Area.OPENING || institutionWide();}
    }

    public enum Mode { DIRECT, STAFF, GROUP }
    public record Rule(long revision, boolean direct, UUID staff, String staffName, String group) {}
    public record Choice(UUID id,String name) {}
    public record Update(Operation operation,Integer year,long expected,int sourceRevision,Mode mode,
                         UUID staff,Position group,String reason) {}
}
