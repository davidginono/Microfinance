package com.sacco.mvp.accounting.penalties.dto;

import com.sacco.mvp.domain.Position;
import com.sacco.mvp.domain.RepaymentFrequency;
import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;

public final class Penalties {
    private Penalties() {}

    public enum Scope { INSTALMENT, LOAN }
    public enum Method { FIXED, PERCENT }
    public enum Basis { PRINCIPAL, PRINCIPAL_INTEREST }
    public enum Operation { POST, RESUME }
    public enum Tab { ELIGIBLE, REVIEW, POSTED, STOPPED }

    public record Terms(Scope scope, Method method, BigDecimal value, Basis basis, int graceDays,
                        boolean repeat, BigDecimal cap, UUID receivable, UUID income) {}
    public record Step(Position group, int count) {}
    public record Workflow(List<Step> posting, List<Step> resume) {
        public List<Step> forOperation(Operation operation) {
            return operation == Operation.POST ? posting : resume;
        }
    }
    public record Settings(long policy, Terms terms, long revision, Workflow workflow) {}
    public record Agreement(long policy, Terms terms, RepaymentFrequency frequency, boolean agreed,
                            String reference, String clause,UUID attachment) {
        public Agreement(long policy,Terms terms,RepaymentFrequency frequency,boolean agreed,String reference,String clause) {
            this(policy,terms,frequency,agreed,reference,clause,null);
        }
    }
    @Data public static class Reviewer {
        private Position group;
        private Integer count;
    }
    @Data public static class Setup {
        private boolean present, enabled, grace, repeat, limit;
        private long policy, revision;
        private Scope scope;
        private Method method;
        private BigDecimal rate, amount, cap;
        private Basis basis;
        private Integer graceDays;
        private UUID receivable, income;
        private List<Reviewer> posting = new ArrayList<>(), resume = new ArrayList<>();
    }
    public record Loan(UUID id, String number, String client, UUID product, String status, Agreement agreement,
                       long sequence, long charges, long events, LocalDate stopped, LocalDate resumed,
                       UUID pending, BigDecimal posted, BigDecimal paid) {
        public BigDecimal outstanding() { return posted.subtract(paid); }
        public boolean active() { return Set.of("DISBURSED","PAR","DEFAULTED").contains(status); }
    }
    public record Instalment(int number, LocalDate due, BigDecimal principal, BigDecimal interest) {}
    public record Change(int number, LocalDate date, BigDecimal principal, BigDecimal interest) {}
    public record Period(int number, LocalDate date) {}
    public record Line(int number, LocalDate date, BigDecimal base, BigDecimal amount) {}
    public record Proposal(LocalDate through, long sequence, long charges, long events, List<Line> lines) {
        public BigDecimal total() { return lines.stream().map(Line::amount).reduce(new BigDecimal("0.00"),BigDecimal::add); }
    }
    public record Request(UUID id, UUID loan, Operation operation, UUID maker, String name, String reason,
                          OffsetDateTime created, List<Step> steps, Proposal proposal, String state,
                          int decisions, UUID journal, boolean reversed) {
        public Step current() {
            int left = decisions;
            for (Step step : steps) {
                if (left < step.count()) return step;
                left -= step.count();
            }
            return null;
        }
        public boolean last() { return decisions + 1 == steps.stream().mapToInt(Step::count).sum(); }
    }
    public record Event(UUID id, String kind, String actor, String reason, String evidence, OffsetDateTime at,
                        BigDecimal amount, UUID request) {}
    public record Row(UUID loan, String number, String client, String product, LocalDate date, BigDecimal amount,
                      UUID request, String status) {}
    public record Page<T>(List<T> rows, int page, boolean more) {
        public static <T> Page<T> of(List<T> rows,int page) {
            return new Page<>(rows.stream().limit(25).toList(),page,rows.size()>25);
        }
    }
    public enum State { ALL, STOPPED, RESUMED }
    @Data public static class Filter {
        @org.springframework.format.annotation.DateTimeFormat(iso=org.springframework.format.annotation.DateTimeFormat.ISO.DATE)
        private LocalDate from, through;
        @org.springframework.format.annotation.DateTimeFormat(iso=org.springframework.format.annotation.DateTimeFormat.ISO.DATE_TIME)
        private OffsetDateTime cutoff;
        private String client="", product="", staff="";
        private State state=State.ALL;
        private int page;
    }
    public record Stoppage(UUID loan,String number,String client,String product,LocalDate stopped,String stoppedBy,
                           String reason,String reference,LocalDate resumed,String requestedBy,String resumeReason,
                           String verifiedBy,int days) {}
    public record Report(String institution,String branch,List<Stoppage> rows,long stopped,long resumed,long open,boolean more) {}
    @Data public static class Command {
        private UUID key = UUID.randomUUID();
        private String reason, evidence, fingerprint;
        private boolean checked;
    }
    public static void require(boolean valid, String key) {
        if (!valid) throw new IllegalArgumentException("penalty.error." + key);
    }
}
