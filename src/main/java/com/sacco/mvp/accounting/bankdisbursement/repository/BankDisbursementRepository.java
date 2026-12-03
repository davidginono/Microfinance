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
    private static MapSqlParameterSource scope(AppUserPrincipal a){
        return new MapSqlParameterSource("org",a.getSaccoId()).addValue("branch",a.getStationId());
    }
    private static final String REVERSAL="""
        exists(select 1 from gl_journal u where u.reverses_id=v.journal_id and u.sacco_id=v.sacco_id
           and u.station_id=v.station_id and u.state='POSTED' and u.posted_at<=:cutoff)
        """;
    private static final String SCOPE=" t.sacco_id=:org and t.station_id=:branch and t.recorded_at<=:cutoff and (t.superseded_at is null or t.superseded_at>:cutoff) ";
    private static final String SOURCES="""
        select id,revision,sacco_id,station_id,account_id,reference,bank_date,debit,evidence,recorded_at,superseded_at
          from bank_disbursement_transfer
        union all
        select id,0,sacco_id,station_id,account_id,coalesce(external_reference,''),effective_date,
          null::numeric,null::varchar,recorded_at,null::timestamptz from loan_disbursement_batch
        """;
    private static final String LINKS="""
        select transfer_id,revision,posting_id,sacco_id,station_id from bank_disbursement_link
        union all
        select batch_id,0,posting_id,sacco_id,station_id from loan_disbursement_batch_voucher
        """;
    private static final String SUMMARY="""
        select t.*,a.code||' — '||a.name account,x.n,x.total,x.reversed from selected t
        join gl_account a on a.id=t.account_id and a.sacco_id=t.sacco_id
        cross join lateral (select count(*) n,coalesce(sum(v.amount),0) total,coalesce(bool_or(
        """+REVERSAL+"""
            ),false) reversed from links l join bank_disbursement_pv v
            on (v.posting_id,v.sacco_id,v.station_id)=(l.posting_id,l.sacco_id,l.station_id)
            where l.transfer_id=t.id and l.revision=t.revision) x
        order by t.bank_date desc,t.id
        """;
    private static Summary summary(ResultSet r,int n)throws SQLException{
        return new Summary(r.getObject("id",UUID.class),r.getInt("revision"),r.getObject("account_id",UUID.class),r.getString("account"),
            r.getString("reference"),r.getObject("bank_date",LocalDate.class),r.getBigDecimal("debit"),r.getString("evidence"),
            r.getInt("n"),r.getBigDecimal("total"),r.getBoolean("reversed"));
    }
    public List<Summary> summaries(AppUserPrincipal actor,Filter f,int limit,int offset){
        return db.query("with links as ("+LINKS+"), selected as (select t.* from ("+SOURCES+") t where "+SCOPE+"""
            and t.bank_date between :from and :through and (strpos(lower(t.reference),lower(:q))>0 or strpos('bd-'||t.id::text,lower(:q))>0)
            order by t.bank_date desc,t.id limit :limit offset :offset)
            """+SUMMARY,scope(actor).addValue("cutoff",f.cutoff()).addValue("from",f.from()).addValue("through",f.through())
            .addValue("q",f.search()).addValue("limit",limit).addValue("offset",offset),BankDisbursementRepository::summary);
    }
    public Optional<Summary> summary(AppUserPrincipal a,UUID id,OffsetDateTime cutoff){
        return db.query("with links as ("+LINKS+"), selected as (select t.* from ("+SOURCES+") t where "+SCOPE+" and t.id=:id) "+SUMMARY,
            scope(a).addValue("cutoff",cutoff).addValue("id",id),BankDisbursementRepository::summary).stream().findFirst();
    }
    private static Voucher voucher(ResultSet r,int n)throws SQLException{
        return new Voucher(r.getObject("posting_id",UUID.class),r.getObject("journal_id",UUID.class),r.getString("number"),
            r.getObject("effective_date",LocalDate.class),r.getString("loan_number"),r.getString("client"),r.getBigDecimal("amount"),r.getBoolean("reversed"));
    }
    public List<Voucher> vouchers(AppUserPrincipal a,Summary t,OffsetDateTime cutoff,int limit,int offset){
        return db.query("with links as ("+LINKS+") select v.*,"+REVERSAL+"""
            as reversed from links l join bank_disbursement_pv v
            on (v.posting_id,v.sacco_id,v.station_id)=(l.posting_id,l.sacco_id,l.station_id)
            where l.transfer_id=:id and l.revision=:revision and l.sacco_id=:org and l.station_id=:branch
            order by v.effective_date,v.number limit :limit offset :offset
            """,scope(a).addValue("id",t.id()).addValue("revision",t.revision()).addValue("cutoff",cutoff)
            .addValue("limit",limit).addValue("offset",offset),BankDisbursementRepository::voucher);
    }
}
