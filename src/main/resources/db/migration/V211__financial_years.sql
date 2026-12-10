CREATE TABLE financial_year_policy (
    sacco_id varchar(255) PRIMARY KEY REFERENCES registered_saccos(sacco_id),
    first_year integer NOT NULL CHECK(first_year BETWEEN 1900 AND 9998),
    policy_reference varchar(500) NOT NULL CHECK(btrim(policy_reference)<>''),
    earnings_account uuid,
    created_by uuid NOT NULL REFERENCES members(id),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    FOREIGN KEY(earnings_account,sacco_id) REFERENCES gl_account(id,sacco_id)
);
CREATE TRIGGER financial_year_policy_history BEFORE UPDATE OR DELETE ON financial_year_policy
    FOR EACH ROW EXECUTE FUNCTION gl_protect_evidence();

CREATE TABLE financial_year (
    sacco_id varchar(255) NOT NULL REFERENCES financial_year_policy(sacco_id),
    year integer NOT NULL CHECK(year BETWEEN 1900 AND 9998),
    state varchar(12) NOT NULL CHECK(state IN ('OPEN','IN_REVIEW','CLOSED')),
    revision integer NOT NULL DEFAULT 0 CHECK(revision>=0),
    review_id uuid,
    PRIMARY KEY(sacco_id,year),
    CHECK((state='OPEN')=(review_id IS NULL))
);
CREATE TABLE financial_year_event (
    id uuid PRIMARY KEY,
    sacco_id varchar(255) NOT NULL,
    year integer NOT NULL,
    action varchar(12) NOT NULL CHECK(action IN ('OPEN','PREPARE','CLOSE','REOPEN')),
    actor_id uuid NOT NULL REFERENCES members(id),
    reason varchar(500) NOT NULL CHECK(btrim(reason)<>''),
    related_id uuid REFERENCES financial_year_event(id),
    snapshot jsonb,
    fingerprint varchar(64),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    FOREIGN KEY(sacco_id,year) REFERENCES financial_year(sacco_id,year),
    CHECK((action='PREPARE')=(snapshot IS NOT NULL AND fingerprint IS NOT NULL))
);
ALTER TABLE financial_year ADD FOREIGN KEY(review_id) REFERENCES financial_year_event(id);
CREATE INDEX financial_year_event_history ON financial_year_event(sacco_id,year,created_at DESC,id);
CREATE TRIGGER financial_year_event_history BEFORE UPDATE OR DELETE ON financial_year_event
    FOR EACH ROW EXECUTE FUNCTION gl_protect_evidence();

CREATE TABLE financial_year_evidence (
    id uuid PRIMARY KEY,
    sacco_id varchar(255) NOT NULL,
    year integer NOT NULL,
    station_id varchar(255) NOT NULL,
    cash numeric(18,2) NOT NULL, bank numeric(18,2) NOT NULL,
    mobile numeric(18,2) NOT NULL, principal numeric(18,2) NOT NULL,
    reference varchar(500) NOT NULL CHECK(btrim(reference)<>''),
    document bytea CHECK(octet_length(document) BETWEEN 5 AND 5242880),
    adjustment_journal uuid,
    earnings_journal uuid,
    actor_id uuid NOT NULL REFERENCES members(id),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    FOREIGN KEY(sacco_id,year) REFERENCES financial_year(sacco_id,year),
    FOREIGN KEY(sacco_id,station_id) REFERENCES sacco_stations(sacco_id,station_id),
    FOREIGN KEY(adjustment_journal,sacco_id,station_id) REFERENCES gl_journal(id,sacco_id,station_id),
    FOREIGN KEY(earnings_journal,sacco_id,station_id) REFERENCES gl_journal(id,sacco_id,station_id)
);
CREATE INDEX financial_year_evidence_latest ON financial_year_evidence(sacco_id,year,station_id,created_at DESC,id DESC);
CREATE TRIGGER financial_year_evidence_history BEFORE UPDATE OR DELETE ON financial_year_evidence
    FOR EACH ROW EXECUTE FUNCTION gl_protect_evidence();

-- The institution fence serializes activation with the old posting paths.
CREATE FUNCTION financial_year_lock(institution text, number integer, exclusive boolean) RETURNS void LANGUAGE plpgsql AS $$
BEGIN
    PERFORM pg_advisory_xact_lock_shared(hashtextextended('FINANCIAL_YEAR_POLICY/'||institution,0));
    IF exclusive THEN
        PERFORM pg_advisory_xact_lock(hashtextextended('FINANCIAL_YEAR/'||institution||'/'||number,0));
    ELSE
        PERFORM pg_advisory_xact_lock_shared(hashtextextended('FINANCIAL_YEAR/'||institution||'/'||number,0));
    END IF;
END $$;

CREATE FUNCTION require_financial_year_posting(institution text, effective date) RETURNS boolean LANGUAGE plpgsql AS $$
DECLARE number integer := extract(year from effective); start_year integer;
BEGIN
    PERFORM financial_year_lock(institution,number,false);
    SELECT first_year INTO start_year FROM financial_year_policy WHERE sacco_id=institution;
    RETURN start_year IS NULL OR (number>=start_year AND EXISTS(
        SELECT 1 FROM financial_year y WHERE y.sacco_id=institution AND y.year=number AND y.state IN ('OPEN','IN_REVIEW')));
END $$;

CREATE FUNCTION financial_year_posting_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.state='POSTED' AND NOT require_financial_year_posting(NEW.sacco_id,NEW.effective_date) THEN
        RAISE EXCEPTION USING ERRCODE='23514', MESSAGE='Financial year is closed or unavailable', CONSTRAINT='financial_year_posting';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER financial_year_journal_guard BEFORE INSERT OR UPDATE OF state,effective_date ON gl_journal
    FOR EACH ROW EXECUTE FUNCTION financial_year_posting_guard();

CREATE FUNCTION financial_year_review_source_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE effective date;
BEGIN
    IF TG_TABLE_NAME='statement_equity_classification' THEN
        SELECT effective_date INTO effective FROM gl_journal WHERE id=NEW.journal_id AND sacco_id=NEW.sacco_id;
    ELSE
        effective=NEW.bank_date;
    END IF;
    IF NOT require_financial_year_posting(NEW.sacco_id,effective) THEN
        RAISE EXCEPTION USING ERRCODE='23514', MESSAGE='Financial year is closed or unavailable', CONSTRAINT='financial_year_posting';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER financial_year_equity_guard BEFORE INSERT ON statement_equity_classification
    FOR EACH ROW EXECUTE FUNCTION financial_year_review_source_guard();
CREATE TRIGGER financial_year_bank_guard BEFORE INSERT OR UPDATE ON bank_disbursement_transfer
    FOR EACH ROW EXECUTE FUNCTION financial_year_review_source_guard();
