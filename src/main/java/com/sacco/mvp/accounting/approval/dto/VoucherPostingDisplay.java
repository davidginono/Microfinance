package com.sacco.mvp.accounting.approval.dto;

import com.sacco.mvp.accounting.dto.VoucherDtos.Account;
import com.sacco.mvp.accounting.dto.VoucherDtos.Form;
import com.sacco.mvp.accounting.dto.VoucherDtos.ReviewLines;
import com.sacco.mvp.accounting.dto.VoucherDtos.Type;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

public record VoucherPostingDisplay(List<Line> lines, BigDecimal totalDebit, BigDecimal totalCredit) {
    public record Line(String description, Account account, String side, BigDecimal amount,
                       String transactionPath, String accountPath, String amountPath, boolean firstInTransaction) {}

    public static VoucherPostingDisplay from(Type type, Form form, ReviewLines review) {
        var lines = new ArrayList<Line>();
        for (int index = 0; index < form.getRows().size(); index++) {
            var row = form.getRows().get(index);
            String path = "rows[" + index + "]";
            if (row.getEntries() == null || row.getEntries().isEmpty()) {
                String debitPath = path + ".debitAccountId";
                String creditPath = path + ".creditAccountId";
                boolean mapped = row.getTransactionId() != null;
                var debit = review.accounts().get(!mapped && type == Type.RECEIPT ? "moneyAccountId" : debitPath);
                var credit = review.accounts().get(!mapped && type == Type.PAYMENT ? "moneyAccountId" : creditPath);
                lines.add(new Line(row.getDescription(), debit, "DEBIT", row.getAmount(), path, debitPath, null, true));
                lines.add(new Line(row.getDescription(), credit, "CREDIT", row.getAmount(), path, creditPath, null, false));
                continue;
            }
            for (int entryIndex = 0; entryIndex < row.getEntries().size(); entryIndex++) {
                var entry = row.getEntries().get(entryIndex);
                String entryPath = path + ".entries[" + entryIndex + "]";
                String accountPath = entryPath + ".accountId";
                lines.add(new Line(row.getDescription(), review.accounts().get(accountPath),
                    entry == null ? null : entry.getSide(), entry == null ? null : entry.getAmount(),
                    path, accountPath, entryPath + ".amount", entryIndex == 0));
            }
        }
        return new VoucherPostingDisplay(List.copyOf(lines), total(lines, "DEBIT"), total(lines, "CREDIT"));
    }

    private static BigDecimal total(List<Line> lines, String side) {
        BigDecimal total = BigDecimal.ZERO;
        for (var line : lines) {
            if (side.equals(line.side())) {
                if (line.amount() == null) return null;
                total = total.add(line.amount());
            }
        }
        return total;
    }
}
