-- New workflow revisions share the existing immutable loan review history.
ALTER TABLE loan_group_rule ADD COLUMN route varchar(12),
 ADD COLUMN sender_group varchar(40), ADD COLUMN payout_group varchar(40);
ALTER TABLE loan_group_rule DROP CONSTRAINT loan_group_rule_steps_check;
ALTER TABLE loan_group_rule ADD CHECK (
 jsonb_typeof(steps)='array' AND jsonb_array_length(steps) BETWEEN
   (CASE WHEN route='DIRECT' THEN 0 ELSE 1 END) AND 10
), ADD CHECK (
 (route IS NULL AND sender_group IS NULL AND payout_group IS NULL)
 OR (route IS NOT NULL AND route IN ('DIRECT','REVIEW') AND payout_group IS NOT NULL
 AND payout_group IN ('LOAN_OFFICER','MANAGER','FINANCE_MANAGER','ACCOUNTANT','ICT_MANAGER','CREDIT_OFFICER','ACCOUNTS_CLERK','CUSTOMER_CARE','ACCOUNTS_CLERK_2')
 AND ((route='REVIEW' AND sender_group IS NULL)
 OR (route='DIRECT' AND sender_group IS NOT NULL AND sender_group IN ('LOAN_OFFICER','MANAGER','FINANCE_MANAGER','ACCOUNTANT','ICT_MANAGER','CREDIT_OFFICER','ACCOUNTS_CLERK','CUSTOMER_CARE','ACCOUNTS_CLERK_2'))))
);
ALTER TABLE loan_group_decision DROP CONSTRAINT loan_group_decision_decision_check;
ALTER TABLE loan_group_decision ADD CHECK (decision IN ('APPROVE','REJECT','VERIFY','RETURN'));

CREATE FUNCTION loan_stage_completion(stage jsonb) RETURNS text LANGUAGE sql IMMUTABLE AS $$
 SELECT CASE WHEN stage->>'action'='VERIFICATION' THEN 'VERIFY' ELSE 'APPROVE' END
$$;

CREATE FUNCTION loan_latest_review_returned(application uuid) RETURNS boolean LANGUAGE sql STABLE AS $$
 SELECT EXISTS(SELECT 1 FROM loan_group_decision d WHERE d.decision='RETURN' AND d.request_id=
  (SELECT id FROM loan_group_request WHERE loan_id=application ORDER BY round DESC LIMIT 1))
$$;

CREATE FUNCTION loan_workflow_payout_allowed(application uuid, actor uuid) RETURNS boolean LANGUAGE sql STABLE AS $$
 SELECT coalesce((SELECT CASE WHEN r.payout_group IS NULL THEN true ELSE EXISTS (
  SELECT 1 FROM members u WHERE u.id=actor AND u.sacco_id=q.sacco_id AND u.station_id=q.station_id
   AND u.status='ACTIVE' AND (u.staff_access_status='ACTIVE' OR (u.staff_access_status='NONE' AND coalesce(u.staff_no,'')=''))
   AND (u.position=r.payout_group OR EXISTS(SELECT 1 FROM member_staff_roles s WHERE s.member_id=u.id AND s.role_name=r.payout_group))
   AND EXISTS(SELECT 1 FROM member_access_claims c WHERE c.member_id=u.id AND c.claim_name='DISBURSEMENT_QUEUE_DISBURSE')
 ) END FROM loan_group_request q JOIN loan_group_rule r ON r.id=q.rule_id
 WHERE q.loan_id=application ORDER BY q.round DESC LIMIT 1),true)
$$;

-- A direct-only setup is the only old configuration that specifies both the route and payout group.
-- Copy it before replacing the scope trigger so a retired configurator does not prevent deployment.
ALTER TABLE loan_group_rule DISABLE TRIGGER loan_group_rule_scope;
INSERT INTO loan_group_rule(id,sacco_id,station_id,product_id,revision,steps,actor_id,recorded_at,route,sender_group,payout_group)
SELECT gen_random_uuid(),d.sacco_id,d.station_id,d.product_id,1,'[]',d.actor_id,d.recorded_at,'DIRECT',d.maker_group,d.funder_group
FROM (SELECT DISTINCT ON (sacco_id,station_id,product_id) * FROM loan_direct_funding_rule
      ORDER BY sacco_id,station_id,product_id,revision DESC) d
WHERE d.enabled AND NOT EXISTS (SELECT 1 FROM loan_group_rule g
 WHERE (g.sacco_id,g.station_id,g.product_id)=(d.sacco_id,d.station_id,d.product_id));
ALTER TABLE loan_group_rule ENABLE TRIGGER loan_group_rule_scope;

CREATE OR REPLACE FUNCTION loan_group_scope() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF TG_TABLE_NAME='loan_group_rule' THEN
  IF NOT EXISTS(SELECT 1 FROM members m WHERE m.id=NEW.actor_id AND m.sacco_id=NEW.sacco_id AND m.station_id=NEW.station_id
    AND m.status='ACTIVE' AND (m.staff_access_status='ACTIVE' OR (m.staff_access_status='NONE' AND m.position<>'MEMBER')))
  THEN RAISE EXCEPTION 'Loan rule actor scope mismatch'; END IF;
  IF EXISTS(SELECT 1 FROM jsonb_array_elements(NEW.steps) s WHERE jsonb_typeof(s)<>'object'
   OR coalesce(s->>'group','') NOT IN('LOAN_OFFICER','MANAGER','FINANCE_MANAGER','ACCOUNTANT','ICT_MANAGER','CREDIT_OFFICER','ACCOUNTS_CLERK','CUSTOMER_CARE','ACCOUNTS_CLERK_2')
   OR coalesce(s->>'action','APPROVAL') NOT IN ('APPROVAL','VERIFICATION')
   OR coalesce(s->>'approvals','') !~ '^(10|[1-9])$')
   OR (SELECT sum((s->>'approvals')::integer) FROM jsonb_array_elements(NEW.steps) s)>50
  THEN RAISE EXCEPTION 'Invalid ordered loan groups'; END IF;
  IF NEW.route='REVIEW' AND NOT EXISTS (
    SELECT 1 FROM jsonb_array_elements(NEW.steps) step WHERE coalesce(step->>'action','APPROVAL')='APPROVAL'
  ) THEN RAISE EXCEPTION 'An approval stage is required'; END IF;
  IF NOT EXISTS(SELECT 1 FROM loan_product_settings WHERE id=NEW.product_id AND sacco_id=NEW.sacco_id)
  THEN RAISE EXCEPTION 'Loan rule product scope mismatch'; END IF;
 ELSE
  IF NOT EXISTS(SELECT 1 FROM members m WHERE m.id=NEW.maker_id AND m.sacco_id=NEW.sacco_id AND m.station_id=NEW.station_id
    AND m.status='ACTIVE' AND (m.staff_access_status='ACTIVE' OR (m.staff_access_status='NONE' AND m.position<>'MEMBER')))
  THEN RAISE EXCEPTION 'Loan request actor scope mismatch'; END IF;
  IF NOT EXISTS(SELECT 1 FROM loan_applications a JOIN loan_group_rule r ON r.id=NEW.rule_id
   WHERE a.id=NEW.loan_id AND a.sacco_id=NEW.sacco_id AND a.station_id=NEW.station_id
   AND (r.route IS DISTINCT FROM 'DIRECT' OR (
     a.applicant_member_id IS NOT NULL AND a.top_up_source_loan_id IS NULL
     AND NOT EXISTS(SELECT 1 FROM member_group_loan WHERE loan_id=a.id)
     AND coalesce(a.required_guarantors,0)=0
     AND NOT coalesce((a.policy_snapshot::jsonb->>'collateralRequired')::boolean,false)
     AND NOT coalesce((a.policy_snapshot::jsonb->>'applicantAttachmentRequired')::boolean,false)
     AND NOT coalesce((a.policy_snapshot::jsonb->>'disbursementProofRequired')::boolean,false)
     AND EXISTS(SELECT 1 FROM members m WHERE m.id=NEW.maker_id
      AND (m.position=r.sender_group OR EXISTS(SELECT 1 FROM member_staff_roles g WHERE g.member_id=m.id AND g.role_name=r.sender_group)))))
   AND (r.route IS NULL OR EXISTS(SELECT 1 FROM accountant_loan_record o WHERE o.loan_id=a.id AND o.actor_id=NEW.maker_id)
      AND NEW.terms_hash=loan_group_terms(a) AND NEW.previous_status=a.status)
   AND r.product_id=a.loan_product_setting_id AND r.sacco_id=a.sacco_id AND r.station_id=a.station_id)
  THEN RAISE EXCEPTION 'Loan request scope mismatch'; END IF;
 END IF;
 RETURN NEW;
END $$;

CREATE OR REPLACE FUNCTION loan_group_decision_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE request loan_group_request; loan loan_applications; plan jsonb; required integer; current_step integer;
BEGIN
 SELECT * INTO request FROM loan_group_request WHERE id=NEW.request_id;
 SELECT * INTO loan FROM loan_applications WHERE id=request.loan_id FOR UPDATE;
 SELECT steps INTO plan FROM loan_group_rule WHERE id=request.rule_id;
 SELECT min(s.ordinality-1) INTO current_step FROM jsonb_array_elements(plan) WITH ORDINALITY s(value,ordinality)
 WHERE (SELECT count(*) FROM loan_group_decision d WHERE d.request_id=request.id AND d.step=s.ordinality-1 AND d.decision=loan_stage_completion(s.value))<(s.value->>'approvals')::integer;
 IF loan.status<>'SUBMITTED' OR current_step IS NULL OR NEW.step<>current_step OR request.terms_hash IS DISTINCT FROM loan_group_terms(loan)
 OR request.id IS DISTINCT FROM (SELECT id FROM loan_group_request WHERE loan_id=loan.id ORDER BY round DESC LIMIT 1)
 OR EXISTS(SELECT 1 FROM loan_group_decision WHERE request_id=request.id AND decision IN ('REJECT','RETURN'))
  OR (CASE WHEN loan_stage_completion(plan->NEW.step)='VERIFY'
          THEN NEW.decision NOT IN ('VERIFY','RETURN') ELSE NEW.decision NOT IN ('APPROVE','REJECT') END)
 OR NEW.actor_id=request.maker_id OR loan_group_related(loan.id,NEW.actor_id)
 OR EXISTS(SELECT 1 FROM accountant_loan_record WHERE loan_id=loan.id AND actor_id=NEW.actor_id)
 OR NOT EXISTS(SELECT 1 FROM members m WHERE m.id=NEW.actor_id AND m.sacco_id=request.sacco_id AND m.station_id=request.station_id
   AND m.status='ACTIVE' AND m.position<>'ADMIN' AND NOT EXISTS(SELECT 1 FROM member_staff_roles r WHERE r.member_id=m.id AND r.role_name='ADMIN')
   AND (m.staff_access_status='ACTIVE' OR (m.staff_access_status='NONE' AND coalesce(m.staff_no,'')=''))
   AND EXISTS(SELECT 1 FROM member_access_claims c WHERE c.member_id=m.id AND c.claim_name='LOAN_RECORDING_VIEW')
   AND EXISTS(SELECT 1 FROM member_access_claims c WHERE c.member_id=m.id AND c.claim_name='LOAN_RECORDING_'||(CASE WHEN NEW.decision='RETURN' THEN 'VERIFY' ELSE NEW.decision END))
   AND (m.position=plan->NEW.step->>'group' OR EXISTS(SELECT 1 FROM member_staff_roles r WHERE r.member_id=m.id AND r.role_name=plan->NEW.step->>'group')))
 THEN RAISE EXCEPTION 'Loan approval step, group or independence mismatch'; END IF;
 RETURN NEW;
END $$;

CREATE OR REPLACE FUNCTION loan_group_funding_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE request loan_group_request; plan jsonb;
BEGIN
 SELECT * INTO request FROM loan_group_request WHERE loan_id=NEW.id ORDER BY round DESC LIMIT 1;
 IF request.id IS NULL THEN
  IF NEW.policy_snapshot::jsonb->>'recordingWorkflowVersion'='GROUP_REVIEW_V1'
   AND NEW.status IN('READY_FOR_DISBURSEMENT','DISBURSED') AND NEW.status IS DISTINCT FROM OLD.status
  THEN RAISE EXCEPTION 'Complete unchanged loan group approval required'; END IF;
  RETURN NEW;
 END IF;
 -- Payment corrections may restore an already-funded loan's active status.
 IF NEW.status IN('READY_FOR_DISBURSEMENT','DISBURSED') AND OLD.status IS DISTINCT FROM NEW.status
 AND NOT (NEW.status='DISBURSED' AND OLD.status IN('PAID','PAR','DEFAULTED','WRITTEN_OFF')
   AND EXISTS(SELECT 1 FROM loan_ledgers WHERE loan_application_id=OLD.id)) THEN
  SELECT steps INTO plan FROM loan_group_rule WHERE id=request.rule_id;
  IF EXISTS(SELECT 1 FROM loan_group_decision WHERE request_id=request.id AND decision IN ('REJECT','RETURN'))
   OR EXISTS(SELECT 1 FROM jsonb_array_elements(plan) WITH ORDINALITY s(value,ordinality)
    WHERE (SELECT count(*) FROM loan_group_decision d WHERE d.request_id=request.id AND d.step=s.ordinality-1 AND d.decision=loan_stage_completion(s.value))<(s.value->>'approvals')::integer)
   OR request.terms_hash IS DISTINCT FROM loan_group_terms(OLD)
   OR request.terms_hash IS DISTINCT FROM loan_group_terms(NEW)
  THEN RAISE EXCEPTION 'Complete unchanged loan group approval required'; END IF;
 END IF;
 RETURN NEW;
END $$;

CREATE OR REPLACE FUNCTION loan_direct_funder_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF NEW.kind='DISBURSEMENT' AND EXISTS(SELECT 1 FROM loan_direct_funding_request q WHERE q.loan_id=NEW.loan_id)
    AND NOT EXISTS(SELECT 1 FROM loan_direct_funding_request q JOIN loan_direct_funding_rule r ON r.id=q.rule_id
      JOIN members u ON u.id=NEW.actor_id AND u.sacco_id=q.sacco_id AND u.station_id=q.station_id AND u.status='ACTIVE'
      WHERE (q.loan_id,q.sacco_id,q.station_id)=(NEW.loan_id,NEW.sacco_id,NEW.station_id)
       AND (u.position=r.funder_group OR EXISTS(
         SELECT 1 FROM member_staff_roles g WHERE g.member_id=u.id AND g.role_name=r.funder_group))) THEN
   RAISE EXCEPTION 'An assigned direct funding staff member is required';
 END IF;
 IF NEW.kind='DISBURSEMENT' AND NOT loan_workflow_payout_allowed(NEW.loan_id,NEW.actor_id)
 THEN RAISE EXCEPTION 'The actor cannot pay out this loan'; END IF;
 RETURN NEW;
END $$;

CREATE OR REPLACE FUNCTION loan_record_editable(application uuid) RETURNS boolean LANGUAGE sql STABLE AS $$
 SELECT EXISTS(SELECT 1 FROM loan_applications l WHERE l.id=application AND l.status='RECORDED'
  AND (NOT EXISTS(SELECT 1 FROM loan_group_request WHERE loan_id=l.id)
    OR loan_latest_review_returned(l.id))
  AND NOT EXISTS(SELECT 1 FROM guarantor_requests WHERE loan_application_id=l.id)
  AND NOT EXISTS(SELECT 1 FROM loan_ledgers WHERE loan_application_id=l.id)
  AND NOT EXISTS(SELECT 1 FROM accountant_loan_post WHERE loan_id=l.id)
  AND NOT EXISTS(SELECT 1 FROM loan_charge_event WHERE loan_id=l.id)
  AND NOT EXISTS(SELECT 1 FROM loan_charge_command WHERE loan_id=l.id)
  AND NOT EXISTS(SELECT 1 FROM lending_group_participant WHERE loan_id=l.id)
  AND NOT EXISTS(SELECT 1 FROM staff_group_funding WHERE loan_id=l.id)
  AND NOT EXISTS(SELECT 1 FROM staff_group_withdrawal WHERE loan_id=l.id)
  AND ((l.applicant_member_id IS NOT NULL AND NOT EXISTS(SELECT 1 FROM staff_group_loan WHERE loan_id=l.id))
    OR (l.applicant_member_id IS NULL AND EXISTS(SELECT 1 FROM staff_group_loan WHERE loan_id=l.id))))
$$;


-- Keep the original return evidence and the edit envelope. Reopen only a returned application.
DO $$ DECLARE definition text; marker text:='IF NEW.status IS DISTINCT FROM OLD.status AND NOT ('; BEGIN
 SELECT pg_get_functiondef('accountant_loan_terms_protect()'::regprocedure) INTO definition;
 IF strpos(definition,marker)=0 THEN RAISE EXCEPTION 'Recorded transition guard marker missing'; END IF;
 EXECUTE replace(definition,marker,marker||$rule$
    (OLD.status='SUBMITTED' AND NEW.status='RECORDED' AND loan_latest_review_returned(OLD.id))
    OR $rule$);
END $$;

CREATE TABLE loan_workflow_setup_wait (
 sacco_id varchar(255) NOT NULL, station_id varchar(255) NOT NULL,
 product_id uuid NOT NULL REFERENCES loan_product_settings(id),
 maker_id uuid NOT NULL REFERENCES members(id),
 PRIMARY KEY (sacco_id,station_id,product_id,maker_id),
 FOREIGN KEY (sacco_id,station_id) REFERENCES sacco_stations(sacco_id,station_id)
);

CREATE INDEX ix_accountant_loan_record_recorder ON accountant_loan_record(sacco_id,station_id,actor_id,loan_id);
