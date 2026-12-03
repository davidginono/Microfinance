CREATE TABLE loan_funding_return (
 loan_id uuid PRIMARY KEY, sacco_id varchar(255) NOT NULL, station_id varchar(255) NOT NULL,
 actor_id uuid NOT NULL REFERENCES members(id), reason varchar(500) NOT NULL CHECK(length(trim(reason))>0),
 recorded_at timestamptz NOT NULL, UNIQUE(loan_id,sacco_id,station_id),
 FOREIGN KEY(loan_id,sacco_id,station_id) REFERENCES loan_applications(id,sacco_id,station_id)
);
CREATE TABLE loan_funding_replacement (
 returned_id uuid PRIMARY KEY, replacement_id uuid NOT NULL UNIQUE, sacco_id varchar(255) NOT NULL, station_id varchar(255) NOT NULL,
 CHECK(returned_id<>replacement_id),
 FOREIGN KEY(returned_id,sacco_id,station_id) REFERENCES loan_funding_return(loan_id,sacco_id,station_id),
 FOREIGN KEY(replacement_id,sacco_id,station_id) REFERENCES loan_applications(id,sacco_id,station_id)
);
CREATE TRIGGER loan_funding_return_history BEFORE UPDATE OR DELETE ON loan_funding_return FOR EACH ROW EXECUTE FUNCTION gl_protect_evidence();
CREATE TRIGGER loan_funding_replacement_history BEFORE UPDATE OR DELETE ON loan_funding_replacement FOR EACH ROW EXECUTE FUNCTION gl_protect_evidence();

DO $$ DECLARE definition text; marker text:='IF NEW.status IS DISTINCT FROM OLD.status AND NOT ('; BEGIN
 SELECT pg_get_functiondef('accountant_loan_terms_protect()'::regprocedure) INTO definition;
 IF strpos(definition,marker)=0 THEN RAISE EXCEPTION 'Recorded transition guard marker missing'; END IF;
 EXECUTE replace(definition,marker,marker||$rule$
   (OLD.status='READY_FOR_DISBURSEMENT' AND NEW.status='WITHDRAWN'
    AND EXISTS(SELECT 1 FROM loan_funding_return r WHERE r.loan_id=OLD.id AND r.sacco_id=OLD.sacco_id AND r.station_id=OLD.station_id))
   OR $rule$);
END $$;
