package com.sacco.mvp.accounting.assets.dto;

import lombok.Data;
import org.springframework.format.annotation.DateTimeFormat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class FixedAssets {
    private FixedAssets() {}

    public enum Basis { PURCHASE, VOUCHER, OPENING }
    public enum Kind { PURCHASE, DEPRECIATION, DISPOSAL }
    public enum AccountRole { COST, ACCUMULATED, EXPENSE, PAYMENT, PROCEEDS, GAIN, LOSS }

    @Data
    public static class AssetForm {
        private UUID requestKey = UUID.randomUUID();
        private String tag, name, category, evidence, voucherNumber;
        private Basis basis = Basis.PURCHASE;
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
        private LocalDate acquiredOn, readyOn;
        private BigDecimal cost, residual = BigDecimal.ZERO, openingDepreciation = BigDecimal.ZERO;
        private Integer lifeMonths;
        private UUID costAccount, accumulatedAccount, expenseAccount, paymentAccount;
        private boolean confirmed;
    }

    @Data
    public static class DisposalForm {
        private UUID requestKey = UUID.randomUUID();
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
        private LocalDate date;
        private BigDecimal proceeds = BigDecimal.ZERO;
        private UUID proceedsAccount, gainAccount, lossAccount;
        private String evidence, preview;
    }

    public record Asset(UUID id, String tag, String name, String category, LocalDate acquiredOn, LocalDate readyOn,
                        BigDecimal cost, BigDecimal residual, int lifeMonths, LocalDate openingOn,
                        BigDecimal openingDepreciation, UUID costAccount, UUID accumulatedAccount, UUID expenseAccount,
                        String evidence, String state, BigDecimal accumulated, BigDecimal bookValue,
                        UUID acquisitionVoucher, String acquisitionNumber, UUID workflow) {}
    public record AssetSource(UUID journal, LocalDate date, String voucherType) {}
    public record Choice(UUID id, String code, String name) {}
    public record Movement(Kind kind, LocalDate date, BigDecimal depreciation, UUID voucher, String number,
                           LocalDate reversedOn) {}
    public record Page<T>(List<T> rows, int page, boolean hasNext) {}
    public record Due(Asset asset, BigDecimal charge, BigDecimal earlierCharge) {
        public BigDecimal closingValue() { return asset.cost().subtract(asset.accumulated().add(charge)); }
    }
    public record Run(LocalDate end, List<Due> rows, BigDecimal total, boolean more, boolean blocked, String fingerprint) {}
    public record Disposal(Due due, BigDecimal proceeds, BigDecimal result, String fingerprint) {}
    public record Reconciliation(String code, String name, BigDecimal register, BigDecimal ledger) {
        public BigDecimal difference() { return ledger.subtract(register); }
    }
    public record Posting(UUID workflow, UUID voucher) {}
    public record Command(UUID maker, String fingerprint, Posting posting) {}
    public record LedgerLine(UUID account, BigDecimal debit, BigDecimal credit) {}
}
