-- Staff using role defaults receive View from UserClaim. Keep their other defaults intact.
WITH admins AS (
    SELECT m.id, m.sacco_id, m.station_id,
           EXISTS (SELECT 1 FROM member_access_claims c WHERE c.member_id = m.id) AS has_matrix
    FROM members m
    WHERE m.status = 'ACTIVE' AND NOT coalesce(m.is_member, m.position = 'MEMBER', false)
      AND m.sacco_id IS NOT NULL AND m.station_id IS NOT NULL
      AND (m.staff_access_status = 'ACTIVE' OR (m.staff_access_status = 'NONE'
           AND trim(coalesce(m.staff_no, '')) = '' AND m.staff_access_assigned_at IS NULL AND m.staff_access_activated_at IS NULL))
      AND m.position IS DISTINCT FROM 'ADMIN'
      AND NOT EXISTS (SELECT 1 FROM member_staff_roles r WHERE r.member_id = m.id AND r.role_name = 'ADMIN')
      AND (m.position IN ('MINOR_ADMIN', 'ICT_MANAGER') OR EXISTS (
           SELECT 1 FROM member_staff_roles r WHERE r.member_id = m.id AND r.role_name IN ('MINOR_ADMIN', 'ICT_MANAGER')))
), matrix_grants AS (
    INSERT INTO member_access_claims(member_id, claim_name)
    SELECT id, 'APPROVAL_WORKFLOWS_VIEW' FROM admins WHERE has_matrix
    ON CONFLICT DO NOTHING
    RETURNING member_id
), legacy_grants AS (
    UPDATE user_settings s
    SET notification_prefs = jsonb_set(s.notification_prefs, '{claims}', (s.notification_prefs->'claims') || '["APPROVAL_WORKFLOWS_VIEW"]'::jsonb),
        updated_at = now()
    FROM admins a
    WHERE s.member_id = a.id AND NOT a.has_matrix
      AND jsonb_typeof(s.notification_prefs->'claims') = 'array'
      AND NOT ((s.notification_prefs->'claims') ? 'APPROVAL_WORKFLOWS_VIEW')
    RETURNING s.member_id
)
INSERT INTO audit_log(id, entity_type, entity_id, action, actor_member_id, event_status, sacco_id, station_id,
                      action_description, reference_type, reference_value, before_state, after_state, created_at)
SELECT gen_random_uuid(), 'MEMBER', a.id, 'SYSTEM_ADMIN_WORKFLOW_VIEW', NULL, 'SUCCESS', a.sacco_id, a.station_id,
       'Granted default access to view approval workflows', 'MIGRATION', 'V226',
       jsonb_build_object('APPROVAL_WORKFLOWS_VIEW', false), jsonb_build_object('APPROVAL_WORKFLOWS_VIEW', true), now()
FROM admins a JOIN (SELECT member_id FROM matrix_grants UNION ALL SELECT member_id FROM legacy_grants) g ON g.member_id = a.id;
