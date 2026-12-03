package com.sacco.mvp.accounting.bankdisbursement.dto;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import lombok.Data;
import org.springframework.format.annotation.DateTimeFormat;

public final class BankDisbursements {
    private BankDisbursements() {}
    public record Filter(LocalDate from, LocalDate through, String search, OffsetDateTime cutoff, int page) {}
    public record Summary(UUID id, int revision, UUID accountId, String account, String reference, LocalDate date,
            BigDecimal debit, String evidence, int count, BigDecimal total, boolean reversed) {
        public BigDecimal difference(){return debit==null?null:debit.subtract(total);}
        public String status(){return reversed?"review":debit==null?"pending":difference().signum()==0?"agrees":"different";}
    }
    public record Voucher(UUID postingId, UUID journalId, String number, LocalDate date, String loan, String client,
            @com.fasterxml.jackson.annotation.JsonFormat(shape=com.fasterxml.jackson.annotation.JsonFormat.Shape.STRING) BigDecimal amount, boolean reversed) {}
    public record Choice(UUID id,String label) {}
    public record Page<T>(List<T> rows,boolean hasNext) {}
    @Data public static class Form {
        private UUID id, accountId;
        private int revision;
        @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) private LocalDate date;
        private BigDecimal debit;
        private String reference="", evidence="", numbers="";
    }
}
