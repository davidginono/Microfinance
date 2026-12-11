CREATE TABLE client_officer_assignment (
    sacco_id varchar(255) NOT NULL,
    station_id varchar(255) NOT NULL,
    client_id uuid NOT NULL REFERENCES members(id),
    revision integer NOT NULL CHECK (revision > 0),
    officer_id uuid NOT NULL REFERENCES members(id),
    staff_role varchar(40) NOT NULL,
    actor_id uuid NOT NULL REFERENCES members(id),
    request_key uuid NOT NULL,
    effective_on date NOT NULL,
    recorded_at timestamptz NOT NULL,
    PRIMARY KEY (sacco_id,station_id,client_id,revision),
    UNIQUE (sacco_id,station_id,request_key),
    FOREIGN KEY (sacco_id,station_id) REFERENCES sacco_stations(sacco_id,station_id)
);
CREATE INDEX client_officer_choices ON client_officer_assignment(sacco_id,station_id,officer_id);
CREATE TRIGGER client_officer_history BEFORE UPDATE OR DELETE ON client_officer_assignment
    FOR EACH ROW EXECUTE FUNCTION gl_protect_evidence();
