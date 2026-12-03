CREATE TABLE loan_direct_funding_rule (
 id uuid PRIMARY KEY, sacco_id varchar(255) NOT NULL, station_id varchar(255) NOT NULL,
 product_id uuid NOT NULL REFERENCES loan_product_settings(id), revision integer NOT NULL CHECK(revision>0),
 enabled boolean NOT NULL, maker_group varchar(40), funder_group varchar(40),
 actor_id uuid NOT NULL REFERENCES members(id), recorded_at timestamptz NOT NULL,
 UNIQUE(sacco_id,station_id,product_id,revision),
 UNIQUE(id,sacco_id,station_id,product_id),
 FOREIGN KEY(sacco_id,station_id) REFERENCES sacco_stations(sacco_id,station_id),
 CHECK(NOT enabled OR (maker_group IS NOT NULL AND funder_group IS NOT NULL))
);
CREATE TRIGGER loan_direct_funding_rule_history BEFORE UPDATE OR DELETE ON loan_direct_funding_rule
 FOR EACH ROW EXECUTE FUNCTION gl_protect_evidence();

CREATE TABLE loan_direct_funding_request (
 loan_id uuid PRIMARY KEY, sacco_id varchar(255) NOT NULL, station_id varchar(255) NOT NULL, product_id uuid NOT NULL,
 rule_id uuid NOT NULL, maker_id uuid NOT NULL REFERENCES members(id), terms_hash text NOT NULL,
 recorded_at timestamptz NOT NULL,
 FOREIGN KEY(loan_id,sacco_id,station_id) REFERENCES loan_applications(id,sacco_id,station_id),
 FOREIGN KEY(rule_id,sacco_id,station_id,product_id) REFERENCES loan_direct_funding_rule(id,sacco_id,station_id,product_id)
);
CREATE TRIGGER loan_direct_funding_request_history BEFORE UPDATE OR DELETE ON loan_direct_funding_request
 FOR EACH ROW EXECUTE FUNCTION gl_protect_evidence();

CREATE FUNCTION loan_direct_funding_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF NEW.policy_snapshot::jsonb->>'recordingWorkflowVersion'='DIRECT_FUNDING_V1'
    AND NEW.status IN ('READY_FOR_DISBURSEMENT','DISBURSED') AND NEW.status IS DISTINCT FROM OLD.status
    AND NOT (NEW.status='DISBURSED' AND OLD.status IN ('PAID','PAR','DEFAULTED','WRITTEN_OFF')
       AND EXISTS(SELECT 1 FROM loan_ledgers WHERE loan_application_id=OLD.id)) THEN
   IF NOT EXISTS(SELECT 1 FROM loan_direct_funding_request q JOIN loan_direct_funding_rule r ON r.id=q.rule_id
       JOIN accountant_loan_record o ON o.loan_id=q.loan_id
       WHERE (q.loan_id,q.sacco_id,q.station_id,q.product_id)=(NEW.id,NEW.sacco_id,NEW.station_id,NEW.loan_product_setting_id)
         AND r.enabled AND q.maker_id=o.actor_id AND q.terms_hash=loan_group_terms(NEW)
         AND NEW.applicant_member_id IS NOT NULL AND NEW.top_up_source_loan_id IS NULL
         AND coalesce(NEW.required_guarantors,0)=0
         AND NOT coalesce((NEW.policy_snapshot::jsonb->>'collateralRequired')::boolean,false)
         AND NOT coalesce((NEW.policy_snapshot::jsonb->>'disbursementProofRequired')::boolean,false)) THEN
      RAISE EXCEPTION 'Unchanged direct funding request required';
   END IF;
 END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER loan_direct_funding_scope BEFORE UPDATE ON loan_applications
 FOR EACH ROW EXECUTE FUNCTION loan_direct_funding_guard();

CREATE FUNCTION loan_direct_funder_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF NEW.kind='DISBURSEMENT' AND EXISTS(SELECT 1 FROM loan_direct_funding_request q WHERE q.loan_id=NEW.loan_id)
    AND NOT EXISTS(SELECT 1 FROM loan_direct_funding_request q JOIN loan_direct_funding_rule r ON r.id=q.rule_id
      JOIN members u ON u.id=NEW.actor_id AND u.sacco_id=q.sacco_id AND u.station_id=q.station_id AND u.status='ACTIVE'
      WHERE (q.loan_id,q.sacco_id,q.station_id)=(NEW.loan_id,NEW.sacco_id,NEW.station_id)
       AND u.id<>q.maker_id AND (u.position=r.funder_group OR EXISTS(
         SELECT 1 FROM member_staff_roles g WHERE g.member_id=u.id AND g.role_name=r.funder_group))) THEN
   RAISE EXCEPTION 'A different assigned direct funding staff member is required';
 END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER loan_direct_funder_scope BEFORE INSERT ON accountant_loan_post
 FOR EACH ROW EXECUTE FUNCTION loan_direct_funder_guard();

DO $$ DECLARE definition text; marker text:='IF NEW.status IS DISTINCT FROM OLD.status AND NOT ('; BEGIN
 SELECT pg_get_functiondef('accountant_loan_terms_protect()'::regprocedure) INTO definition;
 IF strpos(definition,marker)=0 THEN RAISE EXCEPTION 'Recorded transition guard marker missing'; END IF;
 EXECUTE replace(definition,marker,marker||$rule$
    (OLD.status='RECORDED' AND NEW.status='READY_FOR_DISBURSEMENT'
     AND EXISTS(SELECT 1 FROM loan_direct_funding_request d WHERE d.loan_id=OLD.id))
    OR $rule$);
END $$;

CREATE TABLE loan_disbursement_batch (
 id uuid PRIMARY KEY, sacco_id varchar(255) NOT NULL, station_id varchar(255) NOT NULL,
 account_id uuid NOT NULL, external_reference varchar(100), effective_date date NOT NULL,
 actor_id uuid NOT NULL REFERENCES members(id), payload_hash varchar(64) NOT NULL,
 recorded_at timestamptz NOT NULL, UNIQUE(id,sacco_id,station_id),
 FOREIGN KEY(sacco_id,station_id) REFERENCES sacco_stations(sacco_id,station_id),
 FOREIGN KEY(account_id,sacco_id) REFERENCES gl_account(id,sacco_id)
);
CREATE UNIQUE INDEX loan_disbursement_batch_external
 ON loan_disbursement_batch(sacco_id,account_id,lower(external_reference)) WHERE external_reference IS NOT NULL;
CREATE INDEX loan_disbursement_batch_period ON loan_disbursement_batch(sacco_id,station_id,effective_date DESC,id);
CREATE TABLE loan_disbursement_batch_voucher (
 batch_id uuid NOT NULL, posting_id uuid PRIMARY KEY, sacco_id varchar(255) NOT NULL, station_id varchar(255) NOT NULL,
 FOREIGN KEY(batch_id,sacco_id,station_id) REFERENCES loan_disbursement_batch(id,sacco_id,station_id),
 FOREIGN KEY(posting_id,sacco_id,station_id) REFERENCES accountant_loan_post(id,sacco_id,station_id)
);
CREATE INDEX loan_disbursement_batch_vouchers ON loan_disbursement_batch_voucher(batch_id);
CREATE TRIGGER loan_disbursement_batch_history BEFORE UPDATE OR DELETE ON loan_disbursement_batch
 FOR EACH ROW EXECUTE FUNCTION gl_protect_evidence();
CREATE TRIGGER loan_disbursement_batch_voucher_history BEFORE UPDATE OR DELETE ON loan_disbursement_batch_voucher
 FOR EACH ROW EXECUTE FUNCTION gl_protect_evidence();

CREATE FUNCTION loan_disbursement_batch_voucher_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF NOT EXISTS(SELECT 1 FROM loan_disbursement_batch b JOIN bank_disbursement_pv p
   ON (p.sacco_id,p.station_id,p.money_account_id,p.effective_date)=(b.sacco_id,b.station_id,b.account_id,b.effective_date)
   WHERE b.id=NEW.batch_id AND p.posting_id=NEW.posting_id) THEN
   RAISE EXCEPTION 'Batch voucher must be a posted funding entry for the batch account and date';
 END IF;
 RETURN NEW;
END $$;
CREATE CONSTRAINT TRIGGER loan_disbursement_batch_voucher_scope AFTER INSERT ON loan_disbursement_batch_voucher
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION loan_disbursement_batch_voucher_guard();
