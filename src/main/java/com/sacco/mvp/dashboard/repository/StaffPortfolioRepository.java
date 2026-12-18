package com.sacco.mvp.dashboard.repository;

import com.sacco.mvp.dashboard.dto.StaffBoard.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.*;
import org.springframework.stereotype.Repository;
import java.sql.Types;
import java.time.LocalDate;
import java.util.*;

@Repository @RequiredArgsConstructor
public class StaffPortfolioRepository {
    private final NamedParameterJdbcTemplate jdbc;

    // One snapshot for the current calendar month and current balances. Contract accrual
    // follows the loan register. Settlement transfers are not cash collections.
    private static final String SUMMARY = """
        with loans as materialized (
          select a.id,a.station_id,a.status,a.disbursement_date,l.principal,l.principal_paid,
            l.monthly_principal_minimum, l.loan_application_id is null or l.principal<>a.amount
              or l.disbursement_date<>a.disbursement_date as missing
          from loan_applications a join sacco_stations s on s.sacco_id=a.sacco_id and s.station_id=a.station_id
          left join loan_ledgers l on l.loan_application_id=a.id and l.sacco_id=a.sacco_id and l.station_id=a.station_id
          where s.active and s.access_status='ACTIVE' and a.sacco_id=:org and (:all or a.station_id=:branch)
            and a.disbursement_date<=:today
            and portfolio_client_visible(a.sacco_id,a.station_id,a.borrower_party_id,:officer)
        ), balances as (
          select a.id,a.principal-a.principal_paid principal,d.interest,d.accrued,d.arrears,d.overdue,
            coalesce(f.outstanding,0)-coalesce(p.outstanding,0) fees,coalesce(p.outstanding,0) penalties,
            not a.missing and a.monthly_principal_minimum is null and d.interest is null incomplete
          from loans a
          left join loan_charge_balance f on f.loan_id=a.id and f.sacco_id=:org and f.station_id=a.station_id
          left join loan_penalty_balance p on p.loan_id=a.id
          left join lateral (
            select sum(i.due) interest,sum(i.earned) accrued,
              sum(i.unpaid) filter(where i.due_date<:today) arrears,
              bool_or(i.due_date<:today and i.unpaid>0) overdue
            from (
              select due_date,loan_interest_due(id,:today) due,loan_interest_unpaid(id,:today,false) earned,
                principal-principal_paid+interest-interest_paid-interest_excluded-interest_waived unpaid
              from loan_ledger_installments where loan_application_id=a.id
              union all
              select due_date,interest-interest_paid-excluded,interest-interest_paid-excluded,
                principal-principal_paid+interest-interest_paid-excluded
              from loan_monthly_minimum_cycles(a.id,:today) where a.monthly_principal_minimum is not null
            ) i
          ) d on true
          where a.status in ('DISBURSED','PAR','DEFAULTED')
        ), totals as (
          select count(*) active,count(*) filter(where overdue) overdue,
            (select count(*) from loans where missing) + count(*) filter(where incomplete) missing,
            coalesce(sum(principal),0) principal,coalesce(sum(interest),0) interest,coalesce(sum(accrued),0) accrued,
            coalesce(sum(fees),0) fees,coalesce(sum(penalties),0) penalties,coalesce(sum(arrears),0) arrears
          from balances
        ), movement as (
          select principal disbursed,0 collected,0 received from loans
            where disbursement_date>=:start and not missing
          union all
          select -q.amount,0,0 from loans a join loan_adjustment_request q on q.loan_id=a.id
            join loan_adjustment_decision d on d.request_id=q.id join gl_journal j on j.id=d.journal_id
            where q.kind='DISBURSEMENT_REVERSAL' and j.state='POSTED' and q.effective_date between :start and :today
          union all
          select 0,k.sign*t.principal_amount,k.sign*(t.interest_amount-t.interest_returned)
            from loans a join loan_repayment_transactions t on t.loan_application_id=a.id
              and t.sacco_id=:org and t.station_id=a.station_id
            cross join lateral (select case when t.kind in ('PAYMENT','PAYOFF') then 1 else -1 end sign) k
            where t.kind in ('PAYMENT','PAYOFF','REVERSAL','PAYOFF_UNDO') and t.payment_date between :start and :today
        ), activity as (
          select coalesce(sum(disbursed),0) disbursed,coalesce(sum(collected),0) collected,
            coalesce(sum(received),0) received from movement
        )
        select t.*,t.principal+t.interest+t.fees+t.penalties outstanding,x.*
        from totals t cross join activity x
        """;

    public Portfolio read(String org,String branch,boolean all,UUID officer,LocalDate today,String updated) {
        var args=new MapSqlParameterSource().addValue("org",org).addValue("branch",branch).addValue("all",all)
            .addValue("officer",officer,Types.OTHER).addValue("today",today).addValue("start",today.withDayOfMonth(1));
        return jdbc.query(SUMMARY,args,r->{
            if(!r.next())throw new IllegalStateException("Missing portfolio snapshot");
            long missing=r.getLong("missing");
            if(missing>0)return new Portfolio(today,r.getLong("active"),0,missing,null,null,null,null,null,null,null,null,null,null,officer!=null,updated);
            return new Portfolio(today,r.getLong("active"),r.getLong("overdue"),0,r.getString("principal"),
                r.getString("interest"),r.getString("accrued"),r.getString("fees"),r.getString("penalties"),
                r.getString("outstanding"),r.getString("arrears"),r.getString("disbursed"),
                r.getString("collected"),r.getString("received"),officer!=null,updated);
        });
    }
}
