package com.sacco.mvp.accounting.bankdisbursement.dto;

import com.sacco.mvp.accounting.loans.dto.LoanRecordingDtos.FundingBatch;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;

public final class BankDisbursements {
    private BankDisbursements() {}
    public record Filter(LocalDate from, LocalDate through, String search, OffsetDateTime cutoff, int page,UUID accountId) {}
    public record Account(UUID id,String label) {}
    public record Totals(long batches,long vouchers,BigDecimal payout) {
        public static Totals of(List<Summary> rows) {
            return new Totals(rows.size(),rows.stream().mapToLong(Summary::count).sum(),
                rows.stream().map(Summary::total).reduce(BigDecimal.ZERO,BigDecimal::add));
        }
    }
    public record Report(List<Summary> rows,boolean hasNext,Totals totals) {}
    public record Summary(UUID id, int revision, UUID accountId, String account, String reference, LocalDate date,
            BigDecimal debit, String evidence, int count, BigDecimal total, boolean reversed, String firstVoucherNumber) {
        public boolean historical(){return revision>0;}
        public String batchReference(){return historical()?reference:FundingBatch.reference(id,firstVoucherNumber);}
        public BigDecimal difference(){return debit==null?null:debit.subtract(total);}
        public String status(){
            if(reversed)return "review";
            if(debit!=null && difference().signum()!=0)return "differenceFound";
            return historical()?"historical":"posted";
        }
    }
    public record Voucher(UUID postingId, UUID journalId, String number, LocalDate date, String loan, String client,
            @com.fasterxml.jackson.annotation.JsonFormat(shape=com.fasterxml.jackson.annotation.JsonFormat.Shape.STRING) BigDecimal amount, boolean reversed) {}
    public record Page<T>(List<T> rows,boolean hasNext) {}
}
