package com.sacco.mvp.service;

import com.sacco.mvp.domain.*;
import java.math.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.Map;

/** Explicit tenure for new quotes; whole-month compatibility fields are never the pricing source. */
public record LoanTenure(String unit, int value) {
    public LoanTenure {
        if (unit == null || !java.util.Set.of("DAYS", "WEEKS", "BIWEEKS", "MONTHS", "YEARS").contains(unit) || value < 1
            || value > (unit.equals("DAYS") ? 18250 : unit.equals("YEARS") ? 50 : 600))
            throw new IllegalArgumentException("recording.error.terms");
    }
    public static LoanTenure from(Map<String, ?> data, int legacyMonths) {
        return data == null || data.get("tenureUnit") == null ? new LoanTenure("MONTHS", legacyMonths)
            : new LoanTenure(String.valueOf(data.get("tenureUnit")), Integer.parseInt(String.valueOf(data.get("tenureValue"))));
    }
    public static LoanTenure fromSnapshot(Map<String, ?> data,int legacyMonths) {
        return data!=null && LoanAmortizationCalculator.VERSION.equals(data.get("calculationVersion"))
            ? from(data,legacyMonths) : new LoanTenure("MONTHS",legacyMonths);
    }
    public BigDecimal months() {
        return switch (unit) {
            case "DAYS" -> BigDecimal.valueOf(value * 12L).divide(BigDecimal.valueOf(365), MathContext.DECIMAL128);
            case "WEEKS", "BIWEEKS" -> BigDecimal.valueOf(value * 12L).divide(BigDecimal.valueOf(RepaymentFrequency.forTenureUnit(unit).periodsPerYear()), MathContext.DECIMAL128);
            case "YEARS" -> BigDecimal.valueOf(value * 12L);
            default -> BigDecimal.valueOf(value);
        };
    }
    public int compatibilityMonths() { return months().setScale(0, RoundingMode.CEILING).intValueExact(); }
    public int payments(RepaymentFrequency frequency) {
        var required = RepaymentFrequency.forTenureUnit(unit);
        if (required != null) {
            if (frequency != required) throw new IllegalArgumentException(required == RepaymentFrequency.WEEKLY
                ? "recording.error.weeklyFrequency" : "recording.error.biweeklyFrequency");
            return value;
        }
        // A day-denominated bi-weekly contract ends on its exact maturity, with a short first period if needed.
        if ("DAYS".equals(unit) && frequency == RepaymentFrequency.BIWEEKLY) {
            int count = (value + 13) / 14;
            if (count > LoanAmortizationCalculator.MAX_PAYMENTS) throw new IllegalArgumentException("recording.error.terms");
            return count;
        }
        int count = months().multiply(BigDecimal.valueOf(frequency.periodsPerYear()))
            .divide(BigDecimal.valueOf(12), 0, RoundingMode.CEILING).intValueExact();
        if (count > LoanAmortizationCalculator.MAX_PAYMENTS) throw new IllegalArgumentException("recording.error.terms");
        return count;
    }
    public static LoanTenure forProduct(LoanProductSetting product, String submittedUnit, Integer duration) {
        String unit = product.getResolvedTenureUnit();
        if (submittedUnit != null && !submittedUnit.isBlank() && !unit.equals(submittedUnit))
            throw new IllegalArgumentException("recording.error.tenureChanged");
        if (duration == null) throw new IllegalArgumentException("recording.error.terms");
        var tenure = new LoanTenure(unit, duration);
        tenure.validate(product);
        return tenure;
    }
    public void validate(LoanProductSetting p) {
        if (!unit.equals(p.getResolvedTenureUnit()) || value < p.getResolvedMinimumTenure() || value > p.getResolvedMaximumTenure())
            throw new IllegalArgumentException("recording.error.productLimits");
        payments(p.getResolvedRepaymentFrequency());
    }
    public BigDecimal flatInterest(BigDecimal principal, BigDecimal annualRate) {
        var required = RepaymentFrequency.forTenureUnit(unit);
        if (required != null)
            return principal.multiply(annualRate).multiply(BigDecimal.valueOf(value)).divide(BigDecimal.valueOf(required.periodsPerYear()), 2, RoundingMode.HALF_UP);
        return principal.multiply(annualRate).multiply(months()).divide(BigDecimal.valueOf(12), 2, RoundingMode.HALF_UP);
    }
    public LoanAmortizationCalculator.Result calculate(BigDecimal principal, BigDecimal annualRate, InterestMethod method,
                                                        RepaymentFrequency frequency, BigDecimal override, BigDecimal flat) {
        return calculate(principal, annualRate, method, frequency, override, flat, false);
    }
    public LoanAmortizationCalculator.Result calculate(BigDecimal principal, BigDecimal rate, InterestMethod method,
                                                        RepaymentFrequency frequency, BigDecimal override, BigDecimal flat, boolean wholeLoanRate) {
        int count = payments(frequency);
        BigDecimal effectiveRate = !wholeLoanRate && unit.equals("DAYS") ? rate.multiply(months()).multiply(BigDecimal.valueOf(frequency.periodsPerYear()))
            .divide(BigDecimal.valueOf(12L * count), MathContext.DECIMAL128) : rate;
        return LoanAmortizationCalculator.calculate(principal, count, effectiveRate, method, frequency, override, flat, wholeLoanRate);
    }
    public LocalDate firstDate(LocalDate start, RepaymentFrequency frequency) {
        if (!unit.equals("DAYS")) return frequency.advance(start, 1);
        int count = payments(frequency);
        if (frequency == RepaymentFrequency.BIWEEKLY) return start.plusDays(value - (count - 1L) * 14);
        return start.plusDays((value + count - 1L) / count);
    }
    public LocalDate end(LocalDate start) {
        return switch (unit) {
            case "DAYS" -> start.plusDays(value);
            case "WEEKS", "BIWEEKS" -> RepaymentFrequency.forTenureUnit(unit).advance(start, value);
            default -> start.plusMonths(compatibilityMonths());
        };
    }
    public LocalDate dueDate(LocalDate start, LocalDate first, RepaymentFrequency frequency, int number, int count) {
        var required = RepaymentFrequency.forTenureUnit(unit);
        if (required != null && (frequency != required || (start != null && !first.equals(required.advance(start, 1)))))
            throw new IllegalArgumentException(required == RepaymentFrequency.WEEKLY ? "recording.error.weeklyDate" : "recording.error.biweeklyDate");
        if (!unit.equals("DAYS")) return frequency.advance(first, number - 1L);
        if (frequency == RepaymentFrequency.BIWEEKLY) {
            if (!first.equals(firstDate(start, frequency))) throw new IllegalArgumentException("recording.error.date");
            return frequency.advance(first, number - 1L);
        }
        LocalDate last = end(start);
        long remaining = ChronoUnit.DAYS.between(first, last);
        if (remaining < count - 1L || (count == 1 && !first.equals(last))) throw new IllegalArgumentException("recording.error.date");
        return count == 1 ? first : first.plusDays(remaining * (number - 1L) / (count - 1L));
    }
    public void snapshot(Map<String,Object> data) { data.put("tenureUnit",unit); data.put("tenureValue",value); }
}
