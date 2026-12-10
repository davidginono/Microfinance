package com.sacco.mvp.accounting.penalties.repository;

import com.sacco.mvp.accounting.penalties.dto.Penalties.*;
import com.sacco.mvp.security.AppUserPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;
import java.time.OffsetDateTime;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class PenaltyPolicyRepository {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public Settings settings(AppUserPrincipal actor, UUID product, boolean lock) {
        if (lock) jdbc.queryForObject("""
            select id from loan_product_settings where sacco_id=? and id=? and not custom_recording_configuration
            for update
            """, UUID.class,actor.getSaccoId(),product);
        return jdbc.queryForObject("""
            select p.id,p.terms,w.id,w.steps from (select 1) dummy
            left join lateral (select id,terms from loan_penalty_policy where sacco_id=? and product_id=? order by id desc limit 1) p on true
            left join lateral (select id,steps from loan_penalty_workflow where sacco_id=? and station_id=? and product_id=? order by id desc limit 1) w on true
            """, (r,n) -> new Settings(r.getLong(1),r.getString(2)==null ? null : json.readValue(r.getString(2),Terms.class),
                r.getLong(3),r.getString(4)==null ? null : json.readValue(r.getString(4),Workflow.class)),
            actor.getSaccoId(),product,actor.getSaccoId(),actor.getStationId(),product);
    }

    public void price(AppUserPrincipal actor, UUID product, Terms terms, OffsetDateTime now) {
        jdbc.update("""
            insert into loan_penalty_policy(sacco_id,product_id,terms,actor_id,recorded_at) values(?,?,?::jsonb,?,?)
            """,actor.getSaccoId(),product,terms==null ? null : json.writeValueAsString(terms),actor.getMemberId(),now);
    }

    public void route(AppUserPrincipal actor, UUID product, Workflow workflow, OffsetDateTime now) {
        jdbc.update("""
            insert into loan_penalty_workflow(sacco_id,station_id,product_id,steps,actor_id,recorded_at)
            values(?,?,?,?::jsonb,?,?)
            """,actor.getSaccoId(),actor.getStationId(),product,json.writeValueAsString(workflow),actor.getMemberId(),now);
    }
}
