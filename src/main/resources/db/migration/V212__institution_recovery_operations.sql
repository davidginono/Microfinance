CREATE TABLE institution_recovery_operation (
    id uuid PRIMARY KEY,
    sacco_id varchar(255) NOT NULL REFERENCES registered_saccos(sacco_id),
    kind varchar(8) NOT NULL CHECK(kind IN ('BACKUP','RESTORE')),
    state varchar(12) NOT NULL CHECK(state IN ('QUEUED','RUNNING','SUCCEEDED','FAILED')),
    actor_id uuid NOT NULL REFERENCES members(id),
    source_id uuid,
    reason varchar(500) NOT NULL DEFAULT '',
    requested_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    started_at timestamptz,
    finished_at timestamptz,
    lease uuid, lease_until timestamptz,
    stage varchar(20) NOT NULL DEFAULT 'QUEUED',
    attempts integer NOT NULL DEFAULT 0,
    archive_store varchar(80),
    archive_key varchar(160),
    archive_sha256 char(64),
    key_id varchar(80),
    schema_version varchar(40),
    recovery_reference varchar(100),
    result_code varchar(32),
    UNIQUE(id,sacco_id),
    FOREIGN KEY(source_id,sacco_id) REFERENCES institution_recovery_operation(id,sacco_id),
    CHECK((kind='BACKUP' AND source_id IS NULL) OR (kind='RESTORE' AND source_id IS NOT NULL AND btrim(reason)<>''))
);
CREATE INDEX institution_recovery_history ON institution_recovery_operation(sacco_id,requested_at DESC,id);
CREATE UNIQUE INDEX institution_recovery_active ON institution_recovery_operation(sacco_id)
    WHERE state IN ('QUEUED','RUNNING');
CREATE INDEX institution_recovery_queue ON institution_recovery_operation(requested_at,id) WHERE state IN ('QUEUED','RUNNING');
