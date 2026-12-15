package com.sacco.mvp.accounting.dto;

import com.sacco.mvp.accounting.dto.VoucherDtos.Transaction;
import java.math.BigDecimal;
import java.util.*;

/** One row per posting, including split payments and linked reversals. */
public record PaymentTable(List<Row> rows, BigDecimal debit, BigDecimal credit) {
    public record Row(String particulars, String code, String account, BigDecimal debit, BigDecimal credit) {}

    public static PaymentTable of(List<Row> rows) {
        return new PaymentTable(List.copyOf(rows),
                rows.stream().map(Row::debit).reduce(BigDecimal.ZERO, BigDecimal::add),
                rows.stream().map(Row::credit).reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    static PaymentTable from(List<Transaction> transactions, UUID moneyAccountId) {
        var rows = new ArrayList<Row>();
        for (var transaction : transactions) {
            String description = transaction.description().isBlank() ? transaction.transactionName() : transaction.description();
            var postings = transaction.postings().stream()
                    .sorted(Comparator.comparing(entry -> !entry.account().id().equals(moneyAccountId))).toList();
            for (var entry : postings) {
                boolean debit = "DEBIT".equals(entry.side());
                rows.add(new Row(description, entry.account().code(), entry.account().name(),
                        debit ? entry.amount() : BigDecimal.ZERO, debit ? BigDecimal.ZERO : entry.amount()));
            }
        }
        return of(rows);
    }
}
