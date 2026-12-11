package com.sacco.mvp.domain;

import java.time.LocalDate;

public enum RepaymentFrequency {
    WEEKLY(52, 7),
    BIWEEKLY(26, 14),
    MONTHLY(12, 31);

    private final int periodsPerYear;
    private final int maximumDays;

    RepaymentFrequency(int periodsPerYear, int maximumDays) {
        this.periodsPerYear = periodsPerYear;
        this.maximumDays = maximumDays;
    }

    public int periodsPerYear() { return periodsPerYear; }
    public int maximumDays() { return maximumDays; }

    public LocalDate advance(LocalDate anchor, long periods) {
        return this == MONTHLY ? anchor.plusMonths(periods) : anchor.plusDays(periods * maximumDays);
    }

    public static RepaymentFrequency forTenureUnit(String unit) {
        if ("WEEKS".equals(unit)) return WEEKLY;
        if ("BIWEEKS".equals(unit)) return BIWEEKLY;
        return null;
    }
}
