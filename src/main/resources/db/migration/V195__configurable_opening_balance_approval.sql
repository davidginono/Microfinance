ALTER TABLE sacco_stations ADD COLUMN opening_balance_approval_required boolean NOT NULL DEFAULT false;

-- Requests written before this change keep their independent approval requirement.
ALTER TABLE branch_opening_request ADD COLUMN approval_required boolean NOT NULL DEFAULT true;
ALTER TABLE branch_opening_request ADD COLUMN direct_posted_at timestamptz;
ALTER TABLE branch_opening_request DROP CONSTRAINT branch_opening_request_check2;
ALTER TABLE branch_opening_request ADD CONSTRAINT branch_opening_decision CHECK (
    (state='SUBMITTED' AND reviewer IS NULL AND reviewed_at IS NULL AND direct_posted_at IS NULL AND reason IS NULL)
    OR (approval_required AND state IN ('POSTED','RETURNED')
        AND reviewer IS NOT NULL AND reviewed_at IS NOT NULL AND direct_posted_at IS NULL AND reason IS NOT NULL)
    OR (NOT approval_required AND state='POSTED'
        AND reviewer IS NULL AND reviewed_at IS NULL AND direct_posted_at IS NOT NULL
        AND (replaces IS NULL OR reason IS NOT NULL))
);

CREATE OR REPLACE FUNCTION protect_branch_opening_request() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP='DELETE' OR OLD.state<>'SUBMITTED' OR NEW.state='SUBMITTED'
        OR (to_jsonb(NEW)-ARRAY['state','reviewer','reviewed_at','direct_posted_at','reason','journal_id','reversal_id'])
            IS DISTINCT FROM
           (to_jsonb(OLD)-ARRAY['state','reviewer','reviewed_at','direct_posted_at','reason','journal_id','reversal_id'])
    THEN RAISE EXCEPTION 'Opening evidence is immutable'; END IF;
    RETURN NEW;
END $$;

CREATE OR REPLACE VIEW verified_branch_opening AS
SELECT q.id,q.sacco_id,q.station_id,q.opening_date,q.journal_id,
       coalesce(q.reviewed_at,q.direct_posted_at) reviewed_at,false archived
FROM branch_opening_request q JOIN gl_journal j ON j.id=q.journal_id AND j.state='POSTED'
WHERE q.state='POSTED'
    AND NOT EXISTS (SELECT 1 FROM branch_opening_request newer WHERE newer.replaces=q.id AND newer.state='POSTED')
UNION ALL
SELECT o.id,o.sacco_id,o.station_id,j.effective_date,j.id,greatest(o.recorded_at,j.posted_at),true
FROM accounting_archive.gl_cutover_coverage o JOIN gl_journal j ON j.id=o.opening_journal_id AND j.state='POSTED'
WHERE o.complete AND NOT EXISTS (SELECT 1 FROM gl_journal r WHERE r.reverses_id=j.id AND r.state='POSTED');

DO $opening$
DECLARE
    definition text := pg_get_functiondef('validate_reviewed_opening(gl_journal)'::regprocedure);
    marker text := 'j.posted_at<>q.reviewed_at';
BEGIN
    IF strpos(definition,marker)=0 THEN RAISE EXCEPTION 'Missing opening posting time check'; END IF;
    EXECUTE replace(definition,marker,'j.posted_at IS DISTINCT FROM coalesce(q.reviewed_at,q.direct_posted_at)');
END $opening$;
