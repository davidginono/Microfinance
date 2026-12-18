package com.sacco.mvp.repository;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import javax.sql.DataSource;
import java.util.UUID;

// This live predicate runs on every protected staff request. It needs only a
// Boolean, so avoid initializing Hibernate's native result pipeline here.
class StaffAssignmentLookupImpl implements StaffAssignmentLookup {
    private static final String CHECK = """
        select exists(select 1 from members m where m.id=:id and m.status='ACTIVE'
          and m.sacco_id is not distinct from :institution and m.station_id is not distinct from :branch
          and not (m.is_member is true or (m.is_member is null and m.position='MEMBER'))
          and (m.staff_access_status='ACTIVE' or (m.staff_access_status='NONE'
            and coalesce(m.staff_no,'')='' and m.staff_access_assigned_at is null and m.staff_access_activated_at is null))
          and ((m.position is not null and m.position<>'MEMBER')
            or exists(select 1 from member_staff_roles r where r.member_id=m.id and r.role_name<>'MEMBER')))
        """;
    private final NamedParameterJdbcTemplate jdbc;

    StaffAssignmentLookupImpl(DataSource dataSource) {
        this.jdbc = new NamedParameterJdbcTemplate(dataSource);
    }

    @Override
    public boolean hasCurrentStaffAssignment(UUID id, String institution, String branch) {
        var scope = new MapSqlParameterSource("id", id)
            .addValue("institution", institution)
            .addValue("branch", branch);
        return Boolean.TRUE.equals(jdbc.queryForObject(CHECK, scope, Boolean.class));
    }
}
