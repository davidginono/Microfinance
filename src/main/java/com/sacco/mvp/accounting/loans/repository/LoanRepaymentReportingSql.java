package com.sacco.mvp.accounting.loans.repository;

/** Historical amounts collectible immediately before a scoped ledger payment. */
public final class LoanRepaymentReportingSql {
    private LoanRepaymentReportingSql() {}

    // The caller supplies bounded, authorized rows as r. Replay earlier allocations
    // for legacy contracts because their accrual function reads today's exclusions.
    public static String dueBeforePayment() {
        return """
        left join lateral (
            select sum(d.principal_due) principal_due,sum(d.interest_due) interest_due from (
            select sum(case when i.due_date<=t.payment_date then i.principal-coalesce(p.principal,0) else 0 end) principal_due,
                sum(greatest(0,round(earned.amount,2)-coalesce(p.interest,0))) interest_due
            from loan_repayment_transactions t
            join loan_ledger_installments i on i.loan_application_id=t.loan_application_id
            join loan_ledgers ledger on ledger.loan_application_id=t.loan_application_id
            left join loan_ledger_installments previous on previous.loan_application_id=i.loan_application_id
                and previous.installment_number=i.installment_number-1
            left join loan_prepayment_terms terms on terms.loan_id=t.loan_application_id
            left join loan_monthly_interest_terms monthly on monthly.loan_id=t.loan_application_id
                and monthly.first_installment_number<=i.installment_number and monthly.effective_date<=t.payment_date
            cross join lateral (select coalesce(previous.due_date,ledger.disbursement_date) period_start) period
            left join lateral (
                select sum(s.sign*a.principal_amount) principal,
                    sum(s.sign*(a.interest_amount-a.interest_returned)) interest,
                    sum(s.sign*a.interest_excluded) excluded,
                    sum(s.sign*a.interest_excluded*loan_period_fraction(
                        greatest(coalesce(original.payment_date,prior.payment_date),period.period_start),
                        i.due_date,t.payment_date,terms.day_basis)) filter (where a.interest_excluded>0) rebate
                from loan_repayment_allocations a join loan_repayment_transactions prior on prior.id=a.transaction_id
                left join loan_repayment_transactions original on original.id=prior.reverses_transaction_id
                cross join lateral (select case when prior.kind in ('PAYMENT','SETTLEMENT','PAYOFF') then 1 else -1 end sign) s
                where a.installment_id=i.id and prior.loan_application_id=t.loan_application_id
                    and prior.sacco_id=t.sacco_id and prior.station_id=t.station_id
                    and prior.sequence<t.sequence and prior.payment_date<=t.payment_date
            ) p on true
            left join lateral (
                select sum(s.sign*a.amount) total,
                    sum(s.sign*(a.amount-a.future_amount+a.future_amount*case when terms.loan_id is null
                        then case when t.payment_date>=i.due_date then 1 else 0 end
                        else loan_period_fraction(greatest(coalesce(original.effective_date,w.effective_date),period.period_start),
                            i.due_date,t.payment_date,terms.day_basis) end)) accrued
                from loan_interest_waiver_part a join loan_interest_waiver w on w.id=a.waiver_id
                left join loan_interest_waiver original on original.id=w.reverses_id
                cross join lateral (select case when w.kind='WAIVER' then 1 else -1 end sign) s
                where a.installment_id=i.id and w.loan_id=t.loan_application_id
                    and w.sacco_id=t.sacco_id and w.station_id=t.station_id
                    and w.sequence<t.sequence and w.effective_date<=t.payment_date
            ) waived on true
            cross join lateral (
                select coalesce(loan_configured_interest(i.id,t.payment_date,t.sequence,true),
                    case when monthly.recorded_at<=t.posted_at then loan_interest_net_of_waivers(i.id,t.payment_date,t.sequence)
                    else greatest(0,least(i.interest-coalesce(p.excluded,0)-coalesce(waived.total,0),
                        (case when terms.loan_id is null then
                            case when i.due_date<=t.payment_date then i.interest-coalesce(p.excluded,0) else 0 end
                        else i.interest*loan_period_fraction(period.period_start,i.due_date,t.payment_date,terms.day_basis)
                            -coalesce(p.rebate,0) end)-coalesce(waived.accrued,0))) end) amount
            ) earned
            where t.id=r.transaction_id and t.loan_application_id=r.loan_application_id
                and t.sacco_id=:institution and t.station_id=:branch and t.kind='PAYMENT'
            union all
            select sum(case when c.due_date<=t.payment_date then c.principal-c.principal_paid else 0 end),
                   sum(c.interest-c.interest_paid-c.excluded)
            from loan_repayment_transactions t join loan_ledgers l on l.loan_application_id=t.loan_application_id
            cross join lateral loan_monthly_minimum_cycles(t.loan_application_id,t.payment_date,t.posted_at,'[]',t.sequence) c
            where t.id=r.transaction_id and t.loan_application_id=r.loan_application_id and l.monthly_principal_minimum is not null
                and t.sacco_id=:institution and t.station_id=:branch and t.kind='PAYMENT'
            ) d
        ) repayment_due on true
            """;
    }
}
