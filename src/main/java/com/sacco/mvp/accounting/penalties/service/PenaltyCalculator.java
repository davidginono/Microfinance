package com.sacco.mvp.accounting.penalties.service;

import com.sacco.mvp.accounting.penalties.dto.Penalties.*;
import com.sacco.mvp.domain.RepaymentFrequency;
import java.math.*;
import java.time.LocalDate;
import java.util.*;
import static com.sacco.mvp.accounting.penalties.dto.Penalties.require;

/** Replays effective-dated ledger changes. An overdue spell ends on a zero balance. */
public final class PenaltyCalculator {
    private PenaltyCalculator() {}
    private static final BigDecimal ZERO = new BigDecimal("0.00");
    private static final int MAX_LINES = 10000;

    public static Proposal calculate(Loan loan, List<Instalment> schedule, List<Change> changes,
                                     Set<Period> charged, LocalDate through) {
        Terms terms = loan.agreement().terms();
        Map<Integer, NavigableMap<LocalDate, BigDecimal>> movements = new TreeMap<>();
        Map<Integer, List<Change>> byNumber = new HashMap<>();
        for (Change change : changes) byNumber.computeIfAbsent(change.number(), n -> new ArrayList<>()).add(change);
        for (Instalment row : schedule) {
            LocalDate starts = row.due().plusDays(1L + terms.graceDays());
            if (starts.isAfter(through)) continue;
            int key = terms.scope() == Scope.LOAN ? 0 : row.number();
            var timeline = movements.computeIfAbsent(key, n -> new TreeMap<>());
            timeline.merge(starts, base(terms, row.principal(), row.interest()), BigDecimal::add);
            for (Change change : byNumber.getOrDefault(row.number(), List.of())) {
                LocalDate date = change.date().isBefore(starts) ? starts : change.date();
                if (!date.isAfter(through)) timeline.merge(date,
                    base(terms, change.principal(), change.interest()).negate(), BigDecimal::add);
            }
        }
        List<Line> lines = new ArrayList<>();
        for (var entry : movements.entrySet()) {
            BigDecimal unpaid = ZERO;
            LocalDate start = null;
            NavigableMap<LocalDate,BigDecimal> balances = new TreeMap<>();
            for (var change : entry.getValue().entrySet()) {
                unpaid = unpaid.add(change.getValue());
                require(unpaid.signum() >= 0, "history");
                if (unpaid.signum() == 0) start = null;
                else if (start == null) start = change.getKey();
                balances.put(change.getKey(), unpaid);
            }
            if (start == null) continue;
            for (int i = 0; ; i++) {
                LocalDate date = loan.agreement().frequency() == RepaymentFrequency.WEEKLY
                    ? start.plusWeeks(i) : start.plusMonths(i);
                if (date.isAfter(through)) break;
                if ((loan.resumed() == null || !date.isBefore(loan.resumed()))
                    && !charged.contains(new Period(entry.getKey(),date))) {
                    BigDecimal base = balances.floorEntry(date).getValue();
                    BigDecimal amount = terms.method() == Method.FIXED ? terms.value()
                        : base.multiply(terms.value()).movePointLeft(2).setScale(2,RoundingMode.HALF_UP);
                    if (amount.signum() > 0) lines.add(new Line(entry.getKey(),date,base,amount));
                    require(lines.size() <= MAX_LINES, "history");
                }
                if (!terms.repeat()) break;
            }
        }
        lines.sort(Comparator.comparing(Line::date).thenComparingInt(Line::number));
        if (terms.cap() != null) {
            BigDecimal room = terms.cap().subtract(loan.posted());
            List<Line> limited = new ArrayList<>();
            for (Line line : lines) {
                if (room.signum() <= 0) break;
                BigDecimal amount = room.min(line.amount());
                limited.add(new Line(line.number(),line.date(),line.base(),amount));
                room = room.subtract(amount);
            }
            lines = limited;
        }
        return new Proposal(through,loan.sequence(),loan.charges(),loan.events(),List.copyOf(lines));
    }

    private static BigDecimal base(Terms terms, BigDecimal principal, BigDecimal interest) {
        return terms.basis() == Basis.PRINCIPAL ? principal : principal.add(interest);
    }
}
