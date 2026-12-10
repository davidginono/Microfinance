-- Pricing is shared by a product. Every branch owns its two independent review routes.
CREATE TABLE loan_penalty_policy (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    sacco_id varchar(255) NOT NULL,
    product_id uuid NOT NULL REFERENCES loan_product_settings(id),
    terms jsonb,
    actor_id uuid NOT NULL REFERENCES members(id),
    recorded_at timestamptz NOT NULL
);
CREATE INDEX penalty_product ON loan_penalty_policy(sacco_id,product_id,id DESC);
CREATE TABLE loan_penalty_workflow (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    sacco_id varchar(255) NOT NULL, station_id varchar(255) NOT NULL,
    product_id uuid NOT NULL REFERENCES loan_product_settings(id),
    steps jsonb NOT NULL CHECK (jsonb_array_length(steps->'posting') BETWEEN 1 AND 10
                          AND jsonb_array_length(steps->'resume') BETWEEN 1 AND 10),
    actor_id uuid NOT NULL REFERENCES members(id), recorded_at timestamptz NOT NULL
);
CREATE INDEX penalty_branch ON loan_penalty_workflow(sacco_id,station_id,product_id,id DESC);
CREATE TABLE loan_penalty_request (
    id uuid PRIMARY KEY, loan_id uuid NOT NULL, sacco_id varchar(255) NOT NULL, station_id varchar(255) NOT NULL,
    operation varchar(12) NOT NULL CHECK(operation IN ('POST','RESUME')),
    workflow_id bigint NOT NULL REFERENCES loan_penalty_workflow(id),
    proposal jsonb NOT NULL, amount numeric(18,2) NOT NULL,
    maker_id uuid NOT NULL REFERENCES members(id), reason varchar(500) NOT NULL, recorded_at timestamptz NOT NULL,
    CHECK ((operation='POST' AND amount>0) OR (operation='RESUME' AND amount=0)),
    FOREIGN KEY(loan_id,sacco_id,station_id) REFERENCES loan_charge_contract(loan_id,sacco_id,station_id),
    UNIQUE (id,loan_id)
);
CREATE INDEX penalty_requests_by_loan ON loan_penalty_request(loan_id,recorded_at DESC);
CREATE TABLE loan_penalty_event (
    seq bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY, id uuid NOT NULL UNIQUE,
    loan_id uuid NOT NULL, sacco_id varchar(255) NOT NULL, station_id varchar(255) NOT NULL,
    request_id uuid, actor_id uuid NOT NULL REFERENCES members(id),
    kind varchar(15) NOT NULL CHECK(kind IN ('POST','RESUME','VERIFY','REJECT','POSTED','STOP','RESUMED','REVERSED','CANCELLED')),
    effective_date date NOT NULL, recorded_at timestamptz NOT NULL,
    reason varchar(500) NOT NULL, evidence varchar(500) NOT NULL, payload_hash text NOT NULL,
    journal_id uuid UNIQUE REFERENCES gl_journal(id) DEFERRABLE INITIALLY DEFERRED,
    CHECK ((kind='STOP')=(request_id IS NULL)),
    CHECK ((kind IN ('POSTED','REVERSED'))=(journal_id IS NOT NULL)),
    FOREIGN KEY (request_id,loan_id) REFERENCES loan_penalty_request(id,loan_id),
    FOREIGN KEY (loan_id,sacco_id,station_id) REFERENCES loan_charge_contract(loan_id,sacco_id,station_id)
);
CREATE INDEX penalty_history ON loan_penalty_event(loan_id,seq DESC);
CREATE INDEX penalty_review ON loan_penalty_event(request_id,seq DESC);
CREATE INDEX penalty_register ON loan_penalty_event(sacco_id,station_id,kind,effective_date DESC);
CREATE UNIQUE INDEX penalty_distinct_decisions ON loan_penalty_event(request_id,actor_id)
    WHERE kind IN ('VERIFY','REJECT','POSTED','RESUMED');
CREATE UNIQUE INDEX penalty_final ON loan_penalty_event(request_id)
    WHERE kind IN ('REJECT','POSTED','RESUMED','CANCELLED');
CREATE UNIQUE INDEX penalty_one_reversal ON loan_penalty_event(request_id) WHERE kind='REVERSED';
CREATE TABLE loan_penalty_period (
    loan_id uuid NOT NULL, instalment int NOT NULL CHECK(instalment BETWEEN 0 AND 600),
    charge_date date NOT NULL, request_id uuid NOT NULL,
    base numeric(18,2) NOT NULL CHECK(base>0), amount numeric(18,2) NOT NULL CHECK(amount>0),
    PRIMARY KEY (loan_id,instalment,charge_date),
    FOREIGN KEY(request_id,loan_id) REFERENCES loan_penalty_request(id,loan_id)
);
CREATE INDEX penalty_period_request ON loan_penalty_period(request_id);
CREATE TABLE loan_penalty_allocation (
    collection_id uuid NOT NULL REFERENCES loan_charge_event(id),
    assessment_id uuid NOT NULL REFERENCES loan_charge_event(id),
    amount numeric(18,2) NOT NULL CHECK(amount<>0),
    PRIMARY KEY(collection_id,assessment_id)
);
CREATE INDEX penalty_paid ON loan_penalty_allocation(assessment_id);
DO $$
DECLARE tbl text;
BEGIN
    FOREACH tbl IN ARRAY ARRAY['loan_penalty_policy','loan_penalty_workflow','loan_penalty_request',
        'loan_penalty_event','loan_penalty_period','loan_penalty_allocation'] LOOP
        EXECUTE format('CREATE TRIGGER protect_evidence BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION gl_protect_evidence()',tbl);
        EXECUTE format('CREATE TRIGGER protect_history BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION gl_protect_evidence()',tbl);
    END LOOP;
END $$;

CREATE VIEW loan_penalty_pending AS
SELECT r.* FROM loan_penalty_request r WHERE NOT EXISTS (
    SELECT 1 FROM loan_penalty_event e WHERE e.request_id=r.id AND e.kind IN ('REJECT','POSTED','RESUMED','CANCELLED'));

CREATE FUNCTION penalty_event_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE req loan_penalty_request; previous varchar; needed int; done int;
BEGIN
    PERFORM 1 FROM accountant_loan_record WHERE loan_id=NEW.loan_id AND sacco_id=NEW.sacco_id AND station_id=NEW.station_id FOR UPDATE;
    IF NOT FOUND THEN RAISE EXCEPTION 'Scoped loan required'; END IF;
    SELECT kind INTO previous FROM loan_penalty_event WHERE loan_id=NEW.loan_id AND kind IN ('STOP','RESUMED') ORDER BY seq DESC LIMIT 1;
    IF NEW.kind='STOP' THEN
        IF previous='STOP' THEN RAISE EXCEPTION 'Already stopped'; END IF;
        RETURN NEW;
    END IF;
    SELECT * INTO STRICT req FROM loan_penalty_request WHERE id=NEW.request_id AND loan_id=NEW.loan_id;
    IF NEW.kind IN ('POST','RESUME') THEN
        IF NEW.kind<>req.operation OR NEW.actor_id<>req.maker_id OR (NEW.kind='RESUME')<>(coalesce(previous,'')='STOP')
          OR EXISTS(SELECT 1 FROM loan_penalty_pending WHERE loan_id=NEW.loan_id AND id<>req.id)
          OR EXISTS(SELECT 1 FROM loan_penalty_event WHERE request_id=req.id)
        THEN RAISE EXCEPTION 'Invalid penalty request'; END IF;
    ELSIF NEW.kind='REVERSED' THEN
        IF NOT EXISTS(SELECT 1 FROM loan_penalty_event WHERE request_id=req.id AND kind='POSTED' AND actor_id<>NEW.actor_id)
        THEN RAISE EXCEPTION 'Independent reversal required'; END IF;
    ELSIF NEW.kind<>'CANCELLED' THEN
        SELECT sum((s->>'count')::int) INTO needed FROM loan_penalty_workflow w,
          jsonb_array_elements(w.steps->(CASE req.operation WHEN 'POST' THEN 'posting' ELSE 'resume' END)) s
          WHERE w.id=req.workflow_id AND w.sacco_id=NEW.sacco_id AND w.station_id=NEW.station_id;
        SELECT count(*) INTO done FROM loan_penalty_event WHERE request_id=req.id AND kind='VERIFY';
        IF NEW.actor_id=req.maker_id OR needed IS NULL OR done>=needed OR
          NOT EXISTS(SELECT 1 FROM loan_penalty_pending WHERE id=req.id)
          OR (req.operation='RESUME')<>(coalesce(previous,'')='STOP')
          OR (NEW.kind<>'REJECT' AND NEW.kind<>CASE WHEN done+1<needed THEN 'VERIFY'
                WHEN req.operation='POST' THEN 'POSTED' ELSE 'RESUMED' END)
        THEN RAISE EXCEPTION 'Independent ordered penalty review required'; END IF;
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER penalty_event_check BEFORE INSERT ON loan_penalty_event FOR EACH ROW EXECUTE FUNCTION penalty_event_guard();

-- A receipt or interest correction invalidates the original calculation, including a payment clearing arrears.
CREATE FUNCTION penalty_cancel_changed() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE loan uuid; staff uuid; at_time timestamptz; dated date;
BEGIN
    IF TG_TABLE_NAME='loan_repayment_transactions' THEN
        loan:=NEW.loan_application_id; staff:=NEW.actor_member_id; at_time:=NEW.posted_at; dated:=NEW.payment_date;
    ELSE
        loan:=NEW.loan_id; staff:=NEW.actor_id; at_time:=NEW.created_at; dated:=NEW.effective_date;
    END IF;
    INSERT INTO loan_penalty_event(id,loan_id,sacco_id,station_id,request_id,actor_id,kind,effective_date,recorded_at,reason,evidence,payload_hash)
    SELECT gen_random_uuid(),loan,sacco_id,station_id,id,staff,'CANCELLED',dated,at_time,'','',NEW.id::text
    FROM loan_penalty_pending WHERE loan_id=loan AND operation='POST';
    RETURN NULL;
END $$;
CREATE TRIGGER penalty_payment_changed AFTER INSERT ON loan_repayment_transactions FOR EACH ROW EXECUTE FUNCTION penalty_cancel_changed();
CREATE TRIGGER penalty_waiver_changed AFTER INSERT ON loan_interest_waiver FOR EACH ROW EXECUTE FUNCTION penalty_cancel_changed();

-- This zero-valued term routes later assessments through existing receipt, payoff and correction journals.
ALTER TABLE loan_charge_term DROP CONSTRAINT loan_charge_term_kind_check, DROP CONSTRAINT loan_charge_term_amount_check,
    ADD CHECK(kind IN ('APPLICATION','PROCESSING','INSURANCE','PENALTY')),
    ADD CHECK(CASE WHEN kind='PENALTY' THEN amount=0 AND basis_value=0 AND timing='SEPARATE' ELSE amount>0 END);
DO $$
DECLARE def text; old_text text;
BEGIN
    def:=pg_get_functiondef('loan_charge_terms_guard()'::regprocedure);
    old_text:='SELECT p1.* INTO p FROM loan_charge_policy p1 JOIN loan_charge_contract c ON c.policy_id=p1.id WHERE c.loan_id=NEW.loan_id;';
    IF strpos(def,old_text)=0 THEN RAISE EXCEPTION 'Missing frozen term guard'; END IF;
    EXECUTE replace(def,old_text,$add$
    IF NEW.kind='PENALTY' THEN
        IF a.status NOT IN ('DISBURSED','PAR','DEFAULTED') OR a.sacco_id<>NEW.sacco_id OR a.station_id<>NEW.station_id
          OR a.financial_snapshot#>>'{penalty,agreed}' IS DISTINCT FROM 'true'
          OR a.financial_snapshot#>>'{penalty,terms,receivable}' IS DISTINCT FROM NEW.receivable_account_id::text
          OR a.financial_snapshot#>>'{penalty,terms,income}' IS DISTINCT FROM NEW.liability_account_id::text
        THEN RAISE EXCEPTION 'Signed penalty terms required'; END IF;
        RETURN NEW;
    END IF;
    $add$ || old_text);
    def:=pg_get_functiondef('loan_charge_event_guard()'::regprocedure);
    old_text:='IF NEW.kind=''ASSESS'' AND (assessed<>0 OR NEW.amount<>t.amount)';
    IF strpos(def,old_text)=0 THEN RAISE EXCEPTION 'Missing assessment guard'; END IF;
    EXECUTE replace(def,old_text,$add$
    IF t.kind='PENALTY' THEN
        IF NEW.kind IN ('ASSESS','ASSESS_UNDO') AND NOT EXISTS (
          SELECT 1 FROM loan_penalty_event e JOIN loan_penalty_request r ON r.id=e.request_id
          WHERE e.loan_id=NEW.loan_id AND e.journal_id=NEW.journal_id AND r.amount=NEW.amount AND e.actor_id=NEW.actor_id
            AND e.kind=CASE NEW.kind WHEN 'ASSESS' THEN 'POSTED' ELSE 'REVERSED' END
            AND r.amount=(SELECT sum(amount) FROM loan_penalty_period WHERE request_id=r.id))
        THEN RAISE EXCEPTION 'Verified penalty and matching periods required'; END IF;
        IF NEW.kind='ASSESS_UNDO' AND (SELECT coalesce(sum(amount),0) FROM loan_penalty_allocation WHERE assessment_id=NEW.reverses_id)<>0
        THEN RAISE EXCEPTION 'Reverse dependent collections first'; END IF;
    END IF;
    IF t.kind<>'PENALTY' AND NEW.kind='ASSESS' AND (assessed<>0 OR NEW.amount<>t.amount)$add$);
    def:=pg_get_functiondef('loan_charge_validate(gl_journal)'::regprocedure);
    old_text:='OR n<>2*(SELECT count(*) FROM loan_charge_term WHERE loan_id=c.loan_id)';
    IF strpos(def,old_text)=0 THEN RAISE EXCEPTION 'Missing charge journal guard'; END IF;
    def:=replace(def,old_text,$add$
      OR n<>2*(SELECT count(*) FROM loan_charge_term WHERE loan_id=c.loan_id AND
         (kind='PENALTY')=EXISTS(SELECT 1 FROM loan_penalty_event WHERE journal_id=j.id))
      OR EXISTS(SELECT 1 FROM loan_charge_event x JOIN loan_charge_term t2 ON t2.id=x.term_id
         WHERE x.command_id=c.id AND (t2.kind='PENALTY')<>EXISTS(SELECT 1 FROM loan_penalty_event WHERE journal_id=j.id))$add$);
    old_text:='status IN(''READY_FOR_DISBURSEMENT'',''DISBURSED'',''DISBURSEMENT_REVERSED'')';
    IF strpos(def,old_text)=0 THEN RAISE EXCEPTION 'Missing charge status guard'; END IF;
    EXECUTE replace(def,old_text,'('||old_text||' OR (status IN (''PAR'',''DEFAULTED'') AND EXISTS(SELECT 1 FROM loan_penalty_event WHERE journal_id=j.id)))');
END $$;

CREATE FUNCTION penalty_allocate() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS(SELECT 1 FROM loan_charge_term WHERE id=NEW.term_id AND kind='PENALTY') THEN RETURN NULL; END IF;
    IF NEW.kind IN ('COLLECT','SETTLE') THEN
        INSERT INTO loan_penalty_allocation(collection_id,assessment_id,amount)
        SELECT NEW.id,id,least(due,NEW.amount-prior) FROM (
          SELECT id,due,coalesce(sum(due) OVER (ORDER BY sequence ROWS BETWEEN UNBOUNDED PRECEDING AND 1 PRECEDING),0) prior
          FROM (
            SELECT a.id,a.sequence,a.amount-coalesce(sum(p.amount),0) due FROM loan_charge_event a
            LEFT JOIN loan_penalty_allocation p ON p.assessment_id=a.id
            WHERE a.term_id=NEW.term_id AND a.kind='ASSESS' AND NOT EXISTS(SELECT 1 FROM loan_charge_event u WHERE u.reverses_id=a.id)
            GROUP BY a.id
          ) open_items WHERE due>0
        ) fifo WHERE prior<NEW.amount;
    ELSIF NEW.kind IN ('COLLECT_UNDO','SETTLE_UNDO') THEN
        INSERT INTO loan_penalty_allocation SELECT NEW.id,assessment_id,-amount FROM loan_penalty_allocation WHERE collection_id=NEW.reverses_id;
    ELSE RETURN NULL;
    END IF;
    IF (SELECT abs(sum(amount)) FROM loan_penalty_allocation WHERE collection_id=NEW.id) IS DISTINCT FROM NEW.amount
    THEN RAISE EXCEPTION 'Penalty allocation mismatch'; END IF;
    RETURN NULL;
END $$;
CREATE TRIGGER penalty_allocation AFTER INSERT ON loan_charge_event FOR EACH ROW EXECUTE FUNCTION penalty_allocate();

CREATE FUNCTION penalty_contract_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.financial_snapshot->'penalty' IS DISTINCT FROM OLD.financial_snapshot->'penalty'
      AND NOT loan_record_edit_open(OLD.id) AND EXISTS(SELECT 1 FROM accountant_loan_record WHERE loan_id=OLD.id)
    THEN RAISE EXCEPTION 'Frozen penalty agreement cannot change'; END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER penalty_contract BEFORE UPDATE OF financial_snapshot ON loan_applications FOR EACH ROW EXECUTE FUNCTION penalty_contract_guard();
CREATE INDEX penalty_contracts ON loan_applications(sacco_id,station_id,status,id) WHERE financial_snapshot#>>'{penalty,agreed}'='true';

CREATE FUNCTION penalty_posted_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS(SELECT 1 FROM loan_charge_event e JOIN gl_journal j ON j.id=e.journal_id
        JOIN loan_charge_term t ON t.id=e.term_id AND t.kind='PENALTY'
        WHERE e.loan_id=NEW.loan_id AND j.id=NEW.journal_id AND j.state='POSTED')
    THEN RAISE EXCEPTION 'Penalty must have a matching posted journal'; END IF;
    IF NEW.kind='POSTED' AND (SELECT sum(CASE kind WHEN 'POSTED' THEN amount ELSE -amount END)
        FROM loan_penalty_event e JOIN loan_penalty_request q ON q.id=e.request_id
        WHERE e.loan_id=NEW.loan_id AND kind IN ('POSTED','REVERSED')) >
        (SELECT (financial_snapshot#>>'{penalty,terms,cap}')::numeric FROM loan_applications WHERE id=NEW.loan_id)
    THEN RAISE EXCEPTION 'Agreed penalty limit exceeded'; END IF;
    RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER penalty_posted AFTER INSERT ON loan_penalty_event DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW WHEN (NEW.journal_id IS NOT NULL) EXECUTE FUNCTION penalty_posted_guard();
