CREATE TABLE client_officer_batch (
    sacco_id text NOT NULL,
    station_id text NOT NULL,
    request_key uuid NOT NULL,
    officer_id uuid NOT NULL REFERENCES members(id),
    staff_role varchar(40) NOT NULL,
    actor_id uuid REFERENCES members(id),
    database_operator name,
    selection jsonb NOT NULL CHECK (jsonb_typeof(selection) = 'object' AND selection <> '{}'::jsonb),
    recorded_at timestamptz NOT NULL DEFAULT transaction_timestamp(),
    PRIMARY KEY (sacco_id, station_id, request_key),
    FOREIGN KEY (sacco_id, station_id) REFERENCES sacco_stations(sacco_id, station_id),
    CHECK (num_nonnulls(actor_id, database_operator) = 1)
);
CREATE TRIGGER client_officer_batch_history BEFORE UPDATE OR DELETE ON client_officer_batch
    FOR EACH ROW EXECUTE FUNCTION gl_protect_evidence();

ALTER TABLE client_officer_assignment
    ADD COLUMN batch_key uuid,
    ADD FOREIGN KEY (sacco_id, station_id, batch_key)
        REFERENCES client_officer_batch(sacco_id, station_id, request_key),
    ALTER COLUMN actor_id DROP NOT NULL,
    ADD CHECK (actor_id IS NOT NULL OR batch_key IS NOT NULL);

-- Copy the confirmed batch into each client's existing immutable assignment history.
-- Both staff handovers and explicitly authorized database operations retain their actual origin.
CREATE FUNCTION record_client_officer_batch(institution text, branch text, batch uuid, actor uuid,
                                           effective_day date, recorded timestamptz)
RETURNS bigint LANGUAGE sql VOLATILE AS $$
    WITH inserted AS (
        INSERT INTO client_officer_assignment(sacco_id,station_id,client_id,revision,officer_id,staff_role,
                actor_id,request_key,effective_on,recorded_at,batch_key)
        SELECT b.sacco_id,b.station_id,s.client::uuid,s.revision::int+1,b.officer_id,b.staff_role,
                b.actor_id,gen_random_uuid(),effective_day,recorded,b.request_key
        FROM client_officer_batch b CROSS JOIN LATERAL jsonb_each_text(b.selection) s(client,revision)
        WHERE b.sacco_id=institution AND b.station_id=branch AND b.request_key=batch
          AND b.actor_id IS NOT DISTINCT FROM actor AND (actor IS NOT NULL OR b.database_operator=session_user)
          AND NOT EXISTS (SELECT 1 FROM client_officer_assignment h WHERE h.sacco_id=b.sacco_id AND h.station_id=b.station_id
                AND h.client_id=s.client::uuid AND h.revision=s.revision::int AND h.officer_id=b.officer_id)
        RETURNING client_id
    ) SELECT count(*) FROM inserted
$$;
