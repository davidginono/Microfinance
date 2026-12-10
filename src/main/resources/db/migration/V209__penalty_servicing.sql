-- Split the servicing balances without changing the charge total used by payoff and funding guards.
CREATE VIEW loan_penalty_balance AS
SELECT e.loan_id, sum(CASE WHEN e.kind IN ('ASSESS','COLLECT_UNDO','SETTLE_UNDO') THEN e.amount ELSE -e.amount END) outstanding
FROM loan_charge_event e JOIN loan_charge_term t ON t.id=e.term_id WHERE t.kind='PENALTY' GROUP BY e.loan_id;

CREATE VIEW loan_penalty_collection AS
SELECT e.posting_id,sum(e.amount) amount FROM loan_charge_event e JOIN loan_charge_term t ON t.id=e.term_id
WHERE t.kind='PENALTY' AND e.kind IN ('COLLECT','COLLECT_UNDO','SETTLE','SETTLE_UNDO') GROUP BY e.posting_id;

-- A charge-only receipt has no repayment transaction. It still invalidates an open calculation.
CREATE FUNCTION penalty_cancel_charge_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO loan_penalty_event(id,loan_id,sacco_id,station_id,request_id,actor_id,kind,effective_date,recorded_at,reason,evidence,payload_hash)
    SELECT gen_random_uuid(),loan_id,sacco_id,station_id,id,NEW.actor_id,'CANCELLED',NEW.effective_date,NEW.recorded_at,'','',NEW.id::text
    FROM loan_penalty_pending WHERE loan_id=NEW.loan_id AND operation='POST';
    RETURN NULL;
END $$;
CREATE TRIGGER penalty_charge_changed AFTER INSERT ON loan_charge_event FOR EACH ROW
    WHEN (NEW.kind<>'ASSESS') EXECUTE FUNCTION penalty_cancel_charge_change();

-- Arrears returning to active servicing must not be treated as a fresh disbursement.
DO $$
DECLARE def text; original text := 'AND (OLD.status IS DISTINCT FROM ''PAID'')';
BEGIN
    def:=pg_get_functiondef('loan_charge_lifecycle_guard()'::regprocedure);
    IF strpos(def,original)=0 THEN RAISE EXCEPTION 'Missing funding guard'; END IF;
    EXECUTE replace(def,original,original||' AND OLD.status NOT IN (''PAR'',''DEFAULTED'')');
END $$;
