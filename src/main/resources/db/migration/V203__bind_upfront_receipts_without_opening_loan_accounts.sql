DO $$
DECLARE reference_constraint text;
BEGIN
 SELECT conname INTO STRICT reference_constraint FROM pg_constraint
 WHERE conrelid='loan_upfront_fee_post'::regclass AND confrelid='accountant_loan_post'::regclass AND contype='f';
 EXECUTE format('ALTER TABLE loan_upfront_fee_post ALTER CONSTRAINT %I DEFERRABLE INITIALLY DEFERRED',reference_constraint);
END $$;

DO $$ DECLARE definition text; marker text:='SELECT * INTO b FROM loan_product_account_binding WHERE loan_id=NEW.loan_id;'; BEGIN
 SELECT pg_get_functiondef('enforce_loan_product_posting_accounts()'::regprocedure) INTO definition;
 IF strpos(definition,marker)=0 THEN RAISE EXCEPTION 'Loan product account guard marker missing'; END IF;
 EXECUTE replace(definition,marker,$guard$
   IF NEW.kind='PAYMENT' AND NEW.interest_account_id IS NULL AND EXISTS(
     SELECT 1 FROM loan_upfront_fee_post u JOIN gl_journal j ON j.id=NEW.journal_id
     WHERE (u.posting_id,u.loan_id,u.sacco_id,u.station_id)=(NEW.id,NEW.loan_id,NEW.sacco_id,NEW.station_id)
       AND u.reverses_id IS NULL AND j.source_type='LOAN_CHARGE_RECEIPT'
       AND (j.sacco_id,j.station_id)=(NEW.sacco_id,NEW.station_id)
   ) THEN RETURN NEW; END IF;
 $guard$||marker);
END $$;

CREATE FUNCTION loan_upfront_fee_commit() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE j gl_journal;
BEGIN
 SELECT g.* INTO j FROM accountant_loan_post p JOIN gl_journal g ON g.id=p.journal_id
 WHERE p.id=NEW.posting_id AND p.state='POSTED' AND g.state='POSTED';
 IF j.id IS NULL OR NOT loan_upfront_fee_validate(j) THEN RAISE EXCEPTION 'A balanced posted upfront fee receipt is required'; END IF;
 RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER loan_upfront_fee_post_commit AFTER INSERT ON loan_upfront_fee_post
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION loan_upfront_fee_commit();
