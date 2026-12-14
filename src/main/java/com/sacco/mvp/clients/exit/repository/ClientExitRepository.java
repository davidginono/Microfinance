package com.sacco.mvp.clients.exit.repository;

import com.sacco.mvp.clients.exit.dto.ClientExitModels.*;
import com.sacco.mvp.security.AppUserPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class ClientExitRepository {
    private final JdbcTemplate jdbc;

    public void lock(String institution, UUID client) {
        jdbc.query("select lock_client_exit(?,?)", rs -> { }, institution, client);
    }

    public Event event(String institution, UUID client, UUID id) {
        return jdbc.query("""
            select e.*,e.actor_id::text actor from client_exit_event e
            where sacco_id=? and client_id=? and id=?
            """, (rs,n) -> event(rs), institution, client, id).stream().findFirst().orElse(null);
    }

    public List<Event> history(String institution, UUID client, int page) {
        return jdbc.query("""
            select e.*,case when m.sacco_id=e.sacco_id and m.station_id=e.station_id then m.full_name end actor
            from client_exit_event e left join members m on m.id=e.actor_id
            where e.sacco_id=? and e.client_id=?
            order by e.recorded_at desc,e.id desc limit 26 offset ?
            """, (rs,n) -> event(rs), institution, client, page*25);
    }

    public Current current(String institution, UUID client) {
        return jdbc.query("""
            with recursive chain(id,previous_id,action) as (
                select e.id,e.previous_id,e.action from client_exit_current c join client_exit_event e on e.id=c.event_id
                where c.sacco_id=? and c.client_id=? and c.state='EXIT_REQUESTED'
                union all
                select e.id,e.previous_id,e.action from chain c join client_exit_event e on e.id=c.previous_id
                where c.action in ('RETURN_TO_EXIT','CONFIRM') and e.sacco_id=? and e.client_id=?
            )
            select event_id,state,(select id from chain where action='REQUEST') review_request
            from client_exit_current where sacco_id=? and client_id=?
            """, (rs,n) -> new Current(rs.getObject(1,UUID.class),rs.getString(2),rs.getObject(3,UUID.class)),
            institution,client,institution,client,institution,client).stream().findFirst().orElse(new Current(null,"NONE",null));
    }

    public List<Blocker> blockers(AppUserPrincipal actor, UUID client) {
        return jdbc.query("""
            select case when branch=? then kind else 'OTHER_BRANCH' end kind,
                case when branch=? then loan end loan,count(*) total
            from client_exit_blockers(?,?) group by 1,2 order by 1,2 limit 26
            """, (rs,n) -> new Blocker(rs.getString(1),rs.getObject(2,UUID.class),rs.getLong(3)),
            actor.getStationId(),actor.getStationId(),actor.getSaccoId(),client);
    }

    public boolean blocked(String institution, UUID client) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from client_exit_blockers(?,?))",
            Boolean.class,institution,client));
    }

    public void record(AppUserPrincipal actor, UUID client, Command command) {
        jdbc.update("""
            insert into client_exit_event(id,sacco_id,station_id,client_id,previous_id,action,reason,evidence,actor_id)
            values(?,?,?,?,?,?,?,?,?)
            """,command.requestKey(),actor.getSaccoId(),actor.getStationId(),client,command.expected(),
            command.action().name(),command.reason(),command.evidence(),actor.getMemberId());
    }

    private static Event event(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Event(rs.getObject("id",UUID.class),rs.getString("action"),rs.getString("reason"),
            rs.getString("evidence"),rs.getString("actor"),rs.getObject("recorded_at",OffsetDateTime.class));
    }
}
