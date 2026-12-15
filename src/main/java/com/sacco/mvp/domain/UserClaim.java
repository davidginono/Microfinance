package com.sacco.mvp.domain;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

public enum UserClaim {
    CLIENT_ONBOARDING_VIEW(AccessFeature.CLIENT_ONBOARDING, AccessAction.VIEW),
    CLIENT_ONBOARDING_CREATE(AccessFeature.CLIENT_ONBOARDING, AccessAction.CREATE),
    CLIENT_ONBOARDING_IMPORT(AccessFeature.CLIENT_ONBOARDING, AccessAction.IMPORT),
    CLIENT_ONBOARDING_UPDATE(AccessFeature.CLIENT_ONBOARDING, AccessAction.UPDATE),
    CLIENT_ONBOARDING_ASSIGN(AccessFeature.CLIENT_ONBOARDING, AccessAction.ASSIGN),
    CLIENT_ONBOARDING_REVIEW(AccessFeature.CLIENT_ONBOARDING, AccessAction.APPROVE),
    CLIENT_ONBOARDING_DOCUMENTS(AccessFeature.CLIENT_ONBOARDING, AccessAction.EXPORT),
    CLIENT_EXIT_REQUEST(AccessFeature.CLIENT_EXIT, AccessAction.INITIATE),
    CLIENT_EXIT_CONFIRM(AccessFeature.CLIENT_EXIT, AccessAction.APPROVE),
    FINANCIAL_YEARS_VIEW(AccessFeature.FINANCIAL_YEARS, AccessAction.VIEW),
    FINANCIAL_YEARS_CONFIGURE(AccessFeature.FINANCIAL_YEARS, AccessAction.CONFIGURE),
    FINANCIAL_YEARS_PREPARE(AccessFeature.FINANCIAL_YEARS, AccessAction.UPDATE),
    FINANCIAL_YEARS_CLOSE(AccessFeature.FINANCIAL_YEARS, AccessAction.APPROVE),
    FINANCIAL_YEARS_REOPEN(AccessFeature.FINANCIAL_YEARS, AccessAction.REVERSE),
    FIXED_ASSETS_VIEW(AccessFeature.FIXED_ASSETS, AccessAction.VIEW),
    FIXED_ASSETS_CREATE(AccessFeature.FIXED_ASSETS, AccessAction.CREATE),
    FIXED_ASSETS_POST(AccessFeature.FIXED_ASSETS, AccessAction.POST),
    FIXED_ASSETS_REVERSE(AccessFeature.FIXED_ASSETS, AccessAction.REVERSE),
    INSTITUTION_RECOVERY_VIEW(AccessFeature.INSTITUTION_RECOVERY, AccessAction.VIEW),
    INSTITUTION_RECOVERY_BACKUP(AccessFeature.INSTITUTION_RECOVERY, AccessAction.CREATE),
    INSTITUTION_RECOVERY_RESTORE(AccessFeature.INSTITUTION_RECOVERY, AccessAction.IMPORT),
    CREDIT_CONTROLS_VIEW(AccessFeature.CREDIT_CONTROLS, AccessAction.VIEW),
    CREDIT_CONTROLS_CONFIGURE(AccessFeature.CREDIT_CONTROLS, AccessAction.CONFIGURE),
    GUARANTOR_CAPACITY_VIEW(AccessFeature.GUARANTOR_CAPACITY, AccessAction.VIEW),
    GUARANTOR_CAPACITY_CREATE(AccessFeature.GUARANTOR_CAPACITY, AccessAction.CREATE),
    COLLATERAL_VIEW(AccessFeature.COLLATERAL, AccessAction.VIEW),
    COLLATERAL_CREATE(AccessFeature.COLLATERAL, AccessAction.CREATE),
    COLLATERAL_UPDATE(AccessFeature.COLLATERAL, AccessAction.UPDATE),
    COLLATERAL_RELEASE(AccessFeature.COLLATERAL, AccessAction.APPROVE),
    COLLATERAL_RECOVERY(AccessFeature.COLLATERAL, AccessAction.INITIATE),
    COLLECTIONS_VIEW(AccessFeature.COLLECTIONS, AccessAction.VIEW),
    COLLECTIONS_CREATE(AccessFeature.COLLECTIONS, AccessAction.CREATE),
    COLLECTIONS_UPDATE(AccessFeature.COLLECTIONS, AccessAction.UPDATE),
    GROUP_COVERAGE_VIEW(AccessFeature.GROUP_COVERAGE, AccessAction.VIEW),
    GROUP_COVERAGE_CREATE(AccessFeature.GROUP_COVERAGE, AccessAction.CREATE),
    GROUP_COVERAGE_UPDATE(AccessFeature.GROUP_COVERAGE, AccessAction.UPDATE),
    GROUP_COVERAGE_CONFIGURE(AccessFeature.GROUP_COVERAGE, AccessAction.CONFIGURE),
    GROUP_COVERAGE_LINK(AccessFeature.GROUP_COVERAGE, AccessAction.POST),
    GROUP_COVERAGE_REVERSE(AccessFeature.GROUP_COVERAGE, AccessAction.REVERSE),
    GROUP_COVERAGE_EXPORT(AccessFeature.GROUP_COVERAGE, AccessAction.EXPORT),
    GROUP_COVERAGE_OWN_VIEW(AccessFeature.GROUP_COVERAGE_OWN, AccessAction.VIEW),
    GROUP_COVERAGE_OWN_RESPOND(AccessFeature.GROUP_COVERAGE_OWN, AccessAction.UPDATE),
    GROUP_COVERAGE_OWN_EXPORT(AccessFeature.GROUP_COVERAGE_OWN, AccessAction.EXPORT),
    GROUP_AUTHORITY_VIEW(AccessFeature.GROUP_AUTHORITY, AccessAction.VIEW),
    GROUP_AUTHORITY_CREATE(AccessFeature.GROUP_AUTHORITY, AccessAction.CREATE),
    GROUP_AUTHORITY_UPDATE(AccessFeature.GROUP_AUTHORITY, AccessAction.UPDATE),
    GROUP_LENDING_VIEW(AccessFeature.GROUP_LENDING, AccessAction.VIEW),
    GROUP_LENDING_CREATE(AccessFeature.GROUP_LENDING, AccessAction.CREATE),
    GROUP_LENDING_UPDATE(AccessFeature.GROUP_LENDING, AccessAction.UPDATE),
    GROUP_LENDING_CONFIGURE(AccessFeature.GROUP_LENDING, AccessAction.CONFIGURE),
    GROUP_LENDING_POST(AccessFeature.GROUP_LENDING, AccessAction.POST),
    GROUP_LENDING_REVERSE(AccessFeature.GROUP_LENDING, AccessAction.REVERSE),
    GROUP_LENDING_EXPORT(AccessFeature.GROUP_LENDING, AccessAction.EXPORT),
    GROUP_LENDING_EXECUTE(AccessFeature.GROUP_LENDING, AccessAction.APPROVE),
    PAYROLL_DEDUCTIONS_VIEW(AccessFeature.PAYROLL_DEDUCTIONS, AccessAction.VIEW),
    PAYROLL_DEDUCTIONS_CREATE(AccessFeature.PAYROLL_DEDUCTIONS, AccessAction.CREATE),
    PAYROLL_DEDUCTIONS_UPDATE(AccessFeature.PAYROLL_DEDUCTIONS, AccessAction.UPDATE),
    PAYROLL_DEDUCTIONS_EXPORT(AccessFeature.PAYROLL_DEDUCTIONS, AccessAction.EXPORT),
    PAYROLL_DEDUCTIONS_IMPORT(AccessFeature.PAYROLL_DEDUCTIONS, AccessAction.IMPORT),
    PAYROLL_DEDUCTIONS_POST(AccessFeature.PAYROLL_DEDUCTIONS, AccessAction.POST),
    VOUCHER_WORKSPACE_VIEW(AccessFeature.VOUCHER_WORKSPACE, AccessAction.VIEW),
    VOUCHER_WORKSPACE_CREATE(AccessFeature.VOUCHER_WORKSPACE, AccessAction.CREATE),
    VOUCHER_WORKSPACE_UPDATE(AccessFeature.VOUCHER_WORKSPACE, AccessAction.UPDATE),
    VOUCHER_WORKSPACE_VALIDATE(AccessFeature.VOUCHER_WORKSPACE, AccessAction.VALIDATE),
    VOUCHER_WORKSPACE_POST(AccessFeature.VOUCHER_WORKSPACE, AccessAction.POST),
    VOUCHER_APPROVAL_INITIATE(AccessFeature.VOUCHER_APPROVAL, AccessAction.INITIATE),
    VOUCHER_APPROVAL_WITHDRAW(AccessFeature.VOUCHER_APPROVAL, AccessAction.WITHDRAW),
    VOUCHER_APPROVAL_HOLD(AccessFeature.VOUCHER_APPROVAL, AccessAction.HOLD),
    VOUCHER_APPROVAL_APPROVE(AccessFeature.VOUCHER_APPROVAL, AccessAction.APPROVE),
    VOUCHER_APPROVAL_REJECT(AccessFeature.VOUCHER_APPROVAL, AccessAction.REJECT),
    VOUCHER_APPROVAL_FORCE(AccessFeature.VOUCHER_APPROVAL, AccessAction.FORCE_APPROVE),
    VOUCHER_APPROVAL_ESCALATED_APPROVE(AccessFeature.VOUCHER_APPROVAL, AccessAction.ESCALATED_APPROVE),
    VOUCHER_RULE_VIEW(AccessFeature.VOUCHER_RULES, AccessAction.VIEW),
    VOUCHER_RULE_CONFIGURE(AccessFeature.VOUCHER_RULES, AccessAction.CONFIGURE),
    VOUCHER_DOCUMENT_VIEW(AccessFeature.VOUCHER_DOCUMENTS, AccessAction.VIEW),
    VOUCHER_DOCUMENT_CREATE(AccessFeature.VOUCHER_DOCUMENTS, AccessAction.CREATE),
    STATEMENT_DESIGN(AccessFeature.FINANCIAL_STATEMENTS, AccessAction.CREATE),
    STATEMENT_APPROVE(AccessFeature.FINANCIAL_STATEMENTS, AccessAction.APPROVE),
    STATEMENT_VIEW(AccessFeature.FINANCIAL_STATEMENTS, AccessAction.VIEW),
    STATEMENT_EXPORT(AccessFeature.FINANCIAL_STATEMENTS, AccessAction.EXPORT),
    STATEMENT_FINALIZE(AccessFeature.FINANCIAL_STATEMENTS, AccessAction.CONFIGURE),
    REGULATORY_SUBMISSION_CREATE(AccessFeature.REGULATORY_STATEMENTS, AccessAction.CREATE),
    REGULATORY_SUBMISSION_APPROVE(AccessFeature.REGULATORY_STATEMENTS, AccessAction.APPROVE),
    REGULATORY_SUBMISSION_VIEW(AccessFeature.REGULATORY_STATEMENTS, AccessAction.VIEW),
    ACCESS_MATRIX_VIEW(AccessFeature.ACCESS_MATRIX, AccessAction.VIEW),
    ACCESS_MATRIX_UPDATE(AccessFeature.ACCESS_MATRIX, AccessAction.UPDATE),

    USER_ACCESS_VIEW(AccessFeature.USER_ACCESS, AccessAction.VIEW),
    USER_ACCESS_CREATE(AccessFeature.USER_ACCESS, AccessAction.CREATE),
    USER_ACCESS_UPDATE(AccessFeature.USER_ACCESS, AccessAction.UPDATE),
    USER_ACCESS_DELETE(AccessFeature.USER_ACCESS, AccessAction.DELETE),

    BRANCHES_CREATE(AccessFeature.BRANCHES, AccessAction.CREATE),
    BRANCHES_VIEW(AccessFeature.BRANCHES, AccessAction.VIEW),
    BRANCHES_UPDATE(AccessFeature.BRANCHES, AccessAction.UPDATE),
    STAFF_BRANCH_ASSIGN(AccessFeature.BRANCHES, AccessAction.ASSIGN),
    INSTITUTION_BRANCH_ADMIN(AccessFeature.BRANCHES, AccessAction.CONFIGURE),
    OTHER_OFFICER_PORTFOLIOS_VIEW(AccessFeature.OTHER_OFFICER_PORTFOLIOS, AccessAction.VIEW),
    OTHER_BRANCHES_VIEW(AccessFeature.BRANCH_OVERSIGHT, AccessAction.VIEW),
    ADMIN_DASHBOARD_VIEW(AccessFeature.ADMIN_DASHBOARD, AccessAction.VIEW),

    SACCO_REGISTRY_VIEW(AccessFeature.SACCO_REGISTRY, AccessAction.VIEW),
    SACCO_REGISTRY_CREATE(AccessFeature.SACCO_REGISTRY, AccessAction.CREATE),
    SACCO_REGISTRY_UPDATE(AccessFeature.SACCO_REGISTRY, AccessAction.UPDATE),
    SACCO_REGISTRY_DELETE(AccessFeature.SACCO_REGISTRY, AccessAction.DELETE),

    PLATFORM_SETTINGS_VIEW(AccessFeature.PLATFORM_SETTINGS, AccessAction.VIEW),
    PLATFORM_SETTINGS_UPDATE(AccessFeature.PLATFORM_SETTINGS, AccessAction.UPDATE),

    WORKSPACE_SETTINGS_VIEW(AccessFeature.WORKSPACE_SETTINGS, AccessAction.VIEW),
    WORKSPACE_SETTINGS_UPDATE(AccessFeature.WORKSPACE_SETTINGS, AccessAction.UPDATE),
    WORKSPACE_SETTINGS_CONFIGURE(AccessFeature.WORKSPACE_SETTINGS, AccessAction.CONFIGURE),

    LOAN_PRODUCTS_VIEW(AccessFeature.LOAN_PRODUCTS, AccessAction.VIEW),
    LOAN_PRODUCTS_CREATE(AccessFeature.LOAN_PRODUCTS, AccessAction.CREATE),
    LOAN_PRODUCTS_UPDATE(AccessFeature.LOAN_PRODUCTS, AccessAction.UPDATE),
    LOAN_PRODUCTS_CONFIGURE(AccessFeature.LOAN_PRODUCTS, AccessAction.CONFIGURE),
    LOAN_PRODUCTS_DELETE(AccessFeature.LOAN_PRODUCTS, AccessAction.DELETE),

    APPROVAL_WORKFLOWS_VIEW(AccessFeature.APPROVAL_WORKFLOWS, AccessAction.VIEW),
    APPROVAL_WORKFLOWS_CONFIGURE(AccessFeature.APPROVAL_WORKFLOWS, AccessAction.CONFIGURE),
    APPROVAL_FLOW_VIEW(AccessFeature.APPROVAL_FLOW, AccessAction.VIEW),
    APPROVAL_FLOW_CONFIGURE(AccessFeature.APPROVAL_FLOW, AccessAction.CONFIGURE),

    SMS_USAGE_VIEW(AccessFeature.SMS_USAGE, AccessAction.VIEW),
    SMS_USAGE_ADD(AccessFeature.SMS_USAGE, AccessAction.ADD),
    SMS_USAGE_CONFIGURE(AccessFeature.SMS_USAGE, AccessAction.CONFIGURE),

    OUTBOX_VIEW(AccessFeature.OUTBOX, AccessAction.VIEW),
    OUTBOX_UPDATE(AccessFeature.OUTBOX, AccessAction.UPDATE),

    MEMBER_SETTINGS_VIEW(AccessFeature.MEMBER_SETTINGS, AccessAction.VIEW),
    MEMBER_SETTINGS_UPDATE(AccessFeature.MEMBER_SETTINGS, AccessAction.UPDATE),

    PAYMENT_DETAILS_VIEW(AccessFeature.PAYMENT_DETAILS, AccessAction.VIEW),
    PAYMENT_DETAILS_UPDATE(AccessFeature.PAYMENT_DETAILS, AccessAction.UPDATE),

    LOAN_REPAYMENTS_VIEW(AccessFeature.LOAN_REPAYMENTS, AccessAction.VIEW),
    LOAN_INTEREST_WAIVE(AccessFeature.LOAN_INTEREST_WAIVERS, AccessAction.CREATE),
    LOAN_INTEREST_TERMS_UPDATE(AccessFeature.LOAN_INTEREST_TERMS, AccessAction.UPDATE),
    LOAN_RECORDING_VIEW(AccessFeature.LOAN_RECORDING, AccessAction.VIEW),
    LOAN_RECORDING_APPROVE(AccessFeature.LOAN_RECORDING, AccessAction.APPROVE),
    LOAN_RECORDING_VERIFY(AccessFeature.LOAN_RECORDING, AccessAction.VERIFY),
    LOAN_RECORDING_REJECT(AccessFeature.LOAN_RECORDING, AccessAction.REJECT),
    LOAN_RECORDING_CREATE(AccessFeature.LOAN_RECORDING, AccessAction.CREATE),
    LOAN_RECORDING_CANCEL(AccessFeature.LOAN_RECORDING, AccessAction.CANCEL),
    LOAN_RECORDING_POST(AccessFeature.LOAN_RECORDING, AccessAction.ADD),
    LOAN_RECORDING_REVERSE(AccessFeature.LOAN_RECORDING, AccessAction.REVERSE),
    LOAN_RECORDING_EXPORT(AccessFeature.LOAN_RECORDING, AccessAction.EXPORT),
    LOAN_CHARGES_CUSTOM(AccessFeature.LOAN_RECORDING, AccessAction.CONFIGURE),
    LOAN_PENALTIES_VIEW(AccessFeature.LOAN_PENALTIES, AccessAction.VIEW),
    LOAN_PENALTIES_CONFIGURE(AccessFeature.LOAN_PENALTIES, AccessAction.CONFIGURE),
    LOAN_PENALTIES_CREATE(AccessFeature.LOAN_PENALTIES, AccessAction.CREATE),
    LOAN_PENALTIES_VERIFY(AccessFeature.LOAN_PENALTIES, AccessAction.VERIFY),
    LOAN_PENALTIES_STOP(AccessFeature.LOAN_PENALTIES, AccessAction.HOLD),
    LOAN_PENALTIES_RESUME(AccessFeature.LOAN_PENALTIES, AccessAction.INITIATE),
    LOAN_PENALTIES_RESUME_VERIFY(AccessFeature.LOAN_PENALTIES, AccessAction.APPROVE),
    LOAN_PENALTIES_REVERSE(AccessFeature.LOAN_PENALTIES, AccessAction.REVERSE),
    LOAN_FEE_RECOVERY_SUBMIT(AccessFeature.LOAN_FEE_RECOVERY, AccessAction.CREATE),
    LOAN_FEE_RECOVERY_APPROVE(AccessFeature.LOAN_FEE_RECOVERY, AccessAction.APPROVE),
    LOAN_ADJUSTMENTS_VIEW(AccessFeature.LOAN_ADJUSTMENTS, AccessAction.VIEW),
    LOAN_ADJUSTMENTS_CREATE(AccessFeature.LOAN_ADJUSTMENTS, AccessAction.CREATE),
    LOAN_ADJUSTMENTS_APPROVE(AccessFeature.LOAN_ADJUSTMENTS, AccessAction.APPROVE),
    LOAN_ADJUSTMENTS_EXPORT(AccessFeature.LOAN_ADJUSTMENTS, AccessAction.EXPORT),
    LOAN_REPAYMENTS_CREATE(AccessFeature.LOAN_REPAYMENTS, AccessAction.CREATE),
    LOAN_REPAYMENTS_REVERSE(AccessFeature.LOAN_REPAYMENTS, AccessAction.REVERSE),

    ACCOUNTING_ACCOUNTS_VIEW(AccessFeature.ACCOUNTING_ACCOUNTS, AccessAction.VIEW),
    ACCOUNTING_ACCOUNTS_CREATE(AccessFeature.ACCOUNTING_ACCOUNTS, AccessAction.CREATE),
    ACCOUNTING_ACCOUNTS_UPDATE(AccessFeature.ACCOUNTING_ACCOUNTS, AccessAction.UPDATE),
    ACCOUNTING_ACCOUNT_APPROVAL_VIEW(AccessFeature.ACCOUNTING_ACCOUNT_APPROVAL, AccessAction.VIEW),
    ACCOUNTING_ACCOUNT_APPROVAL_APPROVE(AccessFeature.ACCOUNTING_ACCOUNT_APPROVAL, AccessAction.APPROVE),
    ACCOUNTING_ACCOUNT_APPROVAL_REJECT(AccessFeature.ACCOUNTING_ACCOUNT_APPROVAL, AccessAction.REJECT),
    ACCOUNTING_ACCOUNT_RULES_VIEW(AccessFeature.ACCOUNTING_ACCOUNT_RULES, AccessAction.VIEW),
    ACCOUNTING_ACCOUNT_RULES_CONFIGURE(AccessFeature.ACCOUNTING_ACCOUNT_RULES, AccessAction.CONFIGURE),
    ACCOUNTING_JOURNALS_VIEW(AccessFeature.ACCOUNTING_JOURNALS, AccessAction.VIEW),
    ACCOUNTING_JOURNALS_CREATE(AccessFeature.ACCOUNTING_JOURNALS, AccessAction.CREATE),
    ACCOUNTING_JOURNALS_APPROVE(AccessFeature.ACCOUNTING_JOURNALS, AccessAction.APPROVE),
    ACCOUNTING_JOURNALS_REVERSE(AccessFeature.ACCOUNTING_JOURNALS, AccessAction.REVERSE),
    ACCOUNTING_OPENING_BALANCES_VIEW(AccessFeature.ACCOUNTING_OPENING_BALANCES, AccessAction.VIEW),
    ACCOUNTING_OPENING_BALANCES_CREATE(AccessFeature.ACCOUNTING_OPENING_BALANCES, AccessAction.CREATE),
    ACCOUNTING_OPENING_BALANCES_APPROVE(AccessFeature.ACCOUNTING_OPENING_BALANCES, AccessAction.APPROVE),
    ACCOUNTING_OPENING_BALANCES_CONFIGURE(AccessFeature.ACCOUNTING_OPENING_BALANCES, AccessAction.CONFIGURE),
    BRANCH_MIGRATION_CREATE(AccessFeature.BRANCH_MIGRATION, AccessAction.CREATE),
    BRANCH_MIGRATION_APPROVE(AccessFeature.BRANCH_MIGRATION, AccessAction.APPROVE),
    ACCOUNTING_OPENINGS_CREATE(AccessFeature.ACCOUNTING_OPENINGS, AccessAction.CREATE),
    ACCOUNTING_OPENINGS_APPROVE(AccessFeature.ACCOUNTING_OPENINGS, AccessAction.APPROVE),
    ACCOUNTING_PERIODS_CREATE(AccessFeature.ACCOUNTING_PERIODS, AccessAction.CREATE),
    ACCOUNTING_POLICIES_VIEW(AccessFeature.ACCOUNTING_POLICIES, AccessAction.VIEW),
    ACCOUNTING_POLICIES_CREATE(AccessFeature.ACCOUNTING_POLICIES, AccessAction.CREATE),
    ACCOUNTING_POLICIES_APPROVE(AccessFeature.ACCOUNTING_POLICIES, AccessAction.APPROVE),
    ACCOUNTING_BUSINESS_VIEW(AccessFeature.ACCOUNTING_BUSINESS, AccessAction.VIEW),
    ACCOUNTING_BUSINESS_CREATE(AccessFeature.ACCOUNTING_BUSINESS, AccessAction.CREATE),
    ACCOUNTING_BUSINESS_APPROVE(AccessFeature.ACCOUNTING_BUSINESS, AccessAction.APPROVE),
    ACCOUNTING_BUSINESS_REVERSE(AccessFeature.ACCOUNTING_BUSINESS, AccessAction.REVERSE),

    MEMBER_LOANS_VIEW(AccessFeature.MEMBER_LOANS, AccessAction.VIEW),
    MEMBER_LOANS_CREATE(AccessFeature.MEMBER_LOANS, AccessAction.CREATE),
    MEMBER_LOANS_UPDATE(AccessFeature.MEMBER_LOANS, AccessAction.UPDATE),
    MEMBER_LOANS_ASSIGN(AccessFeature.MEMBER_LOANS, AccessAction.ASSIGN),
    MEMBER_LOANS_DELETE(AccessFeature.MEMBER_LOANS, AccessAction.DELETE),

    GUARANTOR_REQUESTS_VIEW(AccessFeature.GUARANTOR_REQUESTS, AccessAction.VIEW),
    GUARANTOR_REQUESTS_UPDATE(AccessFeature.GUARANTOR_REQUESTS, AccessAction.UPDATE),
    GUARANTOR_REQUESTS_APPROVE(AccessFeature.GUARANTOR_REQUESTS, AccessAction.APPROVE),
    GUARANTOR_REQUESTS_REJECT(AccessFeature.GUARANTOR_REQUESTS, AccessAction.REJECT),

    LOAN_DOCUMENTS_VIEW(AccessFeature.LOAN_DOCUMENTS, AccessAction.VIEW),
    LOAN_DOCUMENTS_CREATE(AccessFeature.LOAN_DOCUMENTS, AccessAction.CREATE),
    LOAN_DOCUMENTS_EXPORT(AccessFeature.LOAN_DOCUMENTS, AccessAction.EXPORT),

    STAFF_ANALYTICS_VIEW(AccessFeature.STAFF_ANALYTICS, AccessAction.VIEW),
    STAFF_ANALYTICS_EXPORT(AccessFeature.STAFF_ANALYTICS, AccessAction.EXPORT),

    LOAN_OFFICER_QUEUE_VIEW(AccessFeature.LOAN_OFFICER_QUEUE, AccessAction.VIEW),
    LOAN_OFFICER_QUEUE_ASSIGN(AccessFeature.LOAN_OFFICER_QUEUE, AccessAction.ASSIGN),
    LOAN_OFFICER_QUEUE_APPROVE(AccessFeature.LOAN_OFFICER_QUEUE, AccessAction.APPROVE),
    LOAN_OFFICER_QUEUE_REJECT(AccessFeature.LOAN_OFFICER_QUEUE, AccessAction.REJECT),
    LOAN_OFFICER_QUEUE_EXPORT(AccessFeature.LOAN_OFFICER_QUEUE, AccessAction.EXPORT),

    MANAGER_QUEUE_VIEW(AccessFeature.MANAGER_QUEUE, AccessAction.VIEW),
    MANAGER_QUEUE_APPROVE(AccessFeature.MANAGER_QUEUE, AccessAction.APPROVE),
    MANAGER_QUEUE_REJECT(AccessFeature.MANAGER_QUEUE, AccessAction.REJECT),
    MANAGER_QUEUE_EXPORT(AccessFeature.MANAGER_QUEUE, AccessAction.EXPORT),

    ACCOUNTANT_QUEUE_VIEW(AccessFeature.ACCOUNTANT_QUEUE, AccessAction.VIEW),
    ACCOUNTANT_QUEUE_APPROVE(AccessFeature.ACCOUNTANT_QUEUE, AccessAction.APPROVE),
    ACCOUNTANT_QUEUE_REJECT(AccessFeature.ACCOUNTANT_QUEUE, AccessAction.REJECT),
    ACCOUNTANT_QUEUE_EXPORT(AccessFeature.ACCOUNTANT_QUEUE, AccessAction.EXPORT),

    BOARD_QUEUE_VIEW(AccessFeature.BOARD_QUEUE, AccessAction.VIEW),
    BOARD_QUEUE_APPROVE(AccessFeature.BOARD_QUEUE, AccessAction.APPROVE),
    BOARD_QUEUE_REJECT(AccessFeature.BOARD_QUEUE, AccessAction.REJECT),
    BOARD_QUEUE_EXPORT(AccessFeature.BOARD_QUEUE, AccessAction.EXPORT),

    CHAIRPERSON_QUEUE_VIEW(AccessFeature.CHAIRPERSON_QUEUE, AccessAction.VIEW),
    CHAIRPERSON_QUEUE_APPROVE(AccessFeature.CHAIRPERSON_QUEUE, AccessAction.APPROVE),
    CHAIRPERSON_QUEUE_REJECT(AccessFeature.CHAIRPERSON_QUEUE, AccessAction.REJECT),
    CHAIRPERSON_QUEUE_EXPORT(AccessFeature.CHAIRPERSON_QUEUE, AccessAction.EXPORT),

    PROCESSED_LOANS_VIEW(AccessFeature.PROCESSED_LOANS, AccessAction.VIEW),
    SACCO_CONFIGURATIONS_VIEW(AccessFeature.SACCO_CONFIGURATIONS, AccessAction.VIEW),

    CREDIT_COMMITTEE_QUEUE_VIEW(AccessFeature.CREDIT_COMMITTEE_QUEUE, AccessAction.VIEW),
    CREDIT_COMMITTEE_QUEUE_APPROVE(AccessFeature.CREDIT_COMMITTEE_QUEUE, AccessAction.APPROVE),
    CREDIT_COMMITTEE_QUEUE_REJECT(AccessFeature.CREDIT_COMMITTEE_QUEUE, AccessAction.REJECT),
    CREDIT_COMMITTEE_QUEUE_EXPORT(AccessFeature.CREDIT_COMMITTEE_QUEUE, AccessAction.EXPORT),

    DISBURSEMENT_QUEUE_VIEW(AccessFeature.DISBURSEMENT_QUEUE, AccessAction.VIEW),
    DISBURSEMENT_QUEUE_EXPORT(AccessFeature.DISBURSEMENT_QUEUE, AccessAction.EXPORT),
    DISBURSEMENT_QUEUE_DISBURSE(AccessFeature.DISBURSEMENT_QUEUE, AccessAction.DISBURSE),

    LOAN_REPORTS_VIEW(AccessFeature.LOAN_REPORTS, AccessAction.VIEW),

    NOTIFICATIONS_VIEW(AccessFeature.NOTIFICATIONS, AccessAction.VIEW),
    NOTIFICATIONS_UPDATE(AccessFeature.NOTIFICATIONS, AccessAction.UPDATE),

    SUPPORT_VIEW(AccessFeature.SUPPORT, AccessAction.VIEW),
    SUPPORT_CREATE(AccessFeature.SUPPORT, AccessAction.CREATE),
    SUPPORT_UPDATE(AccessFeature.SUPPORT, AccessAction.UPDATE),
    REPORT_TEMPLATE_DESIGN(AccessFeature.REPORT_BUILDER, AccessAction.CREATE),
    REPORT_TEMPLATE_PUBLISH(AccessFeature.REPORT_BUILDER, AccessAction.APPROVE),
    REPORT_RUN(AccessFeature.REPORT_BUILDER, AccessAction.VIEW),
    REPORT_EXPORT(AccessFeature.REPORT_BUILDER, AccessAction.EXPORT),
    REPORT_TEMPLATE_SHARE(AccessFeature.REPORT_BUILDER, AccessAction.ASSIGN),
    ACCOUNTING_CASH_FLOW_CREATE(AccessFeature.ACCOUNTING_CASH_FLOW, AccessAction.CREATE),
    ACCOUNTING_CASH_FLOW_APPROVE(AccessFeature.ACCOUNTING_CASH_FLOW, AccessAction.APPROVE),
    DAILY_COLLECTIONS_VIEW(AccessFeature.DAILY_COLLECTIONS, AccessAction.VIEW),
    CASH_BOOK_VIEW(AccessFeature.CASH_BOOK, AccessAction.VIEW),
    BALANCE_SHEET_VIEW(AccessFeature.BALANCE_SHEET, AccessAction.VIEW),
    INCOME_STATEMENT_VIEW(AccessFeature.INCOME_STATEMENT, AccessAction.VIEW),
    CASH_FLOW_STATEMENT_VIEW(AccessFeature.CASH_FLOW_STATEMENT, AccessAction.VIEW),
    CHANGES_IN_EQUITY_VIEW(AccessFeature.CHANGES_IN_EQUITY, AccessAction.VIEW),
    FINANCIAL_STATEMENT_NOTES_VIEW(AccessFeature.FINANCIAL_STATEMENT_NOTES, AccessAction.VIEW),
    TRIAL_BALANCE_VIEW(AccessFeature.TRIAL_BALANCE, AccessAction.VIEW),
    GENERAL_LEDGER_VIEW(AccessFeature.GENERAL_LEDGER, AccessAction.VIEW),
    FINANCIAL_REPORTS_VIEW(AccessFeature.FINANCIAL_REPORTS, AccessAction.VIEW),
    FINANCIAL_REPORTS_CONFIGURE(AccessFeature.FINANCIAL_REPORTS, AccessAction.UPDATE),
    FINANCIAL_REPORTS_EXPORT(AccessFeature.FINANCIAL_REPORTS, AccessAction.EXPORT),
    FINANCIAL_REPORTS_FINALIZE(AccessFeature.FINANCIAL_REPORTS, AccessAction.APPROVE),
    FINANCIAL_REPORTS_INSTITUTION(AccessFeature.FINANCIAL_REPORTS, AccessAction.CONFIGURE),
    BANK_DISBURSEMENT_LINKS_UPDATE(AccessFeature.ACCOUNTING_RECONCILIATION, AccessAction.UPDATE),
    ACCOUNTING_RECONCILIATION_VIEW(AccessFeature.ACCOUNTING_RECONCILIATION, AccessAction.VIEW),
    ACCOUNTING_RECONCILIATION_CREATE(AccessFeature.ACCOUNTING_RECONCILIATION, AccessAction.CREATE),
    ACCOUNTING_RECONCILIATION_APPROVE(AccessFeature.ACCOUNTING_RECONCILIATION, AccessAction.APPROVE),
    ACCOUNTING_CLOSING_VIEW(AccessFeature.ACCOUNTING_CLOSING, AccessAction.VIEW),
    ACCOUNTING_CLOSING_CREATE(AccessFeature.ACCOUNTING_CLOSING, AccessAction.CREATE),
    ACCOUNTING_CLOSING_APPROVE(AccessFeature.ACCOUNTING_CLOSING, AccessAction.APPROVE),
    ACCOUNTING_CLOSING_REOPEN(AccessFeature.ACCOUNTING_CLOSING, AccessAction.REVERSE),
    ACCOUNTING_CLOSING_INSTITUTION(AccessFeature.ACCOUNTING_CLOSING, AccessAction.CONFIGURE),
    REPORT_RUN_APPROVE(AccessFeature.REPORT_EXECUTION, AccessAction.APPROVE),
    REPORT_JOBS_REVIEW(AccessFeature.REPORT_EXECUTION, AccessAction.VIEW),

    ACCOUNTING_RELEASE_VIEW(AccessFeature.ACCOUNTING_RELEASE, AccessAction.VIEW),
    ACCOUNTING_RELEASE_REQUEST(AccessFeature.ACCOUNTING_RELEASE, AccessAction.CREATE),
    ACCOUNTING_RELEASE_APPROVE(AccessFeature.ACCOUNTING_RELEASE, AccessAction.APPROVE),
    ACCOUNTING_COMPLIANCE_RELEASE_APPROVE(AccessFeature.ACCOUNTING_COMPLIANCE_RELEASE, AccessAction.APPROVE),
    ACCOUNTING_RELEASE_ACCEPT(AccessFeature.ACCOUNTING_STAFF_ACCEPTANCE, AccessAction.APPROVE);

    private static final Map<AccessFeature, Map<AccessAction, UserClaim>> BY_FEATURE_ACTION = buildLookup();

    private final AccessFeature feature;
    private final AccessAction action;

    UserClaim(AccessFeature feature, AccessAction action) {
        this.feature = feature;
        this.action = action;
    }

    public AccessFeature getFeature() {
        return feature;
    }

    public AccessAction getAction() {
        return action;
    }

    /** Retain stored identifiers without offering permissions for removed workflows. */
    public boolean isAvailable() {
        if (this == LOAN_CHARGES_CUSTOM) return false;
        if (name().startsWith("GROUP_AUTHORITY_") || this == GROUP_LENDING_CONFIGURE
            || name().startsWith("GROUP_COVERAGE_") && this != GROUP_COVERAGE_VIEW && this != GROUP_COVERAGE_EXPORT) return false;
        if (this == CLIENT_ONBOARDING_REVIEW || this == LOAN_REPAYMENTS_CREATE) return false;
        if (this == ACCOUNTING_RECONCILIATION_VIEW) return true;
        return switch (feature) {
            case CREDIT_CONTROLS, PROCESSED_LOANS, SACCO_CONFIGURATIONS, MANAGER_QUEUE, LOAN_OFFICER_QUEUE, ACCOUNTANT_QUEUE, CHAIRPERSON_QUEUE, BOARD_QUEUE, CREDIT_COMMITTEE_QUEUE, MEMBER_LOANS, GUARANTOR_REQUESTS, MEMBER_SETTINGS, PAYMENT_DETAILS, GROUP_COVERAGE_OWN, ACCOUNTING_OPENINGS, ACCOUNTING_PERIODS, ACCOUNTING_POLICIES, ACCOUNTING_CASH_FLOW,
                 ACCOUNTING_RECONCILIATION, ACCOUNTING_CLOSING, FINANCIAL_STATEMENTS, REGULATORY_STATEMENTS,
                 ACCOUNTING_RELEASE, ACCOUNTING_COMPLIANCE_RELEASE, ACCOUNTING_STAFF_ACCEPTANCE,
                 REPORT_BUILDER, REPORT_EXECUTION, ACCESS_MATRIX -> false;
            default -> this != ACCOUNTING_BUSINESS_APPROVE && this != ACCOUNTING_JOURNALS_APPROVE
                && this != FINANCIAL_REPORTS_FINALIZE && this != LOAN_DOCUMENTS_CREATE;
        };
    }

    public String getDisplayName() {
        return feature.getDisplayName() + " - " + action.getDisplayName();
    }

    public static Optional<UserClaim> forFeatureAction(AccessFeature feature, AccessAction action) {
        if (feature == null || action == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(BY_FEATURE_ACTION.getOrDefault(feature, Map.of()).get(action)).filter(UserClaim::isAvailable);
    }

    public boolean isPlatformOnly() {
        return switch (this) {
            case PLATFORM_SETTINGS_VIEW, PLATFORM_SETTINGS_UPDATE, SACCO_REGISTRY_CREATE, SACCO_REGISTRY_UPDATE,
                 SACCO_REGISTRY_DELETE, SMS_USAGE_ADD, SMS_USAGE_CONFIGURE,
                 INSTITUTION_RECOVERY_VIEW, INSTITUTION_RECOVERY_BACKUP, INSTITUTION_RECOVERY_RESTORE -> true;
            default -> false;
        };
    }

    public static List<AccessMatrixRow> matrixRows() {
        List<AccessMatrixRow> rows = new ArrayList<>();
        for (AccessFeature feature : AccessFeature.values()) {
            if (feature == AccessFeature.VOUCHER_APPROVAL) continue;
            Map<AccessAction, UserClaim> available = new EnumMap<>(AccessAction.class);
            var sources = feature == AccessFeature.VOUCHER_WORKSPACE
                ? List.of(feature, AccessFeature.VOUCHER_APPROVAL) : List.of(feature);
            for (AccessFeature source : sources) {
                BY_FEATURE_ACTION.getOrDefault(source, Map.of()).forEach((action, claim) -> {
                    if (claim.isAvailable() && !claim.isPlatformOnly()
                        && claim != INSTITUTION_BRANCH_ADMIN && claim != STAFF_BRANCH_ASSIGN) {
                        available.put(action, claim);
                    }
                });
            }
            if (!available.isEmpty()) rows.add(new AccessMatrixRow(feature, feature.getDisplayName(), Map.copyOf(available)));
        }
        return rows;
    }

    public static Set<UserClaim> fromStoredName(String claimName) {
        if (claimName == null || claimName.isBlank()) {
            return EnumSet.noneOf(UserClaim.class);
        }
        try {
            UserClaim claim = UserClaim.valueOf(claimName.trim());
            return claim.isAvailable() ? EnumSet.of(claim) : EnumSet.noneOf(UserClaim.class);
        } catch (IllegalArgumentException ignored) {
            return legacyClaims(claimName.trim());
        }
    }

    public static Set<UserClaim> expandLegacy(Collection<UserClaim> claims) {
        if (claims == null || claims.isEmpty()) {
            return EnumSet.noneOf(UserClaim.class);
        }
        EnumSet<UserClaim> expanded = EnumSet.noneOf(UserClaim.class);
        expanded.addAll(claims);
        expanded.removeIf(claim -> !claim.isAvailable());
        return expanded;
    }

    public static Set<UserClaim> legacyClaims(String legacyClaimName) {
        EnumSet<UserClaim> claims = EnumSet.noneOf(UserClaim.class);
        switch (legacyClaimName) {
            case "REVIEW_MANAGER_QUEUE" -> addReviewClaims(claims,
                MANAGER_QUEUE_VIEW, MANAGER_QUEUE_APPROVE, MANAGER_QUEUE_REJECT, MANAGER_QUEUE_EXPORT);
            case "REVIEW_ACCOUNTANT_QUEUE" -> addReviewClaims(claims,
                ACCOUNTANT_QUEUE_VIEW, ACCOUNTANT_QUEUE_APPROVE, ACCOUNTANT_QUEUE_REJECT, ACCOUNTANT_QUEUE_EXPORT);
            case "ACCESS_DISBURSEMENT_QUEUE" -> addAll(claims,
                DISBURSEMENT_QUEUE_VIEW, DISBURSEMENT_QUEUE_EXPORT,
                LOAN_DOCUMENTS_VIEW, STAFF_ANALYTICS_VIEW, LOAN_REPORTS_VIEW,
                NOTIFICATIONS_VIEW, NOTIFICATIONS_UPDATE);
            case "DISBURSE_LOAN" -> addAll(claims,
                DISBURSEMENT_QUEUE_VIEW, DISBURSEMENT_QUEUE_DISBURSE,
                LOAN_DOCUMENTS_VIEW, NOTIFICATIONS_VIEW, NOTIFICATIONS_UPDATE);
            case "REVIEW_CHAIRPERSON_QUEUE" -> addReviewClaims(claims,
                CHAIRPERSON_QUEUE_VIEW, CHAIRPERSON_QUEUE_APPROVE, CHAIRPERSON_QUEUE_REJECT,
                CHAIRPERSON_QUEUE_EXPORT, PROCESSED_LOANS_VIEW, SACCO_CONFIGURATIONS_VIEW);
            case "REVIEW_BOARD_QUEUE" -> addReviewClaims(claims,
                BOARD_QUEUE_VIEW, BOARD_QUEUE_APPROVE, BOARD_QUEUE_REJECT, BOARD_QUEUE_EXPORT);
            case "REVIEW_CREDIT_COMMITTEE_QUEUE" -> addReviewClaims(claims,
                CREDIT_COMMITTEE_QUEUE_VIEW, CREDIT_COMMITTEE_QUEUE_APPROVE, CREDIT_COMMITTEE_QUEUE_REJECT,
                CREDIT_COMMITTEE_QUEUE_EXPORT);
            case "REVIEW_LOAN_OFFICER_QUEUE" -> addReviewClaims(claims,
                LOAN_OFFICER_QUEUE_VIEW, LOAN_OFFICER_QUEUE_ASSIGN, LOAN_OFFICER_QUEUE_APPROVE,
                LOAN_OFFICER_QUEUE_REJECT, LOAN_OFFICER_QUEUE_EXPORT);
            case "ACCESS_ADMIN_SETTINGS" -> addAll(claims,
                USER_ACCESS_VIEW, USER_ACCESS_CREATE, USER_ACCESS_UPDATE, USER_ACCESS_DELETE,
                ADMIN_DASHBOARD_VIEW,
                WORKSPACE_SETTINGS_VIEW, WORKSPACE_SETTINGS_UPDATE, WORKSPACE_SETTINGS_CONFIGURE,
                LOAN_PRODUCTS_VIEW, LOAN_PRODUCTS_CREATE, LOAN_PRODUCTS_UPDATE, LOAN_PRODUCTS_CONFIGURE, LOAN_PRODUCTS_DELETE,
                APPROVAL_FLOW_VIEW, APPROVAL_FLOW_CONFIGURE,
                SMS_USAGE_VIEW, SMS_USAGE_CONFIGURE,
                NOTIFICATIONS_VIEW, NOTIFICATIONS_UPDATE,
                SUPPORT_VIEW, SUPPORT_CREATE, SUPPORT_UPDATE);
            case "ACCESS_OUTBOX_MONITOR" -> addAll(claims, OUTBOX_VIEW, OUTBOX_UPDATE);
            default -> {
            }
        }
        claims.removeIf(claim -> !claim.isAvailable());
        return claims;
    }

    public static Set<UserClaim> defaultClaims(Collection<Position> staffRoles, boolean memberAccess) {
        EnumSet<UserClaim> claims = EnumSet.noneOf(UserClaim.class);
        if(memberAccess) return claims;
        for (Position position : Position.normalizeStaffRoles(staffRoles)) {
            switch (position) {
                case MEMBER -> {
                }
                case LOAN_OFFICER -> claims.addAll(legacyClaims("REVIEW_LOAN_OFFICER_QUEUE"));
                case MANAGER -> claims.addAll(legacyClaims("REVIEW_MANAGER_QUEUE"));
                case ACCOUNTANT -> {
                    addAll(claims, LOAN_RECORDING_VIEW, LOAN_RECORDING_CREATE,
                        LOAN_RECORDING_POST, LOAN_RECORDING_REVERSE, LOAN_RECORDING_EXPORT);
                    claims.addAll(legacyClaims("REVIEW_ACCOUNTANT_QUEUE"));
                    addAll(claims, ACCOUNTING_ACCOUNTS_VIEW, ACCOUNTING_ACCOUNTS_CREATE, ACCOUNTING_ACCOUNTS_UPDATE);
                    addAll(claims, ACCOUNTING_BUSINESS_VIEW, ACCOUNTING_BUSINESS_CREATE, ACCOUNTING_BUSINESS_REVERSE,
                        ACCOUNTING_JOURNALS_VIEW, ACCOUNTING_JOURNALS_CREATE, ACCOUNTING_JOURNALS_REVERSE, FINANCIAL_REPORTS_EXPORT);
                }
                case DISBURSEMENT_OFFICER -> {
                    claims.addAll(legacyClaims("ACCESS_DISBURSEMENT_QUEUE"));
                    claims.addAll(legacyClaims("DISBURSE_LOAN"));
                }
                case CHAIRPERSON -> claims.addAll(legacyClaims("REVIEW_CHAIRPERSON_QUEUE"));
                case BOARD -> claims.addAll(legacyClaims("REVIEW_BOARD_QUEUE"));
                case CREDIT_COMMITTEE -> claims.addAll(legacyClaims("REVIEW_CREDIT_COMMITTEE_QUEUE"));
                case ADMIN -> claims.addAll(platformAdminDefaults());
                default -> { }
            }
        }
        if (Position.containsAdminRole(staffRoles) && !Position.containsSuperAdminRole(staffRoles)) {
            claims.add(APPROVAL_WORKFLOWS_VIEW);
        }
        claims.removeIf(claim -> !claim.isAvailable());
        claims.addAll(lockedClaims(staffRoles));
        return claims;
    }

    public static Set<UserClaim> workspaceAdminDefaults() {
        EnumSet<UserClaim> claims = EnumSet.noneOf(UserClaim.class);
        claims.addAll(legacyClaims("ACCESS_ADMIN_SETTINGS"));
        claims.addAll(legacyClaims("ACCESS_OUTBOX_MONITOR"));
        addAll(claims, LOAN_PRODUCTS_CONFIGURE, ACCOUNTING_ACCOUNTS_UPDATE);
        claims.removeIf(UserClaim::isPlatformOnly);
        return claims;
    }

    public static Set<UserClaim> platformAdminDefaults() {
        EnumSet<UserClaim> claims = EnumSet.copyOf(workspaceAdminDefaults());
        addAll(claims,
            SACCO_REGISTRY_VIEW, SACCO_REGISTRY_CREATE, SACCO_REGISTRY_UPDATE, SACCO_REGISTRY_DELETE,
            PLATFORM_SETTINGS_VIEW, PLATFORM_SETTINGS_UPDATE,
            SMS_USAGE_ADD, SMS_USAGE_CONFIGURE);
        claims.removeIf(claim -> !claim.isAvailable());
        return claims;
    }

    public static Optional<UserClaim> requiredWorkspaceViewClaim(Position position) {
        if (position == null) {
            return Optional.empty();
        }
        return position == Position.DISBURSEMENT_OFFICER
            ? Optional.of(DISBURSEMENT_QUEUE_VIEW) : Optional.empty();
    }

    public static Set<UserClaim> lockedClaims(Collection<Position> roles) {
        var staffRoles = Position.normalizeStaffRoles(roles);
        if (!staffRoles.contains(Position.ICT_MANAGER) && !staffRoles.contains(Position.MINOR_ADMIN)) return Set.of();
        var claims = EnumSet.of(ADMIN_DASHBOARD_VIEW, USER_ACCESS_VIEW, USER_ACCESS_CREATE, USER_ACCESS_UPDATE,
            BRANCHES_VIEW, BRANCHES_CREATE, BRANCHES_UPDATE, STAFF_BRANCH_ASSIGN,
            LOAN_PRODUCTS_CONFIGURE, ACCOUNTING_ACCOUNTS_UPDATE);
        if (staffRoles.contains(Position.MINOR_ADMIN)) {
            claims.addAll(workspaceAdminDefaults());
        }
        return claims;
    }

    public static Set<UserClaim> administratorRecoveryClaims() {
        return Set.of(
            ADMIN_DASHBOARD_VIEW,
            USER_ACCESS_VIEW,
            USER_ACCESS_UPDATE
        );
    }

    private static void addReviewClaims(EnumSet<UserClaim> claims, UserClaim... queueClaims) {
        addAll(claims, queueClaims);
        addAll(claims,
            LOAN_DOCUMENTS_VIEW, STAFF_ANALYTICS_VIEW, STAFF_ANALYTICS_EXPORT,
            LOAN_REPORTS_VIEW,
            NOTIFICATIONS_VIEW, NOTIFICATIONS_UPDATE, SUPPORT_VIEW, SUPPORT_CREATE);
    }

    private static void addAll(EnumSet<UserClaim> claims, UserClaim... additions) {
        for (UserClaim addition : additions) {
            claims.add(addition);
        }
    }

    private static Map<AccessFeature, Map<AccessAction, UserClaim>> buildLookup() {
        EnumMap<AccessFeature, Map<AccessAction, UserClaim>> byFeature = new EnumMap<>(AccessFeature.class);
        for (UserClaim claim : values()) {
            byFeature.computeIfAbsent(claim.feature, ignored -> new EnumMap<>(AccessAction.class))
                .put(claim.action, claim);
        }
        Map<AccessFeature, Map<AccessAction, UserClaim>> immutable = new LinkedHashMap<>();
        byFeature.forEach((feature, claimsByAction) -> immutable.put(feature, Map.copyOf(claimsByAction)));
        return Map.copyOf(immutable);
    }

    public record AccessMatrixRow(AccessFeature feature, String label, Map<AccessAction, UserClaim> claimsByAction) {
    }
}
