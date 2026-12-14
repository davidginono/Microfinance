package com.sacco.mvp.accounting.repository;

import com.sacco.mvp.accounting.dto.OpeningBalanceDtos.*;
import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.support.ResourceTableSort;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.*;
import java.util.*;

@Repository
@RequiredArgsConstructor
public class OpeningBalanceRepository {
    private static final Map<String,String> REGISTER_COLUMNS = Map.of(
        "date","opening_date","description","reference","status","state");
    private static final String PROPOSAL_FIELDS =
        "id,opening_date,reference,maker,reviewer,state,reason,replaces,journal_id,submitted_at,approval_required,"
            + "evidence_hash is not null as has_evidence";
    private static final String ELIGIBLE_ACCOUNT =
        "a.sacco_id=? and a.active and a.kind<>'HEADING' and a.type in ('ASSET','LIABILITY','EQUITY')";
    private final JdbcTemplate jdbc;

    public UUID lockBranch(AppUserPrincipal a) {
        return jdbc.queryForObject("select id from sacco_stations where sacco_id=? and station_id=? for update",
            UUID.class,a.getSaccoId(),a.getStationId());
    }

    public boolean approvalRequired(AppUserPrincipal a) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            select opening_balance_approval_required from sacco_stations where sacco_id=? and station_id=?
            """,Boolean.class,a.getSaccoId(),a.getStationId()));
    }

    public void configure(AppUserPrincipal a,boolean approvalRequired) {
        jdbc.update("""
            update sacco_stations set opening_balance_approval_required=? where sacco_id=? and station_id=?
            """,approvalRequired,a.getSaccoId(),a.getStationId());
    }

    public List<Proposal> list(AppUserPrincipal a,int offset) {
        String order=ResourceTableSort.order("opening-balances",REGISTER_COLUMNS,"id","submitted_at desc,id");
        return jdbc.query("select "+PROPOSAL_FIELDS+
            " from branch_opening_request where sacco_id=? and station_id=? order by "+order+" limit 26 offset ?",
            this::proposal,a.getSaccoId(),a.getStationId(),offset);
    }

    public boolean pending(AppUserPrincipal a) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            select exists(select 1 from branch_opening_request where sacco_id=? and station_id=? and state='SUBMITTED')
            """,Boolean.class,a.getSaccoId(),a.getStationId()));
    }

    public Optional<Proposal> find(AppUserPrincipal a,UUID id) {
        return jdbc.query("select "+PROPOSAL_FIELDS+" from branch_opening_request where sacco_id=? and station_id=? and id=?",
            this::proposal,a.getSaccoId(),a.getStationId(),id).stream().findFirst();
    }

    public Optional<Baseline> baseline(AppUserPrincipal a) {
        return jdbc.query("""
            select * from verified_branch_opening where sacco_id=? and station_id=?
            """,(r,n)->new Baseline(r.getObject("id",UUID.class),r.getObject("journal_id",UUID.class),
                r.getObject("opening_date",LocalDate.class),r.getBoolean("archived")),a.getSaccoId(),a.getStationId()).stream().findFirst();
    }

    public boolean hasEarlierActivity(AppUserPrincipal a,LocalDate date) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            select exists(select 1 from gl_journal where sacco_id=? and station_id=? and state='POSTED'
                and effective_date<=? and source_type not in ('VERIFIED_OPENING','VERIFIED_OPENING_REVERSAL'))
            """,Boolean.class,a.getSaccoId(),a.getStationId(),date));
    }

    public List<AccountChoice> accounts(String institution,String search,int offset) {
        return jdbc.query("""
            select a.code,a.name from gl_account a where %s
            and strpos(lower(a.code||' '||a.name),lower(?))>0
            order by a.code,a.id limit 26 offset ?
            """.formatted(ELIGIBLE_ACCOUNT),(r,n)->new AccountChoice(r.getString("code"),r.getString("code")+" — "+r.getString("name")),
            institution,search,offset);
    }

    public void submit(AppUserPrincipal a, Form form, String description, String hash, String lines,
                       boolean approvalRequired, OffsetDateTime now) {
        jdbc.update("""
            insert into branch_opening_request(id,sacco_id,station_id,opening_date,reference,maker,submitted_at,
                replaces,payload_hash,approval_required)
            values(?,?,?,?,?,?,?,?,?,?)
            """,form.getRequestKey(),a.getSaccoId(),a.getStationId(),form.getDate(),description,a.getMemberId(),now,
                form.getReplaces(),hash,approvalRequired);
        jdbc.update("""
            insert into branch_opening_entry(request_id,sacco_id,account_id,debit,credit)
            select ?,?,a.id,x.debit,x.credit from jsonb_to_recordset(?::jsonb) x(code text,debit numeric,credit numeric)
            join gl_account a on a.code=x.code
            where %s
            """.formatted(ELIGIBLE_ACCOUNT),form.getRequestKey(),a.getSaccoId(),lines,a.getSaccoId());
    }

    public String fingerprint(AppUserPrincipal a,UUID id) {
        return jdbc.queryForObject("select payload_hash from branch_opening_request where id=? and sacco_id=? and station_id=?",
            String.class,id,a.getSaccoId(),a.getStationId());
    }

    public List<Entry> entries(AppUserPrincipal a,UUID id) {
        return jdbc.query("""
            select a.id,a.code,a.name,e.debit,e.credit from branch_opening_entry e
            join branch_opening_request q on q.id=e.request_id and q.sacco_id=e.sacco_id
            join gl_account a on a.id=e.account_id and a.sacco_id=e.sacco_id
            where q.id=? and q.sacco_id=? and q.station_id=? order by a.code,a.id limit 2000
            """,(r,n)->new Entry(r.getObject("id",UUID.class),r.getString("code"),r.getString("name"),
                r.getBigDecimal("debit"),r.getBigDecimal("credit")),id,a.getSaccoId(),a.getStationId());
    }

    public com.sacco.mvp.accounting.workflows.dto.WorkflowSettings.Rule assignedReviewer(AppUserPrincipal actor,UUID request) {
        return jdbc.query("""
            select r.id,r.staff_id,m.full_name,r.group_name from workflow_reviewer_assignment a
            join workflow_reviewer_rule r on r.id=a.rule_id and r.sacco_id=a.sacco_id
            left join members m on m.id=r.staff_id where a.sacco_id=? and r.station_id=?
            and a.workflow='OPENING' and a.request_id=?
            """,(rs,n)->new com.sacco.mvp.accounting.workflows.dto.WorkflowSettings.Rule(rs.getLong(1),false,
                rs.getObject(2,UUID.class),rs.getString(3),rs.getString(4)),
            actor.getSaccoId(),actor.getStationId(),request).stream().findFirst().orElse(null);
    }

    public boolean controlsAgree(AppUserPrincipal a,UUID id,LocalDate date) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            select branch_opening_controls_agree(?,?,?,?)
            """,Boolean.class,id,a.getSaccoId(),a.getStationId(),date));
    }
    public boolean migration(AppUserPrincipal a,UUID id) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from branch_migration where id=? and sacco_id=? and station_id=? and state<>'DRAFT')",
            Boolean.class,id,a.getSaccoId(),a.getStationId()));
    }
    public boolean migrationPortfolio(AppUserPrincipal a,UUID id,UUID officer) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            select not exists(select 1 from branch_migration m cross join lateral (
              select (l->>'client')::uuid client from jsonb_array_elements(m.draft->'loans') l union all
              select (v->>'party')::uuid from jsonb_array_elements(m.draft->'vouchers') v
            ) p join members c on c.id=p.client where m.id=? and m.sacco_id=? and m.station_id=?
              and not portfolio_client_visible(m.sacco_id,m.station_id,c.id,?))
            """,Boolean.class,id,a.getSaccoId(),a.getStationId(),officer));
    }

    public Evidence evidence(AppUserPrincipal a,UUID id) {
        return jdbc.queryForObject("""
            select evidence,evidence_hash from branch_opening_request where id=? and sacco_id=? and station_id=?
            """,(r,n)->new Evidence(r.getBytes(1),r.getString(2)),id,a.getSaccoId(),a.getStationId());
    }

    public void decide(AppUserPrincipal a,UUID id,String state,String reason,UUID journal,UUID reversal,OffsetDateTime now) {
        int changed=jdbc.update("""
            update branch_opening_request set state=?,reason=?,journal_id=?,reversal_id=?,reviewer=?,reviewed_at=?
            where id=? and sacco_id=? and station_id=? and state='SUBMITTED' and approval_required
            """,state,reason,journal,reversal,a.getMemberId(),now,id,a.getSaccoId(),a.getStationId());
        if(changed!=1)throw new IllegalArgumentException("openings.error.changed");
    }

    public void postDirectly(AppUserPrincipal a,UUID id,String reason,UUID journal,UUID reversal,OffsetDateTime now) {
        int changed=jdbc.update("""
            update branch_opening_request set state='POSTED',reason=?,journal_id=?,reversal_id=?,direct_posted_at=?
            where id=? and sacco_id=? and station_id=? and state='SUBMITTED' and not approval_required and maker=?
            """,reason,journal,reversal,now,id,a.getSaccoId(),a.getStationId(),a.getMemberId());
        if(changed!=1)throw new IllegalArgumentException("openings.error.changed");
    }

    public void journal(AppUserPrincipal a,Proposal q,UUID id,UUID period,UUID original,String reason,OffsetDateTime now) {
        String type=original==null?"VERIFIED_OPENING":"VERIFIED_OPENING_REVERSAL";
        jdbc.update("""
            insert into gl_journal(id,sacco_id,station_id,policy_version,period_id,source_type,source_reference,request_key,
                payload_hash,currency,state,evidence_reference,reason,effective_date,maker_id,recorded_at,reverses_id,direct_post)
            values(?,?,?,1,?,?,?,?,?,'TZS','DRAFT',?,?,?,?,?,?,true)
            """,id,a.getSaccoId(),a.getStationId(),period,type,q.id().toString(),id,fingerprint(a,q.id()),q.reference(),
                reason,q.date(),q.maker(),now,original);
        if(original==null)jdbc.update("""
            insert into gl_journal_line(id,journal_id,sacco_id,station_id,account_id,debit,credit)
            select gen_random_uuid(),?,sacco_id,?,account_id,debit,credit from branch_opening_entry where request_id=?
            """,id,a.getStationId(),q.id());
        else jdbc.update("""
            insert into gl_journal_line(id,journal_id,sacco_id,station_id,account_id,debit,credit)
            select gen_random_uuid(),?,sacco_id,station_id,account_id,credit,debit from gl_journal_line where journal_id=?
            """,id,original);
        jdbc.update("""
            insert into accounting_outbox(id,journal_id,sacco_id,station_id,event_type,created_at) values(?,?,?,?,?,?)
            """,UUID.randomUUID(),id,a.getSaccoId(),a.getStationId(),type,now);
        jdbc.update("update gl_journal set state='POSTED',posted_at=? where id=?",now,id);
    }

    private Proposal proposal(ResultSet r,int n) throws SQLException {
        return new Proposal(r.getObject("id",UUID.class),r.getObject("opening_date",LocalDate.class),r.getString("reference"),
            r.getObject("maker",UUID.class),r.getObject("reviewer",UUID.class),r.getString("state"),r.getString("reason"),
            r.getObject("replaces",UUID.class),r.getObject("journal_id",UUID.class),r.getObject("submitted_at",OffsetDateTime.class),
            r.getBoolean("approval_required"),r.getBoolean("has_evidence"));
    }
}
