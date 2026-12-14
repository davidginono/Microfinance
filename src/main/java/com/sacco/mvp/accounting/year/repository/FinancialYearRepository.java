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
        jdbc.update("insert into financial_year(sacco_id,year,state,earnings_account,review_required,bank_pdf_required) "+
            "select ?,?,'OPEN',case when y.year is null then p.earnings_account else y.earnings_account end,coalesce(y.review_required,true),coalesce(y.bank_pdf_required,false) "+
            "from financial_year_policy p left join financial_year y on y.sacco_id=p.sacco_id and y.year=? where p.sacco_id=?",institution,year,year-1,institution);
    }

    public void inheritReviewer(String institution,int year,UUID actor) {
        jdbc.update("""
            insert into workflow_reviewer_rule(sacco_id,workflow,context_key,staff_id,group_name,direct,reason,changed_by)
            select sacco_id,workflow,?,staff_id,group_name,direct,reason,? from workflow_reviewer_rule
            where sacco_id=? and workflow='YEAR_CLOSE' and station_id is null and context_key=?
            order by id desc limit 1
            """,Integer.toString(year),actor,institution,Integer.toString(year-1));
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
            insert into financial_year_event(id,sacco_id,year,action,actor_id,reason,related_id,snapshot,fingerprint,settings)
            values(?,?,?,?,?,?,?,?::jsonb,?,case when ? then jsonb_build_object('earningsAccount',?::uuid,'reviewRequired',?::boolean,'bankPdfRequired',?::boolean) end)
            """,command.key(),institution,year,command.action().name(),actor,command.reason(),related,snapshot,fingerprint,command.action()==Action.CONFIGURE,command.earningsAccount(),command.reviewRequired(),command.bankPdfRequired());
    }

    public boolean hasPendingPlan(String institution,String branch,int year,String hash) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            select exists(select 1 from (select request_key,plan_hash from financial_year_transfer where sacco_id=? and station_id=? and year=?
                 order by created_at desc,request_key desc limit 1) t join voucher_workflow w on w.request_key=t.request_key
                 where t.plan_hash=? and w.posting<>'POSTED' and w.approval not in ('REJECTED','WITHDRAWN'))
            """,Boolean.class,institution,branch,year,hash));
    }

    public List<Account> equityAccounts(String institution) {
        return jdbc.query("select id,code,name from gl_account where sacco_id=? and active and kind='POSTING' and type='EQUITY' order by code limit 2001",
            (r,n)->new Account(r.getObject(1,UUID.class),r.getString(2),r.getString(3)),institution);
    }

    public void configure(String institution,int year,UUID equity,boolean review,boolean pdf) {
        jdbc.update("update financial_year set earnings_account=?,review_required=?,bank_pdf_required=?,revision=revision+1 where sacco_id=? and year=?",
            equity,review,pdf,institution,year);
    }

    public boolean settingsMatch(String institution,int year,Command command) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            select settings=jsonb_build_object('earningsAccount',?::uuid,'reviewRequired',?::boolean,'bankPdfRequired',?::boolean)
            from financial_year_event where sacco_id=? and year=? and id=?
            """,Boolean.class,command.earningsAccount(),command.reviewRequired(),command.bankPdfRequired(),institution,year,command.key()));
    }

    public boolean evidenceExists(String institution,int year,Evidence e,UUID actor) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            select exists(select 1 from financial_year_evidence where sacco_id=? and year=? and id=? and station_id=? and actor_id=?
              and bank_postings=? and reference=? and document is not distinct from ?::bytea)
            """,Boolean.class,institution,year,e.key(),e.branch(),actor,e.bankPostings(),e.reference(),e.document()));
    }

    public void evidence(String institution,int year,Evidence e,Branch b,UUID actor) {
        jdbc.update("""
            insert into financial_year_evidence(id,sacco_id,year,station_id,cash,bank,mobile,principal,reference,document,
                bank_postings,actor_id) values(?,?,?,?,?,?,?,?,?,?,?,?)
            """,e.key(),institution,year,e.branch(),b.cash(),b.bank(),b.mobile(),b.principal(),e.reference(),e.document(),e.bankPostings(),actor);
    }

    public List<ClosingLine> closingLines(String institution,String branch,int year) {
        return jdbc.query("""
            select a.id,a.code,a.name,c.amount from financial_year_closing_lines(?,?,?) c
            join gl_account a on a.id=c.account_id order by a.code,a.id limit 501
            """,(r,n)->new ClosingLine(r.getObject(1,UUID.class),r.getString(2),r.getString(3),r.getBigDecimal(4)),institution,branch,year);
    }

    public boolean transferExists(String institution,String branch,int year,UUID key,UUID actor,String hash) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            select exists(select 1 from financial_year_transfer where sacco_id=? and station_id=? and year=? and request_key=? and actor_id=? and plan_hash=?)
            """,Boolean.class,institution,branch,year,key,actor,hash));
    }

    public void registerTransfer(String institution,String branch,int year,UUID key,UUID equity,UUID actor,String hash,String formHash) {
        jdbc.update("insert into financial_year_transfer(request_key,sacco_id,station_id,year,earnings_account,actor_id,plan_hash,form_hash) values(?,?,?,?,?,?,?,?)",
            key,institution,branch,year,equity,actor,hash,formHash);
    }

    public byte[] document(String institution,int year,UUID evidence) {
        return jdbc.query("select document from financial_year_evidence where sacco_id=? and year=? and id=?",
            (r,n)->r.getBytes(1),institution,year,evidence).stream().findFirst().orElse(null);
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
            with cutoff as (select ?::text institution,?::date last_day)
            select concat_ws('/',count(*),max(j.posted_at),
               (select count(*) from statement_equity_classification c join gl_journal g on g.id=c.journal_id,cutoff
                 where c.sacco_id=cutoff.institution and g.effective_date<=cutoff.last_day),
               (select coalesce(max(version),0) from statement_setup_version,cutoff where sacco_id=cutoff.institution),
               (select md5(string_agg(coalesce(a.current_version_id::text,a.id::text),',' order by a.id))
                  from gl_account a,cutoff where a.sacco_id=cutoff.institution))
            from gl_journal j,cutoff where j.sacco_id=cutoff.institution and j.state='POSTED' and j.effective_date<=cutoff.last_day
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
               count(*) filter(where a.purpose='BANK') bank_postings
              from p join gl_journal j on j.sacco_id=p.institution and j.state='POSTED' and j.effective_date<=p.last_day
              join gl_journal_line l on l.journal_id=j.id join gl_account a on a.id=l.account_id
              group by j.station_id
            ), nominal as (
              select j.station_id,l.account_id,sum(l.credit-l.debit) remaining,
                coalesce(sum(l.credit-l.debit) filter(where j.effective_date<p.first_day),0) prior
              from p join gl_journal j on j.sacco_id=p.institution and j.state='POSTED' and j.effective_date<=p.last_day
              join gl_journal_line l on l.journal_id=j.id join gl_account a on a.id=l.account_id
              where a.type in ('INCOME','EXPENSE') group by j.station_id,l.account_id
            ), totals as (
              select station_id,bool_and(remaining=0 and prior=0) cleared,sum(remaining-prior) surplus from nominal group by station_id
            ), equity_journals as (
              select j.id,j.station_id,j.source_reference,bool_and(a.id=p.equity) filter(where a.type='EQUITY') uses_earnings
              from p join gl_journal j on j.sacco_id=p.institution and j.state='POSTED'
                and j.effective_date between p.first_day and p.last_day and j.reverses_id is null
              join gl_journal_line l on l.journal_id=j.id join gl_account a on a.id=l.account_id
              where not exists(select 1 from gl_journal r where r.reverses_id=j.id and r.effective_date<=p.last_day)
              group by j.id,j.station_id,j.source_reference
              having bool_or(a.type='EQUITY') and bool_or(a.type in ('INCOME','EXPENSE'))
                 and bool_and(a.type in ('EQUITY','INCOME','EXPENSE'))
            ), transfers as (
              select j.station_id,max(j.source_reference) filter(where c.category='EARNINGS_TRANSFER') number,
                bool_and(case when c.category='EARNINGS_TRANSFER' then coalesce(j.uses_earnings,false)
                              else coalesce(c.category<>'UNCLASSIFIED',false) and t.request_key is null end) correct
              from equity_journals j cross join p
              left join lateral(select category from statement_equity_classification c where c.sacco_id=p.institution and c.journal_id=j.id
                   order by version desc limit 1) c on true
              left join accounting_voucher v on v.journal_id=j.id left join financial_year_transfer t on t.request_key=v.request_key
              group by j.station_id
            ), latest_request as (
              select distinct on(t.station_id) t.station_id,t.request_key from p join financial_year_transfer t
                 on t.sacco_id=p.institution and t.year=p.year_number order by t.station_id,t.created_at desc,t.request_key desc
            ), pending as (
              select j.station_id,j.source_reference reference from p join gl_journal j on j.sacco_id=p.institution and j.state<>'POSTED'
               and j.effective_date between p.first_day and p.last_day
              union all select w.station_id,w.number from p join voucher_workflow w on w.sacco_id=p.institution
               and w.posting<>'POSTED' and w.approval not in ('WITHDRAWN','REJECTED')
               where not exists(select 1 from financial_year_transfer t where t.request_key=w.request_key
                 and not exists(select 1 from latest_request latest where latest.request_key=t.request_key))
               and exists(select 1 from voucher_workflow_item i where i.workflow_id=w.id
                 and i.form_json->>'effectiveDate' between p.first_day::text and p.last_day::text)
              union all select i.station_id,b.title from p join receipt_batch_item i on i.sacco_id=p.institution
               and i.payment_date between p.first_day and p.last_day and i.state<>'POSTED'
               join receipt_batch b on b.id=i.batch_id and b.state in ('VALIDATING','READY','POSTING','PARTIAL')
            )
            select s.station_id,coalesce(nullif(s.address_location,''),s.station_id) name,
             e.id evidence,e.reference,e.document is not null attachment,e.adjustment_journal,e.earnings_journal,
             coalesce(l.cash,0) cash,coalesce(l.bank,0) bank,coalesce(l.mobile,0) mobile,coalesce(l.principal,0) principal,
             e.cash checked_cash,e.bank checked_bank,e.mobile checked_mobile,e.principal checked_principal,
             (select count(*) from pending w where w.station_id=s.station_id) pending,
             coalesce(t.cleared,true) and coalesce(x.correct,true) earnings_ready,coalesce(l.bank_postings,0) bank_postings,
             coalesce(e.bank_postings=coalesce(l.bank_postings,0),false) and (not fy.bank_pdf_required or e.document is not null) bank_confirmed,case when e.bank_postings is not null then m.full_name end full_name,e.created_at,
             coalesce(t.surplus,0) surplus,x.number,v.id pending_transfer,
             (select string_agg(ref.reference,', ' order by ref.reference) from
               (select distinct w.reference from pending w where w.station_id=s.station_id order by w.reference limit 5) ref) pending_refs
            from p join financial_year fy on fy.sacco_id=p.institution and fy.year=p.year_number
            join sacco_stations s on s.sacco_id=p.institution left join ledger l on l.station_id=s.station_id
            left join totals t on t.station_id=s.station_id left join transfers x on x.station_id=s.station_id
            left join latest_request latest on latest.station_id=s.station_id
            left join voucher_workflow v on v.request_key=latest.request_key and v.sacco_id=p.institution and v.station_id=s.station_id
               and v.posting<>'POSTED' and v.approval not in ('WITHDRAWN','REJECTED')
            left join lateral(select * from financial_year_evidence e where e.sacco_id=p.institution and e.year=p.year_number
                    and e.station_id=s.station_id order by e.created_at desc,e.id desc limit 1) e on true
            left join members m on m.id=e.actor_id
            where s.active or l.station_id is not null or exists(select 1 from pending w where w.station_id=s.station_id)
            order by s.station_id limit 501
            """,(r,n)->new Branch(r.getString(1),r.getString(2),r.getObject(3,UUID.class),r.getString(4),r.getBoolean(5),
                r.getObject(6,UUID.class),r.getObject(7,UUID.class),r.getBigDecimal(8),r.getBigDecimal(9),r.getBigDecimal(10),
                r.getBigDecimal(11),r.getBigDecimal(12),r.getBigDecimal(13),r.getBigDecimal(14),r.getBigDecimal(15),
                0,0,r.getLong("pending"),r.getBoolean("earnings_ready"),r.getLong("bank_postings"),r.getBoolean("bank_confirmed"),
                r.getString("full_name"),r.getObject("created_at",OffsetDateTime.class),r.getBigDecimal("surplus"),r.getString("number"),r.getObject("pending_transfer",UUID.class),r.getString("pending_refs")),institution,year,LocalDate.of(year,1,1),
            LocalDate.of(year,12,31),equity);
    }

    private static Year year(ResultSet r) throws SQLException {
        return new Year(r.getInt("year"),r.getString("state"),r.getInt("revision"),r.getObject("review_id",UUID.class),r.getObject("earnings_account",UUID.class),r.getBoolean("review_required"),r.getBoolean("bank_pdf_required"));
    }

    private static Event event(ResultSet r,boolean payload) throws SQLException {
        return new Event(r.getObject("id",UUID.class),r.getString("action"),r.getObject("actor_id",UUID.class),
            r.getString("full_name"),r.getString("reason"),r.getObject("created_at",OffsetDateTime.class),
            r.getObject("related_id",UUID.class),payload?r.getString("snapshot"):null,payload?r.getString("fingerprint"):null);
    }
}
