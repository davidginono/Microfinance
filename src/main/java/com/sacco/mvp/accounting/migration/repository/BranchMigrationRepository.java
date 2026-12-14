package com.sacco.mvp.accounting.migration.repository;

import com.sacco.mvp.accounting.migration.dto.MigrationData.*;
import com.sacco.mvp.security.AppUserPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class BranchMigrationRepository {
    public static final int MAX_CHOICES=10000;
    private final JdbcTemplate jdbc;

    public Catalog catalog(AppUserPrincipal actor,LocalDate cutoff,UUID officer) {
        String institution=actor.getSaccoId(), branch=actor.getStationId();
        var names=jdbc.queryForMap("""
            select i.sacco_name institution,coalesce(nullif(s.address_location,''),s.station_id) branch
              from registered_saccos i join sacco_stations s on s.sacco_id=i.sacco_id where i.sacco_id=? and s.station_id=?
            """,institution,branch);
        var clients=jdbc.query("""
            select id,member_no,full_name from members where sacco_id=? and station_id=? and is_member and status='ACTIVE'
              and portfolio_client_visible(sacco_id,station_id,id,?) order by member_no,id limit ?
            """,(r,n)->choice(r,1),institution,branch,officer,MAX_CHOICES+1);
        var groups=jdbc.query("""
            select id,code,name from lending_group where sacco_id=? and station_id=? and status='ACTIVE'
             order by code,id limit ?
            """,(r,n)->choice(r,1),institution,branch,MAX_CHOICES+1);
        var products=jdbc.query("""
            select p.id,coalesce(nullif(p.product_code,''),p.loan_type),p.product_name,a.id,a.code,a.name,i.id,i.code,i.name,
                   fa.code||' · '||fa.name,fp.code||' · '||fp.name,fi.code||' · '||fi.name
              from loan_product_settings p join gl_account a on (a.id,a.sacco_id)=(p.principal_gl_account_id,p.sacco_id) and a.active
              join gl_account i on (i.id,i.sacco_id)=(p.interest_gl_account_id,p.sacco_id) and i.active
              left join lateral(select q.* from loan_charge_policy q where q.sacco_id=p.sacco_id and q.product_id=p.id
                and q.effective_from<=? order by q.effective_from desc,q.recorded_at desc,q.id limit 1) cp on cp.enabled
              left join gl_account fa on fa.id=coalesce(cp.application_account_id,cp.management_account_id) and fa.active
              left join gl_account fp on fp.id=coalesce(cp.processing_account_id,cp.management_account_id) and fp.active
              left join gl_account fi on fi.id=cp.insurance_account_id and fi.active
              where p.sacco_id=? and p.active and not p.custom_recording_configuration order by p.product_name,p.id limit ?
            """,(r,n)->new Product(choice(r,1),choice(r,4),choice(r,7),r.getString(10),r.getString(11),r.getString(12)),
            cutoff,institution,MAX_CHOICES+1);
        var accounts=jdbc.query("""
            select id,code,name,type,purpose,kind='POSTING' and not gl_account_requires_loan_source(id) ordinary,
                   type in ('ASSET','LIABILITY','EQUITY') opening from gl_account
             where sacco_id=? and active and kind<>'HEADING' order by code,id limit ?
            """,(r,n)->new Account(choice(r,1),r.getString(4),r.getString(5),r.getBoolean(6),r.getBoolean(7)),institution,MAX_CHOICES+1);
        if(List.of(clients,groups,products,accounts).stream().anyMatch(rows->rows.size()>MAX_CHOICES))
            throw new IllegalArgumentException("migration.capacity");
        return new Catalog(institution,branch,(String)names.get("institution"),(String)names.get("branch"),clients,groups,products,accounts);
    }
    private static Choice choice(ResultSet r,int col) throws SQLException {
        return new Choice(r.getObject(col,UUID.class),r.getString(col+1),r.getString(col+2));
    }
    public record Stored(UUID id,UUID maker,LocalDate cutoff,int revision,String state,String data,String hash,Boolean review,UUID workbookKey) {}
    public void issue(AppUserPrincipal a,UUID id,LocalDate cutoff,String hash) {
        jdbc.update("insert into branch_migration(id,sacco_id,station_id,maker,cutoff,catalog_hash,workbook_key) values(?,?,?,?,?,?,?)",
            id,a.getSaccoId(),a.getStationId(),a.getMemberId(),cutoff,hash,id);
    }
    public UUID revise(AppUserPrincipal a,Stored old,String currentHash){
        UUID next=UUID.randomUUID();
        jdbc.update("""
            insert into branch_migration(id,sacco_id,station_id,maker,cutoff,catalog_hash,previous_id,workbook_key)
            select ?,sacco_id,station_id,maker,cutoff,?,id,case when catalog_hash=? then workbook_key else ? end
            from branch_migration where id=? and sacco_id=? and station_id=? and maker=? and state='RETURNED'
            on conflict(previous_id) do nothing
            """,next,currentHash,currentHash,next,old.id(),a.getSaccoId(),a.getStationId(),a.getMemberId());
        return jdbc.queryForObject("select id from branch_migration where previous_id=? and sacco_id=? and station_id=? and maker=?",
            UUID.class,old.id(),a.getSaccoId(),a.getStationId(),a.getMemberId());
    }
    public java.util.Optional<Stored> find(AppUserPrincipal a,UUID id,boolean lock) {
        return jdbc.query("select * from branch_migration where id=? and sacco_id=? and station_id=?"+(lock?" for update":""),
            (r,n)->new Stored(id,r.getObject("maker",UUID.class),r.getObject("cutoff",LocalDate.class),r.getInt("revision"),
                r.getString("state"),r.getString("draft"),r.getString("catalog_hash"),r.getObject("approval_required",Boolean.class),r.getObject("workbook_key",UUID.class)),
            id,a.getSaccoId(),a.getStationId()).stream().findFirst();
    }
    public List<Recent> recent(AppUserPrincipal a) {
        return jdbc.query("""
            select id,cutoff,revision,state from branch_migration where sacco_id=? and station_id=? and
              maker=? and state in ('DRAFT','FROZEN') order by updated_at desc,id limit 12
            """,(r,n)->new Recent(r.getObject("id",UUID.class),r.getObject("cutoff",LocalDate.class),r.getInt("revision"),r.getString("state")),
            a.getSaccoId(),a.getStationId(),a.getMemberId());
    }
    public boolean membershipsAgree(AppUserPrincipal a,String preview) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            select not exists(select 1 from jsonb_array_elements(?::jsonb->'loans') l
              where l->>'client' is not null and l->>'group' is not null and not exists(
                select 1 from lending_group_member m where m.sacco_id=? and m.station_id=? and m.client_id=(l->>'client')::uuid
                 and m.group_id=(l->>'group')::uuid and m.starts_on<=(l->>'funded')::date and (m.ends_on is null or m.ends_on>=(l->>'funded')::date)))
            """,Boolean.class,preview,a.getSaccoId(),a.getStationId()));
    }
    public void stage(AppUserPrincipal a,UUID id,int revision,String data) {
        if(jdbc.update("""
            update branch_migration set draft=?::jsonb,revision=revision+1,updated_at=now()
             where id=? and sacco_id=? and station_id=? and maker=? and state='DRAFT' and revision=?
            """,data,id,a.getSaccoId(),a.getStationId(),a.getMemberId(),revision)!=1)throw new IllegalArgumentException("migration.changed");
    }
    public void freeze(AppUserPrincipal a,UUID id,int revision,boolean approval) {
        if(jdbc.update("""
            update branch_migration set state='FROZEN',approval_required=?,updated_at=now()
             where id=? and sacco_id=? and station_id=? and maker=? and revision=? and draft is not null and state='DRAFT'
            """,approval,id,a.getSaccoId(),a.getStationId(),a.getMemberId(),revision)!=1)throw new IllegalArgumentException("migration.changed");
    }
}
