package com.sacco.mvp.accounting.year.repository;

import com.sacco.mvp.accounting.year.dto.FinancialYearModels.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class FinancialYearRepository {
    private final JdbcTemplate jdbc;

    public void lockPolicy(String institution) {
        jdbc.query("select pg_advisory_xact_lock(hashtextextended('FINANCIAL_YEAR_POLICY/'||?,0))", r -> {}, institution);
    }

    public void lockManagement(String institution) {
        jdbc.query("select pg_advisory_xact_lock(hashtextextended('FINANCIAL_YEAR_MANAGEMENT/'||?,0))", r -> {}, institution);
    }

    public void lock(String institution,int year) {
        jdbc.query("select financial_year_lock(?,?,true)",r -> {},institution,year);
        jdbc.execute("set local statement_timeout='20s'");
    }

    public Policy policy(String institution) {
        return jdbc.query("""
            select first_year,policy_reference,earnings_account from financial_year_policy where sacco_id=?
            """,(r,n)->new Policy(r.getInt(1),r.getString(2),r.getObject(3,UUID.class)),institution)
            .stream().findFirst().orElse(null);
    }

    public List<Year> years(String institution,int page) {
        return jdbc.query("select * from financial_year where sacco_id=? order by year desc limit 26 offset ?",
            (r,n)->year(r),institution,page*25);
    }

    public Year year(String institution,int number) {
        return jdbc.query("select * from financial_year where sacco_id=? and year=?",(r,n)->year(r),institution,number)
            .stream().findFirst().orElse(null);
    }

    public Event event(String institution,int year,UUID key) {
        return jdbc.query("""
            select e.*,m.full_name from financial_year_event e join members m on m.id=e.actor_id
            where e.sacco_id=? and e.year=? and e.id=?
            """,(r,n)->event(r,true),institution,year,key).stream().findFirst().orElse(null);
    }

    public List<Event> history(String institution,int year,int page) {
        return jdbc.query("""
            select e.id,e.action,e.actor_id,m.full_name,e.reason,e.created_at,e.related_id
            from financial_year_event e join members m on m.id=e.actor_id
            where e.sacco_id=? and e.year=? order by e.created_at desc,e.id desc limit 26 offset ?
            """,(r,n)->event(r,false),institution,year,page*25);
    }

    public void initialize(String institution,int year,String reference,UUID equity,UUID actor) {
        jdbc.update("insert into financial_year_policy(sacco_id,first_year,policy_reference,earnings_account,created_by) values(?,?,?,?,?)",
            institution,year,reference,equity,actor);
    }

    public void open(String institution,int year) {
        jdbc.update("insert into financial_year(sacco_id,year,state) values(?,?,'OPEN')",institution,year);
    }

    public void transition(String institution,int year,String state,UUID review) {
        jdbc.update("update financial_year set state=?,review_id=?,revision=revision+1 where sacco_id=? and year=?",
            state,review,institution,year);
    }

    public boolean equityAccount(String institution,UUID account) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            select exists(select 1 from gl_account where sacco_id=? and id=? and type='EQUITY' and kind='POSTING' and active)
            """,Boolean.class,institution,account));
    }

    public boolean closedAfter(String institution,int year) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from financial_year where sacco_id=? and year>? and state='CLOSED')",
            Boolean.class,institution,year));
    }

    public void log(String institution,int year,Command command,UUID actor,UUID related,String snapshot,String fingerprint) {
        jdbc.update("""
            insert into financial_year_event(id,sacco_id,year,action,actor_id,reason,related_id,snapshot,fingerprint)
            values(?,?,?,?,?,?,?,?::jsonb,?)
            """,command.key(),institution,year,command.action().name(),actor,command.reason(),related,snapshot,fingerprint);
    }

    public boolean evidenceExists(String institution,int year,Evidence e,UUID actor) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            select exists(select 1 from financial_year_evidence where sacco_id=? and year=? and id=? and station_id=? and actor_id=?
              and (cash,bank,mobile,principal,reference)=(?,?,?,?,?)
              and document is not distinct from ?::bytea and adjustment_journal is not distinct from ?::uuid
              and earnings_journal is not distinct from ?::uuid)
            """,Boolean.class,institution,year,e.key(),e.branch(),actor,e.cash(),e.bank(),e.mobile(),e.principal(),
            e.reference(),e.document(),e.adjustment(),e.earnings()));
    }

    public void evidence(String institution,int year,Evidence e,UUID actor) {
        jdbc.update("""
            insert into financial_year_evidence(id,sacco_id,year,station_id,cash,bank,mobile,principal,reference,document,
                adjustment_journal,earnings_journal,actor_id) values(?,?,?,?,?,?,?,?,?,?,?,?,?)
            """,e.key(),institution,year,e.branch(),e.cash(),e.bank(),e.mobile(),e.principal(),e.reference(),
            e.document(),e.adjustment(),e.earnings(),actor);
    }

    public byte[] document(String institution,int year,UUID evidence) {
        return jdbc.query("select document from financial_year_evidence where sacco_id=? and year=? and id=?",
            (r,n)->r.getBytes(1),institution,year,evidence).stream().findFirst().orElse(null);
    }

    public boolean postedJournal(String institution,String branch,int year,UUID journal) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            select exists(select 1 from gl_journal where sacco_id=? and station_id=? and id=? and state='POSTED'
              and effective_date between ? and ? and not exists(select 1 from gl_journal r where r.reverses_id=gl_journal.id))
            """,Boolean.class,institution,branch,journal,LocalDate.of(year,1,1),LocalDate.of(year,12,31)));
    }

    public List<TrialLine> trial(String institution,int year) {
        return jdbc.query("""
            select j.station_id,a.code,a.name,a.type,a.purpose,
             coalesce(sum(l.debit-l.credit) filter(where j.effective_date<?),0) opening,
             coalesce(sum(l.debit) filter(where j.effective_date>=?),0) debit,
             coalesce(sum(l.credit) filter(where j.effective_date>=?),0) credit, sum(l.debit-l.credit) ending
            from gl_journal j join gl_journal_line l on (l.journal_id,l.sacco_id,l.station_id)=(j.id,j.sacco_id,j.station_id)
            join gl_account a on (a.id,a.sacco_id)=(l.account_id,l.sacco_id)
            where j.sacco_id=? and j.state='POSTED' and j.effective_date<=?
            group by j.station_id,a.code,a.name,a.type,a.purpose order by j.station_id,a.code limit 25001
            """,(r,n)->new TrialLine(r.getString(1),r.getString(2),r.getString(3),r.getString(4),r.getString(5),
                r.getBigDecimal(6),r.getBigDecimal(7),r.getBigDecimal(8),r.getBigDecimal(9)),
            LocalDate.of(year,1,1),LocalDate.of(year,1,1),LocalDate.of(year,1,1),institution,LocalDate.of(year,12,31));
    }

    public String ledgerVersion(String institution,int year) {
        return jdbc.queryForObject("""
            select count(*)::text||'/'||coalesce(max(posted_at)::text,'')
            from gl_journal where sacco_id=? and state='POSTED' and effective_date<=?
            """,String.class,institution,LocalDate.of(year,12,31));
    }

    public List<Branch> branches(String institution,int year,UUID equity) {
        return jdbc.query("""
            with p as (select ?::text institution,?::int year_number,?::date first_day,?::date last_day,?::uuid equity),
            ledger as (
              select j.station_id,
               coalesce(sum(l.debit-l.credit) filter(where a.purpose='CASH'),0) cash,
               coalesce(sum(l.debit-l.credit) filter(where a.purpose='BANK'),0) bank,
               coalesce(sum(l.debit-l.credit) filter(where a.purpose='MOBILE_MONEY'),0) mobile,
               coalesce(sum(l.debit-l.credit) filter(where a.purpose='LOAN_PRINCIPAL'),0) principal,
               count(*) filter(where a.type in ('INCOME','EXPENSE') and j.effective_date>=p.first_day) income_rows
              from p join gl_journal j on j.sacco_id=p.institution and j.state='POSTED' and j.effective_date<=p.last_day
              join gl_journal_line l on l.journal_id=j.id join gl_account a on a.id=l.account_id
              group by j.station_id
            ), bank_checks as (
              select t.station_id, t.debit=coalesce(sum(v.amount) filter(where
                    not exists(select 1 from gl_journal undo where undo.reverses_id=v.journal_id and undo.effective_date<=p.last_day)),0) tied
              from p join bank_disbursement_transfer t on t.sacco_id=p.institution
                 and t.bank_date between p.first_day and p.last_day and t.superseded_at is null
              left join bank_disbursement_link l on (l.transfer_id,l.revision)=(t.id,t.revision) and l.superseded_at is null
              left join bank_disbursement_pv v on v.posting_id=l.posting_id and v.effective_date<=p.last_day
              group by t.station_id,t.id,t.debit
            ), pending as (
              select j.station_id from p join gl_journal j on j.sacco_id=p.institution and j.state<>'POSTED'
               and j.effective_date between p.first_day and p.last_day
              union all select w.station_id from p join voucher_workflow w on w.sacco_id=p.institution
               and w.posting<>'POSTED' and w.approval not in ('WITHDRAWN','REJECTED')
               where exists(select 1 from voucher_workflow_item i where i.workflow_id=w.id
                 and i.form_json->>'effectiveDate' between p.first_day::text and p.last_day::text)
              union all select i.station_id from p join receipt_batch_item i on i.sacco_id=p.institution
               and i.payment_date between p.first_day and p.last_day and i.state<>'POSTED'
               join receipt_batch b on b.id=i.batch_id and b.state in ('VALIDATING','READY','POSTING','PARTIAL')
            )
            select s.station_id,coalesce(nullif(s.address_location,''),s.station_id) name,
             e.id evidence,e.reference,e.document is not null attachment,e.adjustment_journal,e.earnings_journal,
             coalesce(l.cash,0) cash,coalesce(l.bank,0) bank,coalesce(l.mobile,0) mobile,coalesce(l.principal,0) principal,
             e.cash checked_cash,e.bank checked_bank,e.mobile checked_mobile,e.principal checked_principal,
             (select count(*) from bank_checks b where b.station_id=s.station_id and b.tied) bank_matched,
             (select count(*) from bank_checks b where b.station_id=s.station_id and not b.tied) bank_unmatched,
             (select count(*) from pending w where w.station_id=s.station_id) pending,
             p.equity is null or (coalesce(l.income_rows,0)=0 and e.earnings_journal is null) or (
                 e.earnings_journal is not null and c.category='EARNINGS_TRANSFER'
                 and exists(select 1 from gl_journal_line gl where gl.journal_id=e.earnings_journal and gl.account_id=p.equity)
                 and not exists(select 1 from gl_journal j join gl_journal_line q on q.journal_id=j.id
                       join gl_account a on a.id=q.account_id
                       where j.sacco_id=p.institution and j.station_id=s.station_id and j.state='POSTED'
                        and j.effective_date between p.first_day and p.last_day and a.type in ('INCOME','EXPENSE')
                       group by q.account_id having sum(q.debit-q.credit)<>0)
             ) earnings_ready
            from p join sacco_stations s on s.sacco_id=p.institution left join ledger l on l.station_id=s.station_id
            left join lateral(select * from financial_year_evidence e where e.sacco_id=p.institution and e.year=p.year_number
                    and e.station_id=s.station_id order by e.created_at desc,e.id desc limit 1) e on true
            left join lateral(select category from statement_equity_classification c where c.sacco_id=p.institution
                   and c.journal_id=e.earnings_journal order by version desc limit 1) c on true
            where s.active or l.station_id is not null or exists(select 1 from pending w where w.station_id=s.station_id)
            order by s.station_id limit 501
            """,(r,n)->new Branch(r.getString(1),r.getString(2),r.getObject(3,UUID.class),r.getString(4),r.getBoolean(5),
                r.getObject(6,UUID.class),r.getObject(7,UUID.class),r.getBigDecimal(8),r.getBigDecimal(9),r.getBigDecimal(10),
                r.getBigDecimal(11),r.getBigDecimal(12),r.getBigDecimal(13),r.getBigDecimal(14),r.getBigDecimal(15),
                r.getLong(16),r.getLong(17),r.getLong(18),r.getBoolean(19)),institution,year,LocalDate.of(year,1,1),
            LocalDate.of(year,12,31),equity);
    }

    private static Year year(ResultSet r) throws SQLException {
        return new Year(r.getInt("year"),r.getString("state"),r.getInt("revision"),r.getObject("review_id",UUID.class));
    }

    private static Event event(ResultSet r,boolean payload) throws SQLException {
        return new Event(r.getObject("id",UUID.class),r.getString("action"),r.getObject("actor_id",UUID.class),
            r.getString("full_name"),r.getString("reason"),r.getObject("created_at",OffsetDateTime.class),
            r.getObject("related_id",UUID.class),payload?r.getString("snapshot"):null,payload?r.getString("fingerprint"):null);
    }
}
