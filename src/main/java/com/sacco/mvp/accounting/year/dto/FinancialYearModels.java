package com.sacco.mvp.accounting.year.dto;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public final class FinancialYearModels {
    private FinancialYearModels() {}

    public enum Action { OPEN, PREPARE, CLOSE, REOPEN }
    public record Policy(int firstYear, String reference, UUID earningsAccount) {}
    public record Year(int year, String state, int revision, UUID reviewId) {}
    public record Event(UUID id, String action, UUID actorId, String actor, String reason, OffsetDateTime date,
                        UUID related, String snapshot, String fingerprint) {}
    public record TrialLine(String branch, String code, String name, String type, String purpose, BigDecimal opening,
                            BigDecimal debit, BigDecimal credit, BigDecimal end) {}
    public record Branch(String id, String name, UUID evidence, String reference, boolean attachment, UUID adjustment, UUID earnings,
                         BigDecimal cash, BigDecimal bank, BigDecimal mobile, BigDecimal principal,
                         BigDecimal checkedCash, BigDecimal checkedBank, BigDecimal checkedMobile, BigDecimal checkedPrincipal,
                         long bankMatched, long bankUnmatched, long pending, boolean earningsReady) {
        public boolean ready() {
            return evidence!=null && pending==0 && bankUnmatched==0 && earningsReady
                && cash.compareTo(checkedCash)==0 && bank.compareTo(checkedBank)==0
                && mobile.compareTo(checkedMobile)==0 && principal.compareTo(checkedPrincipal)==0;
        }
    }
    public record Snapshot(List<TrialLine> trial, List<Branch> branches, String postingFingerprint, String policyReference) {}
    public record Details(Year year, Policy policy, List<Branch> branches, List<Event> history, boolean hasNext,
                          boolean ready, boolean latestClosed) {}
    public record Command(UUID key, Integer expected, Action action, String reason, UUID earningsAccount) {}
    public record Evidence(UUID key, int expected, String branch, BigDecimal cash, BigDecimal bank, BigDecimal mobile,
                           BigDecimal principal, String reference, byte[] document, UUID adjustment, UUID earnings) {}
}
