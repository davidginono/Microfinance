package com.sacco.mvp.accounting.bankdisbursement.repository;

import com.sacco.mvp.accounting.bankdisbursement.dto.BankDisbursements.*;
import com.sacco.mvp.security.AppUserPrincipal;
import java.sql.*;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.*;
import org.springframework.stereotype.Repository;

@Repository @RequiredArgsConstructor
public class BankDisbursementRepository {
    private final NamedParameterJdbcTemplate db;
    public String scopeLabel(AppUserPrincipal a){
        return db.queryForObject("""
            select i.sacco_name||' — '||coalesce(nullif(s.address_location,''),s.station_id)
            from registered_saccos i join sacco_stations s on s.sacco_id=i.sacco_id
            where s.sacco_id=:org and s.station_id=:branch
            """,scope(a),String.class);
    }
    private static MapSqlParameterSource scope(AppUserPrincipal a){
        return new MapSqlParameterSource("org",a.getSaccoId()).addValue("branch",a.getStationId());
    }
    private static final String REVERSAL="""
        exists(select 1 from gl_journal u where u.reverses_id=v.journal_id and u.sacco_id=v.sacco_id
           and u.station_id=v.station_id and u.state='POSTED' and u.posted_at<=:cutoff)
        """;
    private static final String SCOPE="""
         t.sacco_id=:org and t.station_id=:branch and t.recorded_at<=:cutoff and (t.superseded_at is null or t.superseded_at>:cutoff)
         and (cast(:officer as uuid) is null or
            (select bool_and(coalesce(portfolio_client_visible(t.sacco_id,t.station_id,a.borrower_party_id,:officer),false))
             from links link left join accountant_loan_post p
               on (p.id,p.sacco_id,p.station_id)=(link.posting_id,link.sacco_id,link.station_id)
             left join loan_applications a on (a.id,a.sacco_id,a.station_id)=(p.loan_id,t.sacco_id,t.station_id)
             where (link.transfer_id,link.revision,link.sacco_id,link.station_id)=(t.id,t.revision,t.sacco_id,t.station_id)))
        """;
    private static final String SOURCES="""
        select id,revision,sacco_id,station_id,account_id,reference,bank_date,recorded_at,superseded_at
          from bank_disbursement_transfer
        union all
        select id,0,sacco_id,station_id,account_id,coalesce(external_reference,''),effective_date,
          recorded_at,null::timestamptz from loan_disbursement_batch
        """;
    private static final String LINKS="""
        select transfer_id,revision,posting_id,sacco_id,station_id from bank_disbursement_link
        union all
        select batch_id,0,posting_id,sacco_id,station_id from loan_disbursement_batch_voucher
        """;
    private static final String SUMMARY="""
        select t.*,a.code||' — '||a.name account,x.n,x.total,x.reversed,x.first_voucher from selected t
        join gl_account a on a.id=t.account_id and a.sacco_id=t.sacco_id
        cross join lateral (select count(*) n,coalesce(sum(v.amount),0) total,min(v.number) first_voucher,coalesce(bool_or(
        """+REVERSAL+"""
            ),false) reversed from links l join bank_disbursement_pv v
            on (v.posting_id,v.sacco_id,v.station_id)=(l.posting_id,l.sacco_id,l.station_id)
            where v.money_account_id=t.account_id and (l.transfer_id,l.revision,l.sacco_id,l.station_id)=(t.id,t.revision,t.sacco_id,t.station_id)) x
        order by t.bank_date desc,t.id
        """;
    private static Summary summary(ResultSet r,int n)throws SQLException{
        return new Summary(r.getObject("id",UUID.class),r.getInt("revision"),r.getObject("account_id",UUID.class),r.getString("account"),
            r.getString("reference"),r.getObject("bank_date",LocalDate.class),
            r.getInt("n"),r.getBigDecimal("total"),r.getBoolean("reversed"),r.getString("first_voucher"));
    }
    private static final String FILTERED="select t.* from ("+SOURCES+") t where "+SCOPE+"""
        and t.bank_date between :from and :through and (cast(:account as uuid) is null or t.account_id=:account)
        and (strpos(lower(t.reference),lower(:q))>0 or (t.revision=0 and (
            strpos('bd-'||t.id::text,lower(:q))>0 or
            strpos((select 'bd-'||substring(min(v.number) from 4) from links l join bank_disbursement_pv v
                on (v.posting_id,v.sacco_id,v.station_id)=(l.posting_id,l.sacco_id,l.station_id)
                where v.money_account_id=t.account_id and (l.transfer_id,l.revision,l.sacco_id,l.station_id)=(t.id,t.revision,t.sacco_id,t.station_id)),lower(:q))>0
        )))
        """;
    private static MapSqlParameterSource parameters(AppUserPrincipal a,Filter f,UUID officer){
        return scope(a).addValue("officer",officer,java.sql.Types.OTHER).addValue("cutoff",f.cutoff()).addValue("from",f.from()).addValue("through",f.through())
            .addValue("account",f.accountId()).addValue("q",f.search());
    }
    public List<Summary> summaries(AppUserPrincipal actor,Filter f,int limit,int offset,UUID officer){
        return db.query("with links as ("+LINKS+"), selected as ("+FILTERED+" order by t.bank_date desc,t.id limit :limit offset :offset) "+SUMMARY,
            parameters(actor,f,officer).addValue("limit",limit).addValue("offset",offset),BankDisbursementRepository::summary);
    }
    public Totals totals(AppUserPrincipal actor,Filter f,UUID officer){
        return db.queryForObject("with links as ("+LINKS+"), selected as ("+FILTERED+") "+"""
            select count(*) batches,coalesce(sum(x.n),0) vouchers,coalesce(sum(x.payout),0) payout from selected t
            cross join lateral (select count(*) n,sum(v.amount) payout from links l join bank_disbursement_pv v
              on (v.posting_id,v.sacco_id,v.station_id)=(l.posting_id,l.sacco_id,l.station_id)
              where v.money_account_id=t.account_id and (l.transfer_id,l.revision,l.sacco_id,l.station_id)=(t.id,t.revision,t.sacco_id,t.station_id)) x
            """,parameters(actor,f,officer),(r,n)->new Totals(r.getLong("batches"),r.getLong("vouchers"),r.getBigDecimal("payout")));
    }
    public List<Account> accounts(AppUserPrincipal actor,String search,int page,UUID selected){
        return db.query("""
            select a.id,a.code||' — '||a.name label from gl_account a
            where a.sacco_id=:org and (cast(:id as uuid) is null or a.id=:id)
              and strpos(lower(a.code||' '||a.name),lower(:q))>0
              and (exists(select 1 from loan_disbursement_batch b where b.sacco_id=:org and b.station_id=:branch and b.account_id=a.id)
                or exists(select 1 from bank_disbursement_transfer h where h.sacco_id=:org and h.station_id=:branch and h.account_id=a.id))
            order by a.code,a.id limit 26 offset :offset
            """,scope(actor).addValue("id",selected).addValue("q",search).addValue("offset",page*25),
            (r,n)->new Account(r.getObject("id",UUID.class),r.getString("label")));
    }
    public Optional<Summary> summary(AppUserPrincipal a,UUID id,OffsetDateTime cutoff,UUID officer){
        return db.query("with links as ("+LINKS+"), selected as (select t.* from ("+SOURCES+") t where "+SCOPE+" and t.id=:id) "+SUMMARY,
            scope(a).addValue("officer",officer,java.sql.Types.OTHER).addValue("cutoff",cutoff).addValue("id",id),BankDisbursementRepository::summary).stream().findFirst();
    }
    private static Voucher voucher(ResultSet r,int n)throws SQLException{
        return new Voucher(r.getObject("posting_id",UUID.class),r.getObject("journal_id",UUID.class),r.getString("number"),
            r.getObject("effective_date",LocalDate.class),r.getString("loan_number"),r.getObject("recorded_loan_id",UUID.class),
            r.getString("client"),r.getBigDecimal("amount"),r.getBoolean("reversed"));
    }
    public List<Voucher> vouchers(AppUserPrincipal a,Summary t,OffsetDateTime cutoff,int limit,int offset){
        return db.query("with links as ("+LINKS+") select v.*,r.loan_id recorded_loan_id,"+REVERSAL+"""
            as reversed from links l join bank_disbursement_pv v
            on (v.posting_id,v.sacco_id,v.station_id)=(l.posting_id,l.sacco_id,l.station_id)
            join accountant_loan_post p on (p.id,p.sacco_id,p.station_id)=(v.posting_id,v.sacco_id,v.station_id)
            left join accountant_loan_record r on (r.loan_id,r.sacco_id,r.station_id)=(p.loan_id,p.sacco_id,p.station_id)
            where v.money_account_id=:moneyAccount and l.transfer_id=:id and l.revision=:revision and l.sacco_id=:org and l.station_id=:branch
            order by v.effective_date,v.number,v.posting_id limit :limit offset :offset
            """,scope(a).addValue("moneyAccount",t.accountId()).addValue("id",t.id()).addValue("revision",t.revision()).addValue("cutoff",cutoff)
            .addValue("limit",limit).addValue("offset",offset),BankDisbursementRepository::voucher);
    }
}
