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
    // OTHER under the fixed Cash and Bank family is selectable explicitly. Names never establish eligibility.
    private static final String ACCOUNTS="""
        select a.id,a.code||' — '||a.name label from gl_account a where a.sacco_id=:org
        and a.type='ASSET' and a.kind='POSTING' and (a.purpose='BANK' or a.purpose='OTHER' and exists
            (select 1 from gl_cash_bank_group g where g.id=a.parent_id and g.sacco_id=a.sacco_id))
        """;
    public List<Choice> accounts(AppUserPrincipal a,String search,int page){
        return db.query(ACCOUNTS+" and strpos(lower(a.code||' '||a.name),lower(:q))>0 order by a.code,a.id limit 26 offset :offset",
            scope(a).addValue("q",search).addValue("offset",page*25),(r,n)->new Choice(r.getObject(1,UUID.class),r.getString(2)));
    }
    public Optional<Choice> account(AppUserPrincipal a,UUID id){
        return db.query(ACCOUNTS+" and a.id=:account",scope(a).addValue("account",id),(r,n)->new Choice(r.getObject(1,UUID.class),r.getString(2))).stream().findFirst();
    }
    private static final String REVERSAL="""
        exists(select 1 from gl_journal u where u.reverses_id=v.journal_id and u.sacco_id=v.sacco_id
           and u.station_id=v.station_id and u.state='POSTED' and u.posted_at<=:cutoff)
        """;
    private static final String SCOPE=" t.sacco_id=:org and t.station_id=:branch and t.recorded_at<=:cutoff and (t.superseded_at is null or t.superseded_at>:cutoff) ";
    private static final String SUMMARY="""
        select t.*,a.code||' — '||a.name account,x.n,x.total,x.reversed from selected t
        join gl_account a on a.id=t.account_id and a.sacco_id=t.sacco_id
        cross join lateral (select count(*) n,coalesce(sum(v.amount),0) total,coalesce(bool_or(
        """+REVERSAL+"""
            ),false) reversed from bank_disbursement_link l join bank_disbursement_pv v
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
        return db.query("with selected as (select t.* from bank_disbursement_transfer t where "+SCOPE+"""
            and t.bank_date between :from and :through and strpos(lower(t.reference),lower(:q))>0
            order by t.bank_date desc,t.id limit :limit offset :offset)
            """+SUMMARY,scope(actor).addValue("cutoff",f.cutoff()).addValue("from",f.from()).addValue("through",f.through())
            .addValue("q",f.search()).addValue("limit",limit).addValue("offset",offset),BankDisbursementRepository::summary);
    }
    public Optional<Summary> summary(AppUserPrincipal a,UUID id,OffsetDateTime cutoff){
        return db.query("with selected as (select t.* from bank_disbursement_transfer t where "+SCOPE+" and t.id=:id) "+SUMMARY,
            scope(a).addValue("cutoff",cutoff).addValue("id",id),BankDisbursementRepository::summary).stream().findFirst();
    }
    private static Voucher voucher(ResultSet r,int n)throws SQLException{
        return new Voucher(r.getObject("posting_id",UUID.class),r.getObject("journal_id",UUID.class),r.getString("number"),
            r.getObject("effective_date",LocalDate.class),r.getString("loan_number"),r.getString("client"),r.getBigDecimal("amount"),r.getBoolean("reversed"));
    }
    public List<Voucher> vouchers(AppUserPrincipal a,Summary t,OffsetDateTime cutoff,int limit,int offset){
        return db.query("select v.*,"+REVERSAL+"""
            as reversed from bank_disbursement_link l join bank_disbursement_pv v
            on (v.posting_id,v.sacco_id,v.station_id)=(l.posting_id,l.sacco_id,l.station_id)
            where l.transfer_id=:id and l.revision=:revision and l.sacco_id=:org and l.station_id=:branch
            order by v.effective_date,v.number limit :limit offset :offset
            """,scope(a).addValue("id",t.id()).addValue("revision",t.revision()).addValue("cutoff",cutoff)
            .addValue("limit",limit).addValue("offset",offset),BankDisbursementRepository::voucher);
    }
    public List<Voucher> choices(AppUserPrincipal a,UUID account,UUID transfer,String search,int page,OffsetDateTime cutoff){
        return db.query("select v.*,"+REVERSAL+"""
            as reversed from bank_disbursement_pv v where v.sacco_id=:org and v.station_id=:branch and v.money_account_id=:account
            and not exists(select 1 from bank_disbursement_link l where l.posting_id=v.posting_id and l.superseded_at is null
                and l.transfer_id<>:id)
            and strpos(lower(concat_ws(' ',v.number,v.loan_number,v.reference,v.client)),lower(:q))>0
            order by v.effective_date desc,v.number limit 26 offset :offset
            """,scope(a).addValue("account",account).addValue("id",transfer).addValue("q",search).addValue("cutoff",cutoff)
            .addValue("offset",page*25),BankDisbursementRepository::voucher);
    }
    /** An identical retry by the same operator returns the committed revision without a second audit event. */
    public boolean retry(AppUserPrincipal a,Form f,Set<String> numbers){
        var p=scope(a).addValue("lock","BANK_DISBURSEMENT/"+a.getSaccoId()+"/"+a.getStationId()+"/"+f.getId())
            .addValue("id",f.getId()).addValue("rev",f.getRevision()+1).addValue("actor",a.getMemberId())
            .addValue("account",f.getAccountId()).addValue("ref",f.getReference().strip()).addValue("date",f.getDate())
            .addValue("debit",f.getDebit(),Types.NUMERIC).addValue("evidence",f.getEvidence().strip())
            .addValue("numbers",String.join(",",new TreeSet<>(numbers)));
        db.queryForList("select pg_advisory_xact_lock(hashtextextended(:lock,0))",p);
        return Boolean.TRUE.equals(db.queryForObject("""
            select exists(select 1 from bank_disbursement_transfer t where t.id=:id and t.sacco_id=:org and t.station_id=:branch
              and t.revision=:rev and t.superseded_at is null and t.actor_id=:actor and t.account_id=:account and t.bank_date=:date
              and t.reference=:ref and t.evidence=:evidence and t.debit is not distinct from cast(:debit as numeric)
              and :numbers=(select coalesce(string_agg(v.number,',' order by v.number collate "C"),'') from bank_disbursement_link l
                join bank_disbursement_pv v on (v.posting_id,v.sacco_id,v.station_id)=(l.posting_id,l.sacco_id,l.station_id)
                where l.transfer_id=t.id and l.revision=t.revision))
            """,p,Boolean.class));
    }
    public int close(AppUserPrincipal a,Form f,OffsetDateTime now){
        var p=scope(a).addValue("id",f.getId()).addValue("rev",f.getRevision()).addValue("now",now);
        int count=db.update("update bank_disbursement_transfer set superseded_at=:now where id=:id and revision=:rev and sacco_id=:org and station_id=:branch and superseded_at is null",p);
        if(count==1) db.update("update bank_disbursement_link set superseded_at=:now where transfer_id=:id and revision=:rev and sacco_id=:org and station_id=:branch and superseded_at is null",p);
        return count;
    }
    public int record(AppUserPrincipal a,Form f,Set<String> numbers,OffsetDateTime now){
        var p=scope(a).addValue("account",f.getAccountId()).addValue("id",f.getId()).addValue("rev",f.getRevision()+1)
            .addValue("date",f.getDate()).addValue("debit",f.getDebit(),Types.NUMERIC).addValue("ref",f.getReference().strip())
            .addValue("evidence",f.getEvidence().strip()).addValue("actor",a.getMemberId()).addValue("now",now);
        db.update("""
            insert into bank_disbursement_transfer (id,revision,sacco_id,station_id,account_id,reference,bank_date,debit,evidence,actor_id,recorded_at)
            values (:id,:rev,:org,:branch,:account,:ref,:date,:debit,:evidence,:actor,:now)
            """,p);
        if(numbers.isEmpty())return 0;
        return db.update("""
            insert into bank_disbursement_link(transfer_id,revision,sacco_id,station_id,posting_id)
            select :id,:rev,:org,:branch,posting_id from bank_disbursement_pv where sacco_id=:org and station_id=:branch
                and money_account_id=:account and number in (:numbers) order by posting_id
            """,p.addValue("numbers",numbers));
    }
}
