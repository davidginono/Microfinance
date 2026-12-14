package com.sacco.mvp.clients.onboarding.repository;

import com.sacco.mvp.clients.onboarding.dto.ClientImport.*;
import com.sacco.mvp.security.AppUserPrincipal;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;

import java.util.*;

@Repository
public class ClientImportRepository {
    private static final String OWNER = "b.sacco_id=? and b.station_id=? and b.actor_id=? and b.expires_at>now()";
    private static final String ROWS = """
        select r.row_number,r.cells,r.client_id,r.conflict_field
        from client_registration_import b join client_registration_import_row r on r.batch_id=b.id
        where b.id=?
        """ + " and " + OWNER;
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;
    private final ObjectMapper json;

    public ClientImportRepository(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.named = new NamedParameterJdbcTemplate(jdbc);
        this.json = json;
    }

    public Set<String> used(AppUserPrincipal actor, Column column, Set<String> keys) {
        if (keys.isEmpty()) return Set.of();
        String sql = switch (column) {
            case PHONE -> "select phone from members where phone in (:keys)";
            case EMAIL -> "select upper(email) from members where upper(email) in (:keys)";
            case EMPLOYEE -> """
                select upper(employee_number) from members where sacco_id=:institution and upper(station_id)=upper(:branch)
                and upper(employee_number) in (:keys)
                """;
            default -> throw new IllegalArgumentException("Unsupported contact column");
        };
        return new HashSet<>(named.queryForList(sql, Map.of("keys", keys, "institution", actor.getSaccoId(),
                "branch", actor.getStationId()), String.class));
    }

    public void stage(AppUserPrincipal actor, UUID id, List<Row> rows) {
        jdbc.update("insert into client_registration_import(id,sacco_id,station_id,actor_id) values(?,?,?,?)",
                id, actor.getSaccoId(), actor.getStationId(), actor.getMemberId());
        jdbc.batchUpdate("insert into client_registration_import_row(batch_id,row_number,cells) values(?,?,?::jsonb)",
                rows, rows.size(), (ps, row) -> {
                    ps.setObject(1, id);
                    ps.setInt(2, row.number());
                    ps.setString(3, json.writeValueAsString(row.cells()));
                });
    }

    public Optional<UUID> latest(AppUserPrincipal actor) {
        return jdbc.queryForList("select b.id from client_registration_import b where " + OWNER
                + " order by b.expires_at desc limit 1", UUID.class, actor.getSaccoId(), actor.getStationId(),
                actor.getMemberId()).stream().findFirst();
    }

    private RowMapper<Row> mapper() {
        return (rs, index) -> {
            var column = switch (Objects.toString(rs.getString("conflict_field"), "")) {
                case "phone" -> Column.PHONE;
                case "email" -> Column.EMAIL;
                case "employeeNumber" -> Column.EMPLOYEE;
                default -> null;
            };
            return new Row(rs.getInt("row_number"), List.of(json.readValue(rs.getString("cells"), String[].class)),
                    column == null ? List.of() : List.of(new Issue(column, "clientImport.inUse", null)),
                    rs.getObject("client_id") != null);
        };
    }

    public List<Row> rows(AppUserPrincipal actor, UUID id) {
        return jdbc.query(ROWS + " order by r.row_number", mapper(), id, actor.getSaccoId(), actor.getStationId(),
                actor.getMemberId());
    }

    public Optional<Row> lockRow(AppUserPrincipal actor, UUID id, int number) {
        return jdbc.query(ROWS + " and r.row_number=? for update of r", mapper(), id, actor.getSaccoId(),
                actor.getStationId(), actor.getMemberId(), number).stream().findFirst();
    }

    /** Updated only after lockRow has checked scope and locked this pending row in the same transaction. */
    public void finish(UUID id, int number, UUID client, String conflict) {
        if (jdbc.update("update client_registration_import_row set client_id=?, conflict_field=? where batch_id=? and row_number=? and client_id is null and conflict_field is null",
                client, conflict, id, number) != 1) throw new IllegalStateException("Import row changed");
    }

    public void purgeExpired() {
        jdbc.update("""
            delete from client_registration_import where id in (
                select id from client_registration_import where expires_at<=now() order by expires_at limit 100 for update skip locked)
            """);
    }
}
