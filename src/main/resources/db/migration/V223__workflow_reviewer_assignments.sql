CREATE TABLE workflow_reviewer_rule (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    sacco_id varchar(255) NOT NULL REFERENCES registered_saccos(sacco_id),
    station_id varchar(255),
    workflow varchar(48) NOT NULL,
    context_key varchar(16) NOT NULL DEFAULT '',
    staff_id uuid REFERENCES members(id),
    group_name varchar(50),
    direct boolean NOT NULL,
    reason varchar(500) NOT NULL CHECK (length(trim(reason)) > 0),
    changed_by uuid NOT NULL REFERENCES members(id),
    recorded_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE(id,sacco_id,workflow),
    CHECK ((station_id IS NULL) = (workflow IN ('ACCOUNT_CREATE','ACCOUNT_UPDATE','ACCOUNT_DEACTIVATE','ACCOUNT_REACTIVATE','YEAR_CLOSE'))),
    FOREIGN KEY(sacco_id,station_id) REFERENCES sacco_stations(sacco_id,station_id),
    CHECK ((direct AND num_nonnulls(staff_id,group_name)=0) OR (NOT direct AND num_nonnulls(staff_id,group_name)=1))
);
CREATE INDEX workflow_reviewer_lookup ON workflow_reviewer_rule(sacco_id,workflow,context_key,station_id,id DESC);
CREATE TABLE workflow_reviewer_assignment (
    sacco_id varchar(255) NOT NULL,
    workflow varchar(48) NOT NULL,
    request_id uuid NOT NULL,
    rule_id bigint NOT NULL,
    maker uuid NOT NULL REFERENCES members(id),
    FOREIGN KEY(rule_id,sacco_id,workflow) REFERENCES workflow_reviewer_rule(id,sacco_id,workflow),
    PRIMARY KEY(sacco_id,workflow,request_id)
);
CREATE TRIGGER workflow_rule_history BEFORE UPDATE OR DELETE ON workflow_reviewer_rule
    FOR EACH ROW EXECUTE FUNCTION gl_protect_evidence();
CREATE TRIGGER workflow_assignment_history BEFORE UPDATE OR DELETE ON workflow_reviewer_assignment
    FOR EACH ROW EXECUTE FUNCTION gl_protect_evidence();
