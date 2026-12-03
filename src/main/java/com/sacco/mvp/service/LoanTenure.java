package com.sacco.mvp.service;

import com.sacco.mvp.domain.*;
import java.math.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.Map;

/** Explicit tenure for new quotes; whole-month compatibility fields are never the pricing source. */
public record LoanTenure(String unit, int value) {
    public LoanTenure {
        if (unit == null || !java.util.Set.of("DAYS", "WEEKS", "MONTHS", "YEARS").contains(unit) || value < 1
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
            case "WEEKS" -> BigDecimal.valueOf(value * 12L).divide(BigDecimal.valueOf(52), MathContext.DECIMAL128);
            case "YEARS" -> BigDecimal.valueOf(value * 12L);
            default -> BigDecimal.valueOf(value);
        };
    }
    public int compatibilityMonths() { return months().setScale(0, RoundingMode.CEILING).intValueExact(); }
    public int payments(RepaymentFrequency frequency) {
        if (unit.equals("WEEKS")) {
            if (frequency != RepaymentFrequency.WEEKLY) throw new IllegalArgumentException("recording.error.weeklyFrequency");
            return value;
        }
        int count = months().multiply(BigDecimal.valueOf(frequency == RepaymentFrequency.WEEKLY ? 52 : 12))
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
        if (unit.equals("WEEKS"))
            return principal.multiply(annualRate).multiply(BigDecimal.valueOf(value)).divide(BigDecimal.valueOf(52), 2, RoundingMode.HALF_UP);
        return principal.multiply(annualRate).multiply(months()).divide(BigDecimal.valueOf(12), 2, RoundingMode.HALF_UP);
    }
    public LoanAmortizationCalculator.Result calculate(BigDecimal principal, BigDecimal annualRate, InterestMethod method,
                                                        RepaymentFrequency frequency, BigDecimal override, BigDecimal flat) {
        return calculate(principal, annualRate, method, frequency, override, flat, false);
    }
    public LoanAmortizationCalculator.Result calculate(BigDecimal principal, BigDecimal rate, InterestMethod method,
                                                        RepaymentFrequency frequency, BigDecimal override, BigDecimal flat, boolean wholeLoanRate) {
        int count = payments(frequency);
        BigDecimal effectiveRate = !wholeLoanRate && unit.equals("DAYS") ? rate.multiply(months()).multiply(BigDecimal.valueOf(frequency == RepaymentFrequency.WEEKLY ? 52 : 12))
            .divide(BigDecimal.valueOf(12L * count), MathContext.DECIMAL128) : rate;
        return LoanAmortizationCalculator.calculate(principal, count, effectiveRate, method, frequency, override, flat, wholeLoanRate);
    }
    public LocalDate firstDate(LocalDate start,RepaymentFrequency frequency){return unit.equals("DAYS")?start.plusDays((value+payments(frequency)-1)/payments(frequency)):frequency==RepaymentFrequency.WEEKLY?start.plusWeeks(1):start.plusMonths(1);}
    public LocalDate end(LocalDate start) {
        return switch (unit) {
            case "DAYS" -> start.plusDays(value);
            case "WEEKS" -> start.plusWeeks(value);
            default -> start.plusMonths(compatibilityMonths());
        };
    }
    public LocalDate dueDate(LocalDate start, LocalDate first, RepaymentFrequency frequency, int number, int count) {
        if (unit.equals("WEEKS") && (frequency != RepaymentFrequency.WEEKLY || (start != null && !first.equals(start.plusWeeks(1)))))
            throw new IllegalArgumentException("recording.error.weeklyDate");
        if (!unit.equals("DAYS")) return frequency == RepaymentFrequency.WEEKLY ? first.plusWeeks(number - 1L) : first.plusMonths(number - 1L);
        LocalDate last = end(start);
        long remaining = ChronoUnit.DAYS.between(first, last);
        if (remaining < count - 1L || (count == 1 && !first.equals(last))) throw new IllegalArgumentException("recording.error.date");
        return count == 1 ? first : first.plusDays(remaining * (number - 1L) / (count - 1L));
    }
    public void snapshot(Map<String,Object> data) { data.put("tenureUnit",unit); data.put("tenureValue",value); }
}
