package com.sacco.mvp.service;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@EnabledIfEnvironmentVariable(named = "MICROFINANCE_ADMIN_WORKFLOW_TEST_URL",
    matches = "jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/microfinance_admin_workflow_test")
class AdminWorkflowViewPermissionsPostgresTest {
    @Test void upgradesOnlyActiveInstitutionAdminsAndPreservesTheirPermissionSource() {
        var ds = new DriverManagerDataSource(System.getenv("MICROFINANCE_ADMIN_WORKFLOW_TEST_URL"), "microfinance_test", "");
        var flyway = Flyway.configure().dataSource(ds).locations("filesystem:src/main/resources/db/migration");
        flyway.target("225").load().migrate();
        var db = new JdbcTemplate(ds);
        String institution = "WF-" + UUID.randomUUID();
        db.update("insert into registered_saccos(sacco_id,sacco_name,active,created_at,updated_at) values(?,'Fixture',true,now(),now())", institution);
        db.update("insert into sacco_stations(id,sacco_id,station_id,active,access_status,created_at,updated_at) values(?,?,'B1',true,'ACTIVE',now(),now())", UUID.randomUUID(), institution);
        var matrix = person(db, institution, "MINOR_ADMIN", "ACTIVE");
        var legacy = person(db, institution, "ICT_MANAGER", "ACTIVE");
        var secondary = person(db, institution, "MANAGER", "ACTIVE");
        var defaults = person(db, institution, "ICT_MANAGER", "ACTIVE");
        var staff = person(db, institution, "ACCOUNTANT", "ACTIVE");
        var disabled = person(db, institution, "ICT_MANAGER", "INACTIVE");
        var platform = person(db, institution, "ADMIN", "ACTIVE");
        for (var id : List.of(secondary, platform)) {
            db.update("insert into member_staff_roles(member_id,role_name) values(?,'ICT_MANAGER')", id);
        }
        for (var id : List.of(matrix, secondary, staff, disabled, platform)) {
            db.update("insert into member_access_claims(member_id,claim_name) values(?,'USER_ACCESS_VIEW')", id);
        }
        for (var id : List.of(legacy, matrix)) {
            db.update("insert into user_settings(member_id,language,notification_prefs,created_at,updated_at) values(?,'sw','{\"claims\":[],\"theme\":\"compact\"}',now(),now())", id);
        }
        var migration = flyway.target("227").load();
        assertThat(migration.migrate().targetSchemaVersion).isEqualTo("227");
        for (var id : List.of(matrix, secondary)) {
            assertThat(claims(db, id)).containsExactlyInAnyOrder("APPROVAL_WORKFLOWS_VIEW", "USER_ACCESS_VIEW");
        }
        for (var id : List.of(staff, disabled, platform)) {
            assertThat(claims(db, id)).containsExactly("USER_ACCESS_VIEW");
        }
        assertThat(claims(db, defaults)).isEmpty();
        assertThat(claims(db, legacy)).isEmpty();
        assertThat(db.queryForList("select jsonb_array_elements_text(notification_prefs->'claims') from user_settings where member_id=?", String.class, legacy))
            .containsExactly("APPROVAL_WORKFLOWS_VIEW");
        assertThat(db.queryForObject("select notification_prefs->>'theme' from user_settings where member_id=?", String.class, legacy)).isEqualTo("compact");
        assertThat(db.queryForObject("select notification_prefs->'claims'='[]'::jsonb from user_settings where member_id=?", Boolean.class, matrix)).isTrue();
        assertThat(db.queryForList("select entity_id from audit_log where reference_value='V227' and sacco_id=?", UUID.class, institution))
            .containsExactlyInAnyOrder(matrix, secondary, legacy);
        db.update("delete from member_access_claims where member_id=? and claim_name='APPROVAL_WORKFLOWS_VIEW'", matrix);
        assertThat(migration.migrate().migrationsExecuted).isZero();
        assertThat(claims(db, matrix)).containsExactly("USER_ACCESS_VIEW");
    }

    private UUID person(JdbcTemplate db, String institution, String role, String status) {
        var id = UUID.randomUUID();
        db.update("insert into members(id,sacco_id,station_id,member_no,full_name,position,status,is_member,password_hash,staff_access_status,created_at) "
            + "values(?,?,'B1',?,'Fixture',?,?,false,'!FIXTURE','ACTIVE',now())", id, institution, id.toString(), role, status);
        return id;
    }

    private List<String> claims(JdbcTemplate db, UUID id) {
        return db.queryForList("select claim_name from member_access_claims where member_id=?", String.class, id);
    }
}
