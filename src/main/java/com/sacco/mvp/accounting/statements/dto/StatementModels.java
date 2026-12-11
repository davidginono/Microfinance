package com.sacco.mvp.accounting.statements.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.sacco.mvp.accounting.dto.GeneralLedgerDtos.Reporting;
import com.sacco.mvp.domain.UserClaim;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;

public final class StatementModels {
    private StatementModels() {}
    public enum Kind {
        POSITION(UserClaim.BALANCE_SHEET_VIEW),
        INCOME(UserClaim.INCOME_STATEMENT_VIEW),
        CASH_FLOW(UserClaim.CASH_FLOW_STATEMENT_VIEW),
        EQUITY(UserClaim.CHANGES_IN_EQUITY_VIEW),
        NOTES(UserClaim.FINANCIAL_STATEMENT_NOTES_VIEW),
        TRIAL(UserClaim.TRIAL_BALANCE_VIEW),
        LEDGER(UserClaim.GENERAL_LEDGER_VIEW);

        public static final List<Kind> STATEMENTS = List.of(POSITION, INCOME, CASH_FLOW, EQUITY, NOTES, TRIAL);
        public final UserClaim viewClaim;

        Kind(UserClaim viewClaim) {
            this.viewClaim = viewClaim;
        }
    }
    public record LedgerAccount(UUID id,String label) {}
    public record LedgerRow(UUID accountId,Activity activity) {}
    public record Parameters(LocalDate from,LocalDate through,boolean institutionWide) {
        public LocalDate previousFrom(){return from.minusYears(1);}
        public LocalDate previousThrough(){return through.minusYears(1);}
    }
    public record Mapping(UUID accountId,String line,String section,String cashSection,String equityComponent,int note,String noteText,UUID groupId,String groupCode,
                          @JsonInclude(JsonInclude.Include.NON_NULL) Boolean incomeTaxExpense) {}
    public record Balance(UUID id,String code,String name,String type,String purpose,Mapping mapping,
                          BigDecimal opening,BigDecimal debit,BigDecimal credit,BigDecimal closing,
                          BigDecimal previousOpening,BigDecimal previousDebit,BigDecimal previousCredit,BigDecimal previousClosing) {
        public BigDecimal movement(){return debit.subtract(credit);}
        public BigDecimal previousMovement(){return previousDebit.subtract(previousCredit);}
        public boolean money(){
            return Set.of("CASH","BANK","MOBILE_MONEY").contains(purpose)
                || "ASSET".equals(type) && mapping!=null && Reporting.CASH_EQUIVALENTS.equals(mapping.cashSection());
        }
    }
    public record Cash(UUID journalId,LocalDate date,UUID accountId,String type,String purpose,BigDecimal debit,BigDecimal credit) {
        public BigDecimal signed(){return debit.subtract(credit);}
    }
    public record Row(String key,String code,String label,int note,String section,List<UUID> accounts,BigDecimal current,BigDecimal previous,boolean total) {}
    public record EquityRow(String label,Map<String,BigDecimal> values,BigDecimal total,boolean summary,
                            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) StatementSetupModels.MovementRow customRow) {
        public EquityRow(String label,Map<String,BigDecimal> values,BigDecimal total,boolean summary){this(label,values,total,summary,null);}
    }
    public record Check(String key,BigDecimal difference) {}
    public record OpeningSource(String branch,LocalDate date,UUID journal) {}
    public record Snapshot(int version,UUID id,Parameters parameters,OffsetDateTime generatedAt,String institution,String branch,
                           String institutionName,String branchName,List<Balance> balances,List<Row> position,List<Row> income,
                           List<Row> cashFlow,List<String> equityColumns,List<EquityRow> equity,List<Check> checks,
                           StatementSetupModels.Setup setup,List<EquityRow> previousEquity,List<StatementSetupModels.Movement> equityMovements,
                           List<OpeningSource> openingSources) {
        public boolean openingCurrentVerified(){return openingVerified(parameters.from());}
        public boolean openingPreviousVerified(){return openingVerified(parameters.previousFrom());}
        private boolean openingVerified(LocalDate start){
            return openingSources!=null && !openingSources.isEmpty()
                && openingSources.stream().allMatch(source->source.date()!=null && source.date().isBefore(start));
        }
        public Snapshot(int version,UUID id,Parameters parameters,OffsetDateTime generatedAt,String institution,String branch,
                        String institutionName,String branchName,List<Balance> balances,List<Row> position,List<Row> income,
                        List<Row> cashFlow,List<String> equityColumns,List<EquityRow> equity,List<Check> checks,
                        StatementSetupModels.Setup setup,List<EquityRow> previousEquity,List<StatementSetupModels.Movement> equityMovements) {
            this(version,id,parameters,generatedAt,institution,branch,institutionName,branchName,balances,position,income,cashFlow,
                equityColumns,equity,checks,setup,previousEquity,equityMovements,null);
        }
        public Snapshot(int version,UUID id,Parameters parameters,OffsetDateTime generatedAt,String institution,String branch,
                        String institutionName,String branchName,List<Balance> balances,List<Row> position,List<Row> income,
                        List<Row> cashFlow,List<String> equityColumns,List<EquityRow> equity,List<Check> checks) {
            this(version,id,parameters,generatedAt,institution,branch,institutionName,branchName,balances,position,income,cashFlow,equityColumns,equity,checks,null,null,null);
        }
    }
    public record Run(UUID id,LocalDate from,LocalDate through,OffsetDateTime createdAt,boolean institutionWide,boolean saved,Snapshot snapshot) {}
    public record Activity(UUID journalId,LocalDate date,String accountNumber,String voucherNumber,String description,BigDecimal debit,BigDecimal credit,BigDecimal running,String sourceUrl) {}
}
