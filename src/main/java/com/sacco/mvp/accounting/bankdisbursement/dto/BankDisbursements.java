package com.sacco.mvp.accounting.bankdisbursement.dto;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;

public final class BankDisbursements {
    private BankDisbursements() {}
    public record Filter(LocalDate from, LocalDate through, String search, OffsetDateTime cutoff, int page) {}
    public record Summary(UUID id, int revision, UUID accountId, String account, String reference, LocalDate date,
            BigDecimal debit, String evidence, int count, BigDecimal total, boolean reversed) {
        public boolean historical(){return revision>0;}
        public String batchReference(){return historical()?reference:"BD-"+id;}
        public String status(){return reversed?"review":historical()?"historical":"posted";}
    }
    public record Voucher(UUID postingId, UUID journalId, String number, LocalDate date, String loan, String client,
            @com.fasterxml.jackson.annotation.JsonFormat(shape=com.fasterxml.jackson.annotation.JsonFormat.Shape.STRING) BigDecimal amount, boolean reversed) {}
    public record Page<T>(List<T> rows,boolean hasNext) {}
}
