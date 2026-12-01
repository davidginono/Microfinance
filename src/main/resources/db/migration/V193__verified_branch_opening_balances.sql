DO $identity$
DECLARE prior text;
BEGIN
 SELECT pg_get_expr(conbin,conrelid) INTO STRICT prior FROM pg_constraint
 WHERE conrelid='gl_journal'::regclass AND conname='gl_core_identity';
 ALTER TABLE gl_journal DROP CONSTRAINT gl_core_identity;
 EXECUTE format('ALTER TABLE gl_journal ADD CONSTRAINT gl_core_identity CHECK ((%s) OR
  (direct_post AND policy_id IS NULL AND checker_id IS NULL
   AND source_type IN (''VERIFIED_OPENING'',''VERIFIED_OPENING_REVERSAL'')))',prior);
END $identity$;

CREATE TABLE branch_opening_request (
 id uuid PRIMARY KEY, sacco_id text NOT NULL, station_id text NOT NULL, opening_date date NOT NULL,
 reference varchar(160) NOT NULL, maker uuid NOT NULL REFERENCES members(id), submitted_at timestamptz NOT NULL,
 evidence bytea NOT NULL CHECK (octet_length(evidence) BETWEEN 5 AND 5242880),
 evidence_hash char(64) NOT NULL CHECK (encode(sha256(evidence),'hex')=evidence_hash),
 payload_hash char(64) NOT NULL, state text NOT NULL DEFAULT 'SUBMITTED' CHECK (state IN ('SUBMITTED','RETURNED','POSTED')),
 reviewer uuid REFERENCES members(id), reviewed_at timestamptz, reason varchar(500), replaces uuid,
 journal_id uuid UNIQUE, reversal_id uuid UNIQUE,
 UNIQUE (id,sacco_id), UNIQUE(id,sacco_id,station_id),
 FOREIGN KEY (replaces,sacco_id,station_id) REFERENCES branch_opening_request(id,sacco_id,station_id),
 FOREIGN KEY (journal_id,sacco_id,station_id) REFERENCES gl_journal(id,sacco_id,station_id),
 FOREIGN KEY (reversal_id,sacco_id,station_id) REFERENCES gl_journal(id,sacco_id,station_id),
 CHECK (reviewer IS DISTINCT FROM maker),
 CHECK ((state='SUBMITTED')=(reviewer IS NULL) AND (reviewer IS NULL)=(reviewed_at IS NULL)
     AND (reviewer IS NULL)=(reason IS NULL)),
 CHECK ((state='POSTED')=(journal_id IS NOT NULL)
     AND (reversal_id IS NOT NULL)=(state='POSTED' AND replaces IS NOT NULL))
);
CREATE UNIQUE INDEX branch_opening_pending ON branch_opening_request(sacco_id,station_id) WHERE state='SUBMITTED';
CREATE UNIQUE INDEX branch_opening_initial ON branch_opening_request(sacco_id,station_id) WHERE state='POSTED' AND replaces IS NULL;
CREATE UNIQUE INDEX branch_opening_corrected_once ON branch_opening_request(replaces) WHERE state='POSTED' AND replaces IS NOT NULL;
CREATE INDEX branch_opening_history ON branch_opening_request(sacco_id,station_id,submitted_at DESC,id);
CREATE TABLE branch_opening_entry (
 request_id uuid NOT NULL, sacco_id text NOT NULL, account_id uuid NOT NULL, debit numeric NOT NULL, credit numeric NOT NULL,
 PRIMARY KEY(request_id,account_id),
 FOREIGN KEY (request_id,sacco_id) REFERENCES branch_opening_request(id,sacco_id),
 FOREIGN KEY (account_id,sacco_id) REFERENCES gl_account(id,sacco_id),
 CHECK (debit>=0 AND credit>=0 AND debit<10000000000000000 AND credit<10000000000000000
        AND scale(debit)<=2 AND scale(credit)<=2 AND (debit=0)<>(credit=0))
);
CREATE TRIGGER branch_opening_lines_immutable BEFORE UPDATE OR DELETE ON branch_opening_entry
 FOR EACH ROW EXECUTE FUNCTION gl_protect_evidence();

CREATE FUNCTION protect_branch_opening_request() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF TG_OP='DELETE' OR OLD.state<>'SUBMITTED' OR NEW.state='SUBMITTED'
  OR (to_jsonb(NEW)-ARRAY['state','reviewer','reviewed_at','reason','journal_id','reversal_id'])
       IS DISTINCT FROM (to_jsonb(OLD)-ARRAY['state','reviewer','reviewed_at','reason','journal_id','reversal_id'])
 THEN RAISE EXCEPTION 'Opening evidence is immutable'; END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER branch_opening_immutable BEFORE UPDATE OR DELETE ON branch_opening_request
 FOR EACH ROW EXECUTE FUNCTION protect_branch_opening_request();

CREATE VIEW verified_branch_opening AS
 SELECT q.id,q.sacco_id,q.station_id,q.opening_date,q.journal_id,q.reviewed_at,false archived
 FROM branch_opening_request q JOIN gl_journal j ON j.id=q.journal_id AND j.state='POSTED'
 WHERE q.state='POSTED' AND NOT EXISTS(select 1 from branch_opening_request newer WHERE newer.replaces=q.id AND newer.state='POSTED')
 UNION ALL
 SELECT o.id,o.sacco_id,o.station_id,j.effective_date,j.id,greatest(o.recorded_at,j.posted_at),true
 FROM accounting_archive.gl_cutover_coverage o JOIN gl_journal j ON j.id=o.opening_journal_id AND j.state='POSTED'
 WHERE o.complete AND NOT EXISTS(select 1 from gl_journal r WHERE r.reverses_id=j.id AND r.state='POSTED');

CREATE FUNCTION branch_opening_controls_agree(request uuid, institution text, branch text, opening_day date)
RETURNS boolean LANGUAGE sql STABLE AS $$
 WITH ledger_positions AS (
   SELECT b.principal_account_id account_id,
      sum(l.principal-coalesce(p.paid,0)) outstanding
   FROM loan_ledgers l
   LEFT JOIN loan_product_account_binding b ON b.loan_id=l.loan_application_id AND b.sacco_id=l.sacco_id
     AND b.station_id=l.station_id
   LEFT JOIN LATERAL (
     SELECT sum(CASE WHEN x.kind='REVERSAL' THEN -x.principal_amount ELSE x.principal_amount END) paid
     FROM accountant_loan_post x WHERE x.loan_id=l.loan_application_id AND x.sacco_id=institution AND x.station_id=branch
       AND x.state='POSTED' AND x.effective_date<=opening_day AND x.kind IN ('PAYMENT','REVERSAL')
   ) p ON true
   WHERE l.sacco_id=institution AND l.station_id=branch AND l.disbursement_date<=opening_day
   GROUP BY b.principal_account_id
 ), proposed AS (
   SELECT a.id account_id,a.purpose,e.debit-e.credit amount FROM branch_opening_entry e
   JOIN gl_account a ON a.id=e.account_id AND a.sacco_id=e.sacco_id
   WHERE e.request_id=request AND e.sacco_id=institution AND a.purpose IN ('LOAN_PRINCIPAL','INTEREST_RECEIVABLE','FEE_RECEIVABLE','ALLOWANCE')
 )
 SELECT NOT EXISTS (
   SELECT 1 FROM ledger_positions l FULL JOIN proposed p USING(account_id)
   WHERE coalesce(l.outstanding,0)<>coalesce(p.amount,0)
 );
$$;

CREATE FUNCTION validate_reviewed_opening(j gl_journal) RETURNS void LANGUAGE plpgsql AS $$
DECLARE q branch_opening_request; old_request branch_opening_request; n integer; difference numeric;
BEGIN
 SELECT * INTO q FROM branch_opening_request WHERE id::text=j.source_reference
   AND sacco_id=j.sacco_id AND station_id=j.station_id AND state='POSTED';
 IF q.id IS NULL OR NOT j.direct_post OR j.effective_date<>q.opening_date OR j.maker_id<>q.maker
   OR j.evidence_reference<>q.reference OR j.payload_hash<>q.payload_hash OR j.posted_at<>q.reviewed_at
   OR NOT EXISTS (SELECT 1 FROM accounting_period p WHERE p.id=j.period_id AND p.sacco_id=j.sacco_id
      AND p.state='OPEN' AND j.effective_date BETWEEN p.starts_on AND p.ends_on)
   OR j.effective_date>(current_timestamp AT TIME ZONE 'Africa/Dar_es_Salaam')::date
   OR NOT EXISTS (SELECT 1 FROM accounting_outbox o WHERE o.journal_id=j.id AND o.sacco_id=j.sacco_id AND o.station_id=j.station_id)
 THEN RAISE EXCEPTION 'Reviewed opening evidence required'; END IF;
 PERFORM 1 FROM sacco_stations WHERE sacco_id=q.sacco_id AND station_id=q.station_id FOR UPDATE;
 IF EXISTS (SELECT 1 FROM accounting_archive.gl_cutover_coverage h JOIN gl_journal a ON a.id=h.opening_journal_id
      WHERE h.sacco_id=q.sacco_id AND h.station_id=q.station_id AND h.complete AND a.state='POSTED')
   OR EXISTS (SELECT 1 FROM gl_journal a WHERE a.sacco_id=q.sacco_id AND a.station_id=q.station_id
      AND a.state='POSTED' AND a.effective_date<=q.opening_date AND a.source_type NOT IN ('VERIFIED_OPENING','VERIFIED_OPENING_REVERSAL'))
 THEN RAISE EXCEPTION 'Opening overlaps recorded activity'; END IF;
 SELECT count(*),sum(debit-credit) INTO n,difference FROM gl_journal_line WHERE journal_id=j.id;
 IF n NOT BETWEEN 2 AND 2000 OR difference<>0 THEN RAISE EXCEPTION 'Balanced opening required'; END IF;
 IF j.source_type='VERIFIED_OPENING' THEN
   IF q.journal_id<>j.id OR j.reverses_id IS NOT NULL
     OR EXISTS (SELECT 1 FROM gl_journal_line x JOIN gl_account a ON a.id=x.account_id
          WHERE x.journal_id=j.id AND (NOT a.active OR a.kind='HEADING' OR a.type NOT IN ('ASSET','LIABILITY','EQUITY')))
     OR n<>(SELECT count(*) FROM branch_opening_entry WHERE request_id=q.id)
     OR EXISTS ((SELECT account_id,debit,credit FROM gl_journal_line WHERE journal_id=j.id)
        EXCEPT ALL (SELECT account_id,debit,credit FROM branch_opening_entry WHERE request_id=q.id))
     OR NOT branch_opening_controls_agree(q.id,q.sacco_id,q.station_id,q.opening_date)
   THEN RAISE EXCEPTION 'Opening journal must match reviewed accounts and balances'; END IF;
 ELSE
   SELECT * INTO old_request FROM branch_opening_request WHERE id=q.replaces AND state='POSTED';
   IF q.reversal_id IS DISTINCT FROM j.id OR old_request.journal_id IS NULL
     OR j.reverses_id IS DISTINCT FROM old_request.journal_id OR old_request.opening_date<>q.opening_date
     OR n<>(SELECT count(*) FROM gl_journal_line WHERE journal_id=j.reverses_id)
     OR EXISTS ((SELECT account_id,debit,credit FROM gl_journal_line WHERE journal_id=j.id)
        EXCEPT ALL (SELECT account_id,credit,debit FROM gl_journal_line WHERE journal_id=j.reverses_id))
   THEN RAISE EXCEPTION 'Opening reversal must exactly match the prior posting'; END IF;
 END IF;
END $$;

DO $migration$
DECLARE definition text := pg_get_functiondef('gl_validate_post()'::regprocedure);
        marker text := 'IF NEW.state<>''POSTED'' THEN RETURN NEW; END IF;';
BEGIN
 IF strpos(definition,marker)=0 THEN RAISE EXCEPTION 'Missing journal posting gate'; END IF;
 EXECUTE replace(definition,marker,marker||$guard$
 IF NEW.source_type IN ('VERIFIED_OPENING','VERIFIED_OPENING_REVERSAL') THEN
   PERFORM validate_reviewed_opening(NEW);
   RETURN NEW;
 END IF;
 -- Share the branch lock with other postings and serialize only with opening requests.
 PERFORM 1 FROM sacco_stations WHERE sacco_id=NEW.sacco_id AND station_id=NEW.station_id FOR KEY SHARE;
 IF EXISTS (SELECT 1 FROM branch_opening_request q WHERE q.sacco_id=NEW.sacco_id AND q.station_id=NEW.station_id
    AND q.state='POSTED' AND NEW.effective_date<=q.opening_date)
 THEN RAISE EXCEPTION 'Posting date overlaps the verified opening'; END IF;
$guard$);
END $migration$;

DO $core_post$
DECLARE definition text := pg_get_functiondef('core_post_commit_guard()'::regprocedure);
        marker text := 'IF TG_TABLE_NAME=''gl_journal'' THEN journal:=NEW.id; ELSE journal:=NEW.journal_id; END IF;';
BEGIN
 IF strpos(definition,marker)=0 THEN RAISE EXCEPTION 'Missing core journal commit gate'; END IF;
 EXECUTE replace(definition,marker,marker||$guard$
 IF EXISTS (SELECT 1 FROM gl_journal j
    JOIN branch_opening_request q ON (q.journal_id=j.id OR q.reversal_id=j.id)
      AND q.sacco_id=j.sacco_id AND q.station_id=j.station_id AND q.state='POSTED'
    WHERE j.id=journal AND j.direct_post AND j.state='POSTED'
      AND j.source_type IN ('VERIFIED_OPENING','VERIFIED_OPENING_REVERSAL'))
 THEN RETURN NULL; END IF;
$guard$);
END $core_post$;
