package com.sacco.mvp.service;

import com.sacco.mvp.domain.InterestMethod;
import com.sacco.mvp.domain.RepaymentFrequency;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Contract payment estimates; dated contracts and posted payments remain separate records. */
public final class LoanAmortizationCalculator {
    public static final String VERSION = "DECIMAL_PERIODIC_V1";
    public static final int MAX_PAYMENTS = 600;
    private static final MathContext PRECISION = MathContext.DECIMAL128;
    private static final BigDecimal ZERO = new BigDecimal("0.00");

    private LoanAmortizationCalculator() {}

    /** Earned fraction of a fixed contractual period; the effective payment day is excluded. */
    public static BigDecimal periodFraction(java.time.LocalDate start, java.time.LocalDate end,
                                           java.time.LocalDate asOf, com.sacco.mvp.domain.LoanPrepaymentTerms.DayBasis basis) {
        if(start==null || end==null || asOf==null || !end.isAfter(start)) throw new IllegalArgumentException("prepayment.error.schedule");
        if(!asOf.isAfter(start)) return BigDecimal.ZERO;
        if(!asOf.isBefore(end)) return BigDecimal.ONE;
        long denominator=Math.max(1,periodDays(start,end,basis)), numerator=periodDays(start,asOf,basis);
        return BigDecimal.valueOf(numerator).divide(BigDecimal.valueOf(denominator),PRECISION).min(BigDecimal.ONE).max(BigDecimal.ZERO);
    }
    private static long periodDays(java.time.LocalDate a,java.time.LocalDate b,com.sacco.mvp.domain.LoanPrepaymentTerms.DayBasis basis) {
        if(basis==com.sacco.mvp.domain.LoanPrepaymentTerms.DayBasis.ACTUAL_PERIOD) return java.time.temporal.ChronoUnit.DAYS.between(a,b);
        int from=Math.min(a.getDayOfMonth(),30),to=Math.min(b.getDayOfMonth(),30);
        return Math.max(0,(b.getYear()-a.getYear())*360L+(b.getMonthValue()-a.getMonthValue())*30L+to-from);
    }
    /** Pro-rata cents are assigned deterministically; the last positive row receives the residual. */
    public static List<BigDecimal> allocateAdvance(BigDecimal amount,List<BigDecimal> remaining,
                              com.sacco.mvp.domain.LoanPrepaymentTerms.Schedule order) {
        amount=exactMoney(amount,"Prepaid principal");
        if(amount.signum()<0 || amount.compareTo(remaining.stream().reduce(ZERO,BigDecimal::add))>0)throw new IllegalArgumentException("repayment.error.advance");
        var result=new ArrayList<BigDecimal>(java.util.Collections.nCopies(remaining.size(),ZERO));
        BigDecimal left=amount,total=remaining.stream().reduce(ZERO,BigDecimal::add);
        for(int n=0;n<remaining.size();n++){
            int i=order==com.sacco.mvp.domain.LoanPrepaymentTerms.Schedule.LAST_INSTALMENTS?remaining.size()-1-n:n;
            BigDecimal take=order==com.sacco.mvp.domain.LoanPrepaymentTerms.Schedule.PRO_RATA && total.signum()>0
                ?amount.multiply(remaining.get(i)).divide(total,2,RoundingMode.DOWN):left.min(remaining.get(i));
            result.set(i,take);left=left.subtract(take);
        }
        for(int i=result.size()-1;i>=0 && left.signum()>0;i--){var take=left.min(remaining.get(i).subtract(result.get(i)));result.set(i,result.get(i).add(take));left=left.subtract(take);}
        return List.copyOf(result);
    }
    public static BigDecimal prepaidInterestReduction(BigDecimal contractualInterest,BigDecimal principalPrepaid,
                                                      BigDecimal principalBasis,BigDecimal unusedFraction,BigDecimal limit) {
        if(principalBasis.signum()<=0 || principalPrepaid.signum()<=0) return ZERO;
        return contractualInterest.multiply(principalPrepaid).divide(principalBasis,PRECISION)
            .multiply(unusedFraction).setScale(2,RoundingMode.HALF_UP).min(limit).max(ZERO);
    }

    public static final String MONTHLY_MINIMUM_VERSION = "MONTHLY_MINIMUM_V1";

    public static final String OPEN_ENDED_VERSION = "OPEN_ENDED_V2";

    public static boolean isOpenEnded(Map<String, ?> terms) {
        var version = terms.get("calculationVersion");
        return OPEN_ENDED_VERSION.equals(version) || MONTHLY_MINIMUM_VERSION.equals(version);
    }

    public static RepaymentFrequency openEndedFrequency(Map<String, ?> terms) {
        return MONTHLY_MINIMUM_VERSION.equals(terms.get("calculationVersion")) ? RepaymentFrequency.MONTHLY
            : RepaymentFrequency.valueOf(String.valueOf(terms.get("repaymentFrequency")));
    }

    public static Map<String,Object> monthlyMinimumTerms(com.sacco.mvp.domain.LoanProductSetting product,
            BigDecimal principal,BigDecimal minimum) {
        var frequency = product.getResolvedRepaymentFrequency();
        var quote = openEndedQuote(principal, minimum, product.getInterestRate(), product.getInterestAccrualMode(), frequency);
        return Map.of("calculationVersion",OPEN_ENDED_VERSION,"principalAmount",principal,
            "monthlyPrincipalMinimum",minimum,"interestRate",product.getInterestRate(),"interestMethod",product.getInterestMethod().name(),
            "repaymentFrequency",frequency.name(),"accrualMode",product.getInterestAccrualMode().name(),
            "payoffInterest",product.getEarlyPayoffInterest().name(),"periodicRepaymentAmount",quote.installment());
    }

    public static Result openEndedQuote(BigDecimal principal, BigDecimal minimum, BigDecimal annualRate,
                                           com.sacco.mvp.domain.InterestAccrualMode mode, RepaymentFrequency frequency) {
        if (principal == null || principal.signum() <= 0 || minimum == null || minimum.scale() > 2 || minimum.signum() <= 0 || minimum.compareTo(principal) > 0
                || mode == null || annualRate == null || annualRate.signum() < 0) {
            throw new IllegalArgumentException("minimumLoan.error.minimum");
        }
        BigDecimal annualInterest = principal.multiply(annualRate);
        BigDecimal firstPeriod = mode == com.sacco.mvp.domain.InterestAccrualMode.DAILY
            ? annualInterest.multiply(BigDecimal.valueOf(frequency.maximumDays())).divide(BigDecimal.valueOf(365), PRECISION)
            : annualInterest.divide(BigDecimal.valueOf(frequency.periodsPerYear()), PRECISION);
        BigDecimal estimatedPayment = minimum.add(firstPeriod).setScale(2, RoundingMode.HALF_UP);
        return new Result(estimatedPayment, estimatedPayment, null, null, List.of());
    }

    public static Result estimate(BigDecimal principal, Integer months, Map<String, Object> snapshot) {
        if (isOpenEnded(snapshot)) {
            return openEndedQuote(principal, decimal(snapshot.get("monthlyPrincipalMinimum"), null),
                decimal(snapshot.get("interestRate"), null), com.sacco.mvp.domain.InterestAccrualMode.valueOf(
                    String.valueOf(snapshot.get("accrualMode"))), openEndedFrequency(snapshot));
        }
        boolean current = VERSION.equals(snapshot.get("calculationVersion"));
        RepaymentFrequency frequency = current
            ? RepaymentFrequency.valueOf(String.valueOf(snapshot.get("repaymentFrequency"))) : RepaymentFrequency.MONTHLY;
        InterestMethod method = snapshot.get("interestMethod") == null ? InterestMethod.FLAT_RATE
            : InterestMethod.valueOf(String.valueOf(snapshot.get("interestMethod")));
        BigDecimal rate = decimal(snapshot.get("interestRate"), BigDecimal.ZERO);
        BigDecimal flat = decimal(snapshot.get("interestAmount"), flatInterest(principal, rate, months));
        BigDecimal legacyPayment = !current && method == InterestMethod.REDUCING_BALANCE
            ? decimal(snapshot.get("monthlyRepaymentAmount"), null) : null;
        return LoanTenure.fromSnapshot(snapshot, months).calculate(principal, rate, method, frequency, legacyPayment, flat, usesWholeLoanReducingRate(snapshot));
    }

    public static boolean usesWholeLoanReducingRate(Map<String, Object> snapshot) {
        return VERSION.equals(snapshot.get("calculationVersion")) && "CUSTOM".equals(snapshot.get("loanMode")) && "WHOLE_LOAN".equals(snapshot.get("interestBasis"))
            && "REDUCING_BALANCE".equals(snapshot.get("interestMethod"));
    }

    private static BigDecimal decimal(Object value, BigDecimal fallback) {
        return value == null ? fallback : new BigDecimal(String.valueOf(value));
    }

    public static int numberOfPayments(int months, RepaymentFrequency frequency) {
        if (months < 1 || months > MAX_PAYMENTS || frequency == null) {
            throw new IllegalArgumentException("Select a valid repayment period and frequency.");
        }
        int payments = (months * frequency.periodsPerYear() + 11) / 12;
        validatePayments(payments);
        return payments;
    }

    public static BigDecimal monthlyEquivalent(BigDecimal installment, RepaymentFrequency frequency) {
        if (installment == null || installment.signum() < 0 || frequency == null) {
            throw new IllegalArgumentException("A valid instalment and repayment frequency are required.");
        }
        return installment.multiply(BigDecimal.valueOf(frequency.periodsPerYear())).divide(BigDecimal.valueOf(12), 2, RoundingMode.UP);
    }

    public static BigDecimal flatInterest(BigDecimal principal, BigDecimal annualRate, int months) {
        return principal.multiply(annualRate).multiply(BigDecimal.valueOf(months))
            .divide(BigDecimal.valueOf(12), 2, RoundingMode.HALF_UP);
    }

    public static BigDecimal monthlyEquivalent(BigDecimal maximumPayment, int payments, BigDecimal tenureMonths) {
        validatePayments(payments);
        if (maximumPayment == null || maximumPayment.signum() <= 0 || tenureMonths == null || tenureMonths.signum() <= 0) {
            throw new IllegalArgumentException("Valid payment amounts and a repayment period are required for affordability.");
        }
        return maximumPayment.multiply(BigDecimal.valueOf(payments)).divide(tenureMonths, 2, RoundingMode.UP);
    }

    public static BigDecimal annuity(BigDecimal principal, BigDecimal periodicRate, int payments) {
        validatePayments(payments);
        if (periodicRate.signum() == 0) {
            return principal.divide(BigDecimal.valueOf(payments), 2, RoundingMode.HALF_UP);
        }
        BigDecimal factor = BigDecimal.ONE.add(periodicRate, PRECISION).pow(payments, PRECISION);
        return principal.multiply(periodicRate, PRECISION).multiply(factor, PRECISION)
            .divide(factor.subtract(BigDecimal.ONE, PRECISION), 2, RoundingMode.HALF_UP);
    }

    public static Result calculate(BigDecimal principal, int payments, BigDecimal annualRate,
                                   InterestMethod method, RepaymentFrequency frequency,
                                   BigDecimal installmentOverride, BigDecimal flatInterest) {
        return calculate(principal, payments, annualRate, method, frequency, installmentOverride, flatInterest, false);
    }

    /** Whole-loan reducing rates are divided by the actual scheduled payment count. */
    public static Result calculate(BigDecimal principal, int payments, BigDecimal rateValue,
                                   InterestMethod method, RepaymentFrequency frequency,
                                   BigDecimal installmentOverride, BigDecimal flatInterest, boolean wholeLoanRate) {
        validatePayments(payments);
        principal = exactMoney(principal, "Loan amount");
        if (principal.signum() <= 0 || principal.precision() > 19) {
            throw new IllegalArgumentException("Loan amount must be positive and within the supported range.");
        }
        if (rateValue == null || rateValue.signum() < 0 || rateValue.compareTo(new BigDecimal("100")) > 0
            || method == null || frequency == null || (wholeLoanRate && method != InterestMethod.REDUCING_BALANCE)) {
            throw new IllegalArgumentException("Valid interest terms and repayment frequency are required.");
        }
        BigDecimal rate = rateValue.divide(BigDecimal.valueOf(wholeLoanRate ? payments : frequency.periodsPerYear()), PRECISION);
        BigDecimal totalFlatInterest = method == InterestMethod.FLAT_RATE ? exactMoney(flatInterest, "Flat interest") : ZERO;
        if (totalFlatInterest.signum() < 0) {
            throw new IllegalArgumentException("Interest cannot be negative.");
        }
        BigDecimal base = installmentOverride == null
            ? (method == InterestMethod.REDUCING_BALANCE ? annuity(principal, rate, payments)
                : principal.add(totalFlatInterest).divide(BigDecimal.valueOf(payments), 2, RoundingMode.HALF_UP))
            : exactMoney(installmentOverride, "Instalment");
        if (base.signum() <= 0) {
            throw new IllegalArgumentException("Loan amount is too small for the selected number of payments.");
        }

        BigDecimal remaining = principal;
        BigDecimal interestAllocated = ZERO;
        BigDecimal flatBase = totalFlatInterest.divide(BigDecimal.valueOf(payments), 2, RoundingMode.DOWN);
        BigDecimal totalInterest = ZERO;
        BigDecimal totalRepayment = ZERO;
        BigDecimal maximumPayment = ZERO;
        List<Installment> rows = new ArrayList<>(payments);
        for (int number = 1; number <= payments; number++) {
            boolean last = number == payments;
            BigDecimal interest = method == InterestMethod.REDUCING_BALANCE
                ? remaining.multiply(rate).setScale(2, RoundingMode.HALF_UP)
                : (last ? totalFlatInterest.subtract(interestAllocated) : flatBase);
            BigDecimal capital = last ? remaining : base.subtract(interest);
            if (capital.signum() <= 0 || (!last && capital.compareTo(remaining) >= 0)) {
                throw new IllegalArgumentException("Instalments must repay principal without settling before the final payment. Review the amount and period.");
            }
            BigDecimal payment = capital.add(interest);
            remaining = remaining.subtract(capital);
            interestAllocated = interestAllocated.add(interest);
            totalInterest = totalInterest.add(interest);
            totalRepayment = totalRepayment.add(payment);
            maximumPayment = maximumPayment.max(payment);
            rows.add(new Installment(number, payment, capital, interest, remaining));
        }
        return new Result(base, maximumPayment, totalInterest, totalRepayment, List.copyOf(rows));
    }

    private static BigDecimal exactMoney(BigDecimal amount, String label) {
        if (amount == null) {
            throw new IllegalArgumentException(label + " is required.");
        }
        try {
            return amount.setScale(2, RoundingMode.UNNECESSARY);
        } catch (ArithmeticException ex) {
            throw new IllegalArgumentException(label + " must have at most two decimal places.");
        }
    }

    private static void validatePayments(int payments) {
        if (payments < 1 || payments > MAX_PAYMENTS) {
            throw new IllegalArgumentException("The repayment schedule must contain 1 to 600 payments.");
        }
    }

    public record Installment(int number, BigDecimal amount, BigDecimal principal, BigDecimal interest,
                              BigDecimal remainingPrincipal) {}

    public record Result(BigDecimal installment, BigDecimal maximumInstallment, BigDecimal totalInterest,
                         BigDecimal totalRepayment, List<Installment> rows) {}
}
