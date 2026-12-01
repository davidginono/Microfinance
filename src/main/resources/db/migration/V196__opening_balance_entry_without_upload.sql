ALTER TABLE branch_opening_request
    ALTER COLUMN reference DROP NOT NULL,
    ALTER COLUMN evidence DROP NOT NULL,
    ALTER COLUMN evidence_hash DROP NOT NULL,
    ADD CONSTRAINT branch_opening_evidence_pair
        CHECK ((evidence IS NULL) = (evidence_hash IS NULL));

ALTER TABLE gl_journal
    ALTER COLUMN evidence_reference DROP NOT NULL,
    ADD CONSTRAINT gl_journal_evidence_reference_required
        CHECK (evidence_reference IS NOT NULL OR source_type IN ('VERIFIED_OPENING','VERIFIED_OPENING_REVERSAL'));

DO $opening$
DECLARE
    definition text := pg_get_functiondef('validate_reviewed_opening(gl_journal)'::regprocedure);
    marker text := 'j.evidence_reference<>q.reference';
BEGIN
    IF strpos(definition,marker)=0 THEN RAISE EXCEPTION 'Missing opening reference check'; END IF;
    EXECUTE replace(definition,marker,'j.evidence_reference IS DISTINCT FROM q.reference');
END $opening$;
