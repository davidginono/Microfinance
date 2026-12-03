CREATE FUNCTION loan_funding_return_scope() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF NOT EXISTS(SELECT 1 FROM loan_applications l JOIN members u
    ON (u.id,u.sacco_id,u.station_id)=(NEW.actor_id,l.sacco_id,l.station_id)
    WHERE (l.id,l.sacco_id,l.station_id)=(NEW.loan_id,NEW.sacco_id,NEW.station_id)
      AND l.status='READY_FOR_DISBURSEMENT' AND l.applicant_member_id IS NOT NULL
      AND l.top_up_source_loan_id IS NULL AND u.status='ACTIVE'
      AND NOT EXISTS(SELECT 1 FROM loan_ledgers x WHERE x.loan_application_id=l.id)) THEN
   RAISE EXCEPTION 'Only an unfunded individual loan may be returned from funding';
 END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER loan_funding_return_scope BEFORE INSERT ON loan_funding_return
 FOR EACH ROW EXECUTE FUNCTION loan_funding_return_scope();

DO $$ DECLARE definition text; marker text:='IF TG_OP=''UPDATE'' AND (OLD.status=''WITHDRAWN'''; BEGIN
 SELECT pg_get_functiondef('lending_group_withdrawn_loan_guard()'::regprocedure) INTO definition;
 IF strpos(definition,marker)=0 THEN RAISE EXCEPTION 'Withdrawal guard marker missing'; END IF;
 EXECUTE replace(definition,marker,$guard$
   IF TG_OP='UPDATE' AND NEW.status='WITHDRAWN' AND OLD.status IN ('READY_FOR_DISBURSEMENT','WITHDRAWN')
      AND OLD.applicant_member_id IS NOT NULL AND OLD.top_up_source_loan_id IS NULL
      AND EXISTS(SELECT 1 FROM loan_funding_return r WHERE (r.loan_id,r.sacco_id,r.station_id)=(OLD.id,OLD.sacco_id,OLD.station_id))
      AND NOT EXISTS(SELECT 1 FROM loan_ledgers l WHERE l.loan_application_id=OLD.id) THEN
     RETURN NEW;
   END IF;
 $guard$||marker);
END $$;
