-- Subledger posting uses the same effective-date fence as the official GL.
CREATE FUNCTION financial_year_repayment_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NOT require_financial_year_posting(NEW.sacco_id,NEW.payment_date) THEN
        RAISE EXCEPTION USING ERRCODE='23514', MESSAGE='Financial year is closed or unavailable', CONSTRAINT='financial_year_posting';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER financial_year_repayments BEFORE INSERT ON loan_repayment_transactions
    FOR EACH ROW EXECUTE FUNCTION financial_year_repayment_guard();

-- Hold the review fence when a pending document changes in a reviewed year.
CREATE FUNCTION financial_year_pending_fence() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE effective text; day date;
BEGIN
    IF TG_TABLE_NAME='receipt_batch_item' THEN
        day=NEW.payment_date;
    ELSE
        effective=NEW.form_json->>'effectiveDate';
        IF effective ~ '^[0-9]{4}-[0-9]{2}-[0-9]{2}$' AND pg_input_is_valid(effective,'date') THEN
            day=effective::date;
        END IF;
    END IF;
    IF day IS NOT NULL THEN PERFORM financial_year_lock(NEW.sacco_id,extract(year from day)::integer,false); END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER financial_year_voucher_pending BEFORE INSERT OR UPDATE ON voucher_workflow_item
    FOR EACH ROW EXECUTE FUNCTION financial_year_pending_fence();
CREATE TRIGGER financial_year_receipt_pending BEFORE INSERT OR UPDATE ON receipt_batch_item
    FOR EACH ROW EXECUTE FUNCTION financial_year_pending_fence();

-- Protect new collateral commitments while release and recovery continue.
CREATE FUNCTION client_exit_collateral_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE party uuid;
BEGIN
    FOR party IN SELECT id FROM client_exit_loan_participants(NEW.loan_id) p(id) ORDER BY id LOOP
        PERFORM require_lending_client_available(NEW.sacco_id,party);
    END LOOP;
    RETURN NEW;
END $$;
CREATE TRIGGER client_exit_collateral_pledge BEFORE INSERT ON lending_collateral_event
    FOR EACH ROW WHEN (NEW.kind='PLEDGE') EXECUTE FUNCTION client_exit_collateral_guard();
