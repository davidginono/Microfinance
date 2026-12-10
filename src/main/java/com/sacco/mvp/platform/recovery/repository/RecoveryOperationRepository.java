package com.sacco.mvp.platform.recovery.repository;

import com.sacco.mvp.platform.recovery.dto.RecoveryModels.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class RecoveryOperationRepository {
    private final JdbcTemplate jdbc;

    public List<Institution> institutions(String search) {
        return jdbc.query("""
            select sacco_id,sacco_name from registered_saccos
            where strpos(lower(sacco_name||' '||sacco_id),lower(?))>0 order by sacco_name,sacco_id limit 100
            """,(r,n)->new Institution(r.getString(1),r.getString(2)),search);
    }

    public Institution institution(String id) {
        return jdbc.query("select sacco_id,sacco_name from registered_saccos where sacco_id=?",
            (r,n)->new Institution(r.getString(1),r.getString(2)),id).stream().findFirst().orElse(null);
    }

    public List<Operation> history(String institution,int page) {
        return jdbc.query("""
            select o.*,m.full_name from institution_recovery_operation o join members m on m.id=o.actor_id
            where o.sacco_id=? order by o.requested_at desc,o.id limit 26 offset ?
            """,(r,n)->operation(r),institution,page*25);
    }

    public Operation find(String institution,UUID id) {
        return jdbc.query("""
            select o.*,m.full_name from institution_recovery_operation o join members m on m.id=o.actor_id
            where o.sacco_id=? and o.id=?
            """,(r,n)->operation(r),institution,id).stream().findFirst().orElse(null);
    }

    public void lock(String institution) {
        jdbc.query("select pg_advisory_xact_lock(hashtextextended('INSTITUTION_RECOVERY/'||?,0))",r -> {},institution);
    }

    public boolean active(String institution) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            select exists(select 1 from institution_recovery_operation where sacco_id=? and state in ('QUEUED','RUNNING'))
            """,Boolean.class,institution));
    }

    public boolean canRun(Operation job) {
        String operation=job.kind()==Kind.BACKUP?"INSTITUTION_RECOVERY_BACKUP":"INSTITUTION_RECOVERY_RESTORE";
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            select exists(select 1 from members m where m.id=? and m.status='ACTIVE' and not coalesce(m.is_member,false)
              and (m.staff_access_status='ACTIVE' or (m.staff_access_status='NONE' and coalesce(m.staff_no,'')=''
                 and m.staff_access_assigned_at is null and m.staff_access_activated_at is null))
              and (m.position='ADMIN' or exists(select 1 from member_staff_roles r where r.member_id=m.id and r.role_name='ADMIN'))
              and 2=(select count(*) from member_access_claims c where c.member_id=m.id and
                    c.claim_name in ('INSTITUTION_RECOVERY_VIEW',?)))
            """,Boolean.class,job.actorId(),operation));
    }

    public void enqueue(String institution,UUID id,Kind kind,UUID actor,UUID source,String reason) {
        jdbc.update("""
            insert into institution_recovery_operation(id,sacco_id,kind,state,actor_id,source_id,reason)
            values(?,?,?,'QUEUED',?,?,?)
            """,id,institution,kind.name(),actor,source,reason);
    }

    public Operation claim(UUID lease) {
        jdbc.update("""
            update institution_recovery_operation set state='FAILED',stage='FAILED',result_code='INTERRUPTED',
            lease=null,lease_until=null,finished_at=clock_timestamp()
            where state='RUNNING' and lease_until<clock_timestamp() and attempts>=3
            """);
        return jdbc.query("""
            with candidate as (
                select id from institution_recovery_operation
                where state='QUEUED' or (state='RUNNING' and lease_until<clock_timestamp())
                order by requested_at,id limit 1 for update skip locked
            ), claimed as (
                update institution_recovery_operation o set state='RUNNING',stage='CHECKING',lease=?,
                lease_until=clock_timestamp()+interval '20 minutes',started_at=coalesce(started_at,clock_timestamp()),
                attempts=attempts+1 from candidate where o.id=candidate.id returning o.*
            )
            select claimed.*,m.full_name from claimed join members m on m.id=claimed.actor_id
            """,(r,n)->operation(r),lease).stream().findFirst().orElse(null);
    }

    public boolean progress(Operation job,String stage) {
        return jdbc.update("""
            update institution_recovery_operation set stage=?,lease_until=clock_timestamp()+interval '20 minutes'
            where id=? and lease=? and state='RUNNING' and lease_until>=clock_timestamp()
            """,stage,job.id(),job.lease())==1;
    }

    public boolean finish(Operation job,String result,Archive archive,String recovered) {
        boolean success=archive!=null || recovered!=null;
        String state=success?"SUCCEEDED":"FAILED";
        return jdbc.update("""
            update institution_recovery_operation set state=?,stage=?,finished_at=clock_timestamp(),result_code=?,
              archive_store=?,archive_key=?,archive_sha256=?,key_id=?,schema_version=?,recovery_reference=?,lease=null,lease_until=null
            where id=? and lease=? and state='RUNNING' and lease_until>=clock_timestamp()
            """,state,state,result,archive==null?null:archive.store(),archive==null?null:archive.key(),
            archive==null?null:archive.checksum(),archive==null?null:archive.keyId(),
            archive==null?null:archive.schemaVersion(),recovered,job.id(),job.lease())==1;
    }

    private static Operation operation(ResultSet r) throws SQLException {
        return new Operation(r.getObject("id",UUID.class),r.getString("sacco_id"),Kind.valueOf(r.getString("kind")),
            r.getString("state"),r.getObject("actor_id",UUID.class),r.getString("full_name"),r.getObject("source_id",UUID.class),
            r.getString("reason"),r.getObject("requested_at",OffsetDateTime.class),r.getObject("started_at",OffsetDateTime.class),
            r.getObject("finished_at",OffsetDateTime.class),r.getObject("lease",UUID.class),r.getString("stage"),r.getInt("attempts"),
            r.getString("archive_store"),r.getString("archive_key"),r.getString("archive_sha256"),r.getString("key_id"),
            r.getString("schema_version"),r.getString("recovery_reference"),r.getString("result_code"));
    }
}
