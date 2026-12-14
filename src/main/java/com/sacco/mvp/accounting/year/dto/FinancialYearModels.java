package com.sacco.mvp.accounting.year.dto;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public final class FinancialYearModels {
    private FinancialYearModels() {}

    public enum Action { OPEN, PREPARE, CLOSE, REOPEN, RETURN, CONFIGURE }
    public record Policy(int firstYear, String reference, UUID earningsAccount) {}
    public record Year(int year, String state, int revision, UUID reviewId, UUID earningsAccount, boolean reviewRequired, boolean bankPdfRequired) {}
    public record Event(UUID id, String action, UUID actorId, String actor, String reason, OffsetDateTime date,
                        UUID related, String snapshot, String fingerprint) {}
    public record TrialLine(String branch, String code, String name, String type, String purpose, BigDecimal opening,
                            BigDecimal debit, BigDecimal credit, BigDecimal end) {}
    public record Branch(String id, String name, UUID evidence, String reference, boolean attachment, UUID adjustment, UUID earnings,
                         BigDecimal cash, BigDecimal bank, BigDecimal mobile, BigDecimal principal,
                         BigDecimal checkedCash, BigDecimal checkedBank, BigDecimal checkedMobile, BigDecimal checkedPrincipal,
                         long bankMatched, long bankUnmatched, long pending, boolean earningsReady, Long bankPostings, Boolean bankConfirmed,
                         String checkedBy, OffsetDateTime checkedAt, BigDecimal untransferred, String transferNumber, UUID pendingTransfer, String pendingReferences) {
        public boolean ready() {
            if (bankConfirmed!=null) return bankConfirmed && pending==0 && earningsReady;
            // Original frozen reviews retain their recorded checks.
            return evidence!=null && pending==0 && bankUnmatched==0 && earningsReady
                && cash.compareTo(checkedCash)==0 && bank.compareTo(checkedBank)==0
                && mobile.compareTo(checkedMobile)==0 && principal.compareTo(checkedPrincipal)==0;
        }
    }
    public record Snapshot(List<TrialLine> trial, List<Branch> branches, String postingFingerprint, String policyReference, UUID statementId) {}
    public record Details(Year year, Policy policy, List<Branch> branches, List<Event> history, boolean hasNext,
                          boolean ready, boolean latestClosed, boolean yearEnded, UUID statementId, boolean assignedReviewer, boolean independentReviewer) {}
    public record Command(UUID key, Integer expected, Action action, String reason, UUID earningsAccount, Boolean reviewRequired, boolean bankPdfRequired) {
        public Command(UUID key, Integer expected, Action action, String reason, UUID earningsAccount) {
            this(key,expected,action,reason,earningsAccount,null,false);
        }
    }
    public record Evidence(UUID key, int expected, String branch, long bankPostings, boolean confirmed,
                           String reference, byte[] document) {}
    public record Account(UUID id, String code, String name) {}
    public record ClosingLine(UUID account, String code, String name, BigDecimal amount) {}
    public record TransferPlan(List<ClosingLine> lines, BigDecimal profit, String fingerprint) {}
}
