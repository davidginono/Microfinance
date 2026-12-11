ALTER TABLE loan_product_settings ADD COLUMN monthly_minimum boolean NOT NULL DEFAULT false,
    ADD CONSTRAINT monthly_minimum_product_terms CHECK (NOT monthly_minimum OR
        (interest_method IS NOT DISTINCT FROM 'REDUCING_BALANCE' AND interest_accrual_mode IS NOT NULL
         AND coalesce(repayment_frequency,'MONTHLY')='MONTHLY' AND coalesce(tenure_unit,'MONTHS') <> 'WEEKS'
         AND NOT custom_recording_configuration));

ALTER TABLE loan_applications ALTER COLUMN tenor_months DROP NOT NULL,
    ADD CONSTRAINT monthly_minimum_contract CHECK (
        CASE WHEN financial_snapshot->>'calculationVersion'='MONTHLY_MINIMUM_V1' THEN
            tenor_months IS NULL AND final_due_date IS NULL AND repayment_frequency='MONTHLY'
            AND (financial_snapshot->>'monthlyPrincipalMinimum')::numeric BETWEEN 0.01 AND amount
            AND financial_snapshot->>'monthlyPrincipalMinimum' IS NOT NULL AND financial_snapshot->>'interestRate' IS NOT NULL
            AND financial_snapshot->>'payoffInterest' IS NOT NULL AND financial_snapshot->>'accrualMode' IS NOT NULL
            AND repayment_frequency IS NOT NULL AND financial_snapshot ?& ARRAY['monthlyPrincipalMinimum','interestRate','accrualMode','payoffInterest']
            AND financial_snapshot->>'accrualMode' IN ('DAILY','PERIODIC')
        ELSE tenor_months IS NOT NULL END);

ALTER TABLE loan_ledgers ADD COLUMN monthly_principal_minimum numeric(18,2)
    CHECK (monthly_principal_minimum BETWEEN 0.01 AND principal);

CREATE FUNCTION protect_monthly_minimum_pricing() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.disbursement_date IS NOT NULL
       AND (OLD.financial_snapshot->>'calculationVersion'='MONTHLY_MINIMUM_V1'
            OR NEW.financial_snapshot->>'calculationVersion'='MONTHLY_MINIMUM_V1')
       AND ROW(OLD.financial_snapshot->'calculationVersion', OLD.financial_snapshot->'monthlyPrincipalMinimum',
               OLD.financial_snapshot->'interestRate', OLD.financial_snapshot->'accrualMode', OLD.financial_snapshot->'payoffInterest')
           IS DISTINCT FROM ROW(NEW.financial_snapshot->'calculationVersion', NEW.financial_snapshot->'monthlyPrincipalMinimum',
               NEW.financial_snapshot->'interestRate', NEW.financial_snapshot->'accrualMode', NEW.financial_snapshot->'payoffInterest') THEN
        RAISE EXCEPTION 'Funded monthly minimum terms are immutable';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER monthly_minimum_pricing BEFORE UPDATE OF financial_snapshot ON loan_applications
    FOR EACH ROW EXECUTE FUNCTION protect_monthly_minimum_pricing();

CREATE FUNCTION monthly_minimum_contract_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP='UPDATE' AND NEW.monthly_principal_minimum IS DISTINCT FROM OLD.monthly_principal_minimum THEN
        RAISE EXCEPTION 'Frozen monthly minimum';
    END IF;
    IF NEW.monthly_principal_minimum IS DISTINCT FROM
       (SELECT (financial_snapshot->>'monthlyPrincipalMinimum')::numeric FROM loan_applications
        WHERE id=NEW.loan_application_id AND financial_snapshot->>'calculationVersion'='MONTHLY_MINIMUM_V1') THEN
        RAISE EXCEPTION 'Monthly minimum must match the approved loan';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER monthly_minimum_terms BEFORE INSERT OR UPDATE OF monthly_principal_minimum ON loan_ledgers
    FOR EACH ROW EXECUTE FUNCTION monthly_minimum_contract_guard();

-- A cycle ID identifies the obligation even before any money is received.
-- For extra principal the allocation uses the loan ID, independently of later dues.
CREATE TABLE loan_monthly_minimum_allocation (
    transaction_id uuid NOT NULL REFERENCES loan_repayment_transactions(id),
    cycle_id uuid NOT NULL,
    principal numeric(18,2) NOT NULL CHECK (principal>=0),
    interest numeric(18,2) NOT NULL CHECK (interest>=0),
    excluded numeric(18,2) NOT NULL DEFAULT 0 CHECK (excluded>=0),
    returned numeric(18,2) NOT NULL DEFAULT 0 CHECK(returned>=0),
    PRIMARY KEY(transaction_id,cycle_id),
    CHECK(principal+interest+excluded+returned>0)
);
CREATE TRIGGER monthly_minimum_allocation_immutable BEFORE UPDATE OR DELETE ON loan_monthly_minimum_allocation
    FOR EACH ROW EXECUTE FUNCTION protect_loan_financial_history();

-- The same dated obligations drive previews, posting and historical reports.
-- Staged allocations belong only to an unposted batch preview.
CREATE FUNCTION loan_monthly_minimum_cycles(loan uuid, as_of date, cutoff timestamptz DEFAULT 'infinity',
                                            staged jsonb DEFAULT '[]',before_sequence bigint DEFAULT NULL)
RETURNS TABLE(id uuid, number integer, due_date date, principal numeric, interest numeric,
              principal_paid numeric, interest_paid numeric, opening_balance numeric, closing_balance numeric,
              payoff_interest numeric, excluded numeric)
LANGUAGE sql STABLE AS $$
WITH RECURSIVE contract AS (
    SELECT l.principal, l.monthly_principal_minimum minimum, l.disbursement_date funded,
           a.first_repayment_date anchor,(a.financial_snapshot->>'interestRate')::numeric rate,
           a.financial_snapshot->>'accrualMode' mode, a.financial_snapshot->>'payoffInterest' payoff
    FROM loan_ledgers l JOIN loan_applications a ON a.id=l.loan_application_id
    WHERE l.loan_application_id=loan AND l.monthly_principal_minimum IS NOT NULL AND l.disbursement_date<=as_of
), movements AS MATERIALIZED (
    SELECT t.payment_date dt,p.cycle_id,p.principal*s.sign principal,(p.interest-p.returned)*s.sign interest,p.excluded*s.sign excluded
    FROM loan_repayment_transactions t JOIN loan_monthly_minimum_allocation p ON p.transaction_id=t.id
    CROSS JOIN LATERAL (SELECT CASE WHEN t.kind IN ('REVERSAL','PAYOFF_UNDO') THEN -1 ELSE 1 END sign) s
    WHERE t.loan_application_id=loan AND t.payment_date<=as_of AND t.posted_at<=cutoff AND (before_sequence IS NULL OR t.sequence<before_sequence)
    UNION ALL
    SELECT s.dt,s.cycle_id,s.principal,s.interest,s.excluded FROM jsonb_to_recordset(staged)
        s(dt date,cycle_id uuid,principal numeric,interest numeric,excluded numeric) WHERE s.dt<=as_of
), calendar(n,prev,due) AS (
    SELECT 1,funded,anchor FROM contract
    UNION ALL SELECT n+1,due,(c.anchor+n*interval '1 month')::date FROM calendar CROSS JOIN contract c WHERE due<as_of
), periods AS (
    SELECT d.*,c.*,md5(loan::text||'/'||d.n)::uuid cid,
        c.principal-coalesce(m.before_paid,0) opening,coalesce(m.advance,0) advance,
        coalesce(m.in_cycle,0) in_cycle,coalesce(m.weighted,0) weighted
    FROM calendar d CROSS JOIN contract c CROSS JOIN LATERAL (
        SELECT sum(principal) FILTER(WHERE d.n>1 AND dt<=d.prev) before_paid,
            sum(principal) FILTER(WHERE dt<=d.due AND cycle_id=loan) advance,
            sum(principal) FILTER(WHERE (dt>d.prev OR d.n=1) AND dt<=d.due) in_cycle,
            sum(principal*(least(as_of,d.due)-dt)) FILTER(WHERE (dt>d.prev OR d.n=1) AND dt<=d.due) weighted
        FROM movements
    ) m
), billed(n,amount,total) AS (
    SELECT n,least(minimum,greatest(0,principal-advance))::numeric,least(minimum,greatest(0,principal-advance))::numeric FROM periods WHERE n=1
    UNION ALL SELECT p.n,b.amount,prior.total+b.amount FROM billed prior JOIN periods p ON p.n=prior.n+1
    CROSS JOIN LATERAL (SELECT least(p.minimum,greatest(0,p.principal-p.advance-prior.total)) amount) b
), earned AS (
    SELECT p.*,b.amount,CASE WHEN p.mode='DAILY'
         THEN (p.opening*(least(as_of,p.due)-p.prev)-p.weighted)*p.rate/365
         ELSE p.opening*p.rate/12 END exact_interest
    FROM periods p JOIN billed b USING(n)
), rounded AS (
    SELECT e.*,sum(exact_interest) OVER(ORDER BY n) cumulative FROM earned e
)
SELECT r.cid,r.n,r.due,r.amount,round(r.cumulative,2)-round(r.cumulative-r.exact_interest,2),
    coalesce(p.paid,0),coalesce(p.collected,0),r.opening,r.opening-r.in_cycle,
    CASE WHEN r.due<=as_of
         THEN round(r.cumulative,2)-round(r.cumulative-r.exact_interest,2)
         WHEN r.payoff<>'EXCLUDE_OPEN_PERIOD' AND r.mode='DAILY' THEN round(r.cumulative,2)-round(r.cumulative-r.exact_interest,2)
         WHEN r.payoff<>'EXCLUDE_OPEN_PERIOD' THEN least(round(r.exact_interest,2),round(r.exact_interest*(as_of-r.prev)/(r.due-r.prev),2))
         ELSE 0 END,coalesce(p.excluded,0)
FROM rounded r CROSS JOIN LATERAL (SELECT sum(m.principal) paid,sum(m.interest) collected,sum(m.excluded) excluded
    FROM movements m WHERE m.cycle_id=r.cid) p
WHERE r.opening>0 OR r.in_cycle<>0 OR r.amount>0 OR p.collected<>0 ORDER BY r.n
$$;

CREATE FUNCTION loan_obligations_on(loan uuid, as_of date)
RETURNS TABLE(id uuid,installment_number integer,due_date date,principal numeric,interest numeric,
              principal_paid numeric,interest_paid numeric,interest_excluded numeric,interest_waived numeric,due_interest numeric)
LANGUAGE sql STABLE AS $$
    SELECT i.id,i.installment_number,i.due_date,i.principal,i.interest,i.principal_paid,i.interest_paid,
           i.interest_excluded,i.interest_waived,loan_interest_due(i.id,as_of)
    FROM loan_ledger_installments i WHERE i.loan_application_id=loan
    UNION ALL
    SELECT m.id,m.number,m.due_date,m.principal,m.interest,m.principal_paid,m.interest_paid,m.excluded,0,
           greatest(0,m.interest-m.interest_paid-m.excluded) FROM loan_monthly_minimum_cycles(loan,as_of) m
$$;

CREATE OR REPLACE VIEW lending_shared_credit_obligation AS SELECT * FROM historical_shared_credit_obligation UNION ALL
 SELECT g.loan_id,NULL::uuid,g.sacco_id,g.station_id,b.client_id,(CASE WHEN l.status='DISBURSED' AND coalesce(d.past_due,false) THEN 'PAR' ELSE l.status END)::varchar(255),'JOINT_AND_SEVERAL'::varchar(24),
 l.status IN('DISBURSED','PAR','DEFAULTED','WRITTEN_OFF'),l.status NOT IN('DISBURSED','PAR','DEFAULTED','WRITTEN_OFF'),
 0::numeric,
 CASE WHEN l.status IN('DISBURSED','PAR','DEFAULTED','WRITTEN_OFF') THEN greatest(0,ledger.principal-ledger.principal_paid)+coalesce(d.interest,0)+coalesce(c.outstanding,0)
 ELSE (l.financial_snapshot::jsonb->>'recordedTotalPayable')::numeric END,
 CASE WHEN l.repayment_frequency='WEEKLY' THEN ceil((l.financial_snapshot::jsonb->>'maximumInstallmentAmount')::numeric*5200/12)/100
 ELSE (l.financial_snapshot::jsonb->>'maximumInstallmentAmount')::numeric END,
 (l.status IN('DISBURSED','PAR','DEFAULTED','WRITTEN_OFF') AND (ledger.loan_application_id IS NULL OR f.loan_id IS NULL OR coalesce(d.n,0)=0))
 OR (ledger.loan_application_id IS NULL AND l.financial_snapshot->>'calculationVersion'='MONTHLY_MINIMUM_V1') IS TRUE
 FROM staff_group_loan g JOIN staff_group_borrower b ON b.loan_id=g.loan_id JOIN loan_applications l ON l.id=g.loan_id
 LEFT JOIN loan_ledgers ledger ON ledger.loan_application_id=g.loan_id LEFT JOIN staff_group_funding f ON f.loan_id=g.loan_id
 LEFT JOIN loan_charge_balance c ON c.loan_id=g.loan_id
 LEFT JOIN LATERAL(SELECT count(*) n,sum(interest-interest_paid-interest_excluded-interest_waived) interest,
 bool_or(due_date<current_date AND (principal>principal_paid OR due_interest>0)) past_due FROM loan_obligations_on(g.loan_id,current_date))d ON true
 WHERE l.status NOT IN('DRAFT','WITHDRAWN','PAID','DISBURSEMENT_REVERSED','MANAGER_REJECTED','LOAN_OFFICER_REJECTED','CHAIRPERSON_REJECTED','BOARD_REJECTED','CREDIT_COMMITTEE_REJECTED','ACCOUNTANT_REJECTED','REJECTED');

CREATE OR REPLACE FUNCTION lending_coverage_due(application uuid,cutoff date) RETURNS numeric LANGUAGE sql STABLE AS $$
    SELECT CASE WHEN count(*)>0 THEN coalesce(sum(principal-principal_paid+interest-interest_paid-interest_excluded-interest_waived)
        FILTER(WHERE due_date<cutoff),0) END FROM loan_obligations_on(application,cutoff)
$$;

CREATE FUNCTION validate_monthly_minimum_movement() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE t loan_repayment_transactions; current_loan loan_ledgers;
BEGIN
    IF TG_TABLE_NAME='loan_repayment_transactions' THEN t:=NEW;
    ELSE SELECT * INTO STRICT t FROM loan_repayment_transactions WHERE id=NEW.transaction_id; END IF;
    SELECT * INTO STRICT current_loan FROM loan_ledgers WHERE loan_application_id=t.loan_application_id;
    IF current_loan.monthly_principal_minimum IS NULL THEN
        IF TG_TABLE_NAME='loan_monthly_minimum_allocation' THEN RAISE EXCEPTION 'Monthly minimum contract required'; END IF;
        RETURN NULL;
    END IF;
    IF t.kind NOT IN ('PAYMENT','REVERSAL','PAYOFF','PAYOFF_UNDO') OR EXISTS(SELECT FROM loan_repayment_allocations WHERE transaction_id=t.id)
       OR (SELECT ROW(coalesce(sum(principal),0),coalesce(sum(interest),0),coalesce(sum(excluded),0),coalesce(sum(returned),0))
           FROM loan_monthly_minimum_allocation WHERE transaction_id=t.id)
            IS DISTINCT FROM ROW(t.principal_amount,t.interest_amount,t.future_interest_excluded,t.interest_returned)
       OR EXISTS(SELECT FROM loan_monthly_minimum_allocation p WHERE p.transaction_id=t.id AND
           (p.cycle_id=t.loan_application_id AND (p.interest+p.excluded+p.returned)>0 OR
            p.cycle_id<>t.loan_application_id AND NOT EXISTS(SELECT FROM loan_monthly_minimum_cycles(t.loan_application_id,t.payment_date,'infinity','[]',t.sequence) c WHERE c.id=p.cycle_id)
            AND t.kind NOT IN ('REVERSAL','PAYOFF_UNDO')))
       OR (t.kind IN ('REVERSAL','PAYOFF_UNDO') AND EXISTS(
            SELECT cycle_id,principal,interest,excluded,returned FROM loan_monthly_minimum_allocation WHERE transaction_id=t.id
            EXCEPT SELECT cycle_id,principal,interest,excluded,returned FROM loan_monthly_minimum_allocation WHERE transaction_id=t.reverses_transaction_id)) THEN
       RAISE EXCEPTION 'Monthly minimum allocation must reconcile to the linked transaction';
    END IF;
    RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER monthly_minimum_movement AFTER INSERT ON loan_repayment_transactions
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION validate_monthly_minimum_movement();
-- Reuse the payoff voucher checks for both sources of immutable allocation evidence.
CREATE VIEW loan_payoff_allocation_evidence AS
SELECT transaction_id,installment_id,principal_amount,interest_amount,interest_excluded,interest_returned
FROM loan_repayment_allocations
UNION ALL SELECT transaction_id,cycle_id,principal,interest,excluded,returned FROM loan_monthly_minimum_allocation;

DO $$
DECLARE body text:=pg_get_functiondef('validate_payoff_post(loan_payoff_post)'::regprocedure);
BEGIN
    body:=replace(body,'FROM loan_repayment_allocations','FROM loan_payoff_allocation_evidence');
    body:=replace(body,'OR NOT EXISTS(SELECT 1 FROM loan_monthly_interest_terms WHERE loan_id=p.loan_id AND effective_date<=p.effective_date)',
        'OR NOT (EXISTS(SELECT FROM loan_ledgers WHERE loan_application_id=p.loan_id AND monthly_principal_minimum IS NOT NULL) OR EXISTS(SELECT 1 FROM loan_monthly_interest_terms WHERE loan_id=p.loan_id AND effective_date<=p.effective_date))');
    body:=replace(body,'(SELECT sum(i.principal_paid) FROM loan_ledger_installments i WHERE i.loan_application_id=p.loan_id)',
        '(CASE WHEN l.monthly_principal_minimum IS NULL THEN (SELECT sum(i.principal_paid) FROM loan_ledger_installments i WHERE i.loan_application_id=p.loan_id) ELSE
          (SELECT sum(CASE WHEN kind IN (''PAYMENT'',''PAYOFF'') THEN principal_amount ELSE -principal_amount END) FROM loan_repayment_transactions WHERE loan_application_id=p.loan_id) END)');
    body:=replace(body,'(SELECT sum(i.interest_paid) FROM loan_ledger_installments i WHERE i.loan_application_id=p.loan_id)',
        '(CASE WHEN l.monthly_principal_minimum IS NULL THEN (SELECT sum(i.interest_paid) FROM loan_ledger_installments i WHERE i.loan_application_id=p.loan_id) ELSE
          (SELECT sum((interest_amount-interest_returned)*CASE WHEN kind IN (''PAYMENT'',''PAYOFF'') THEN 1 ELSE -1 END) FROM loan_repayment_transactions WHERE loan_application_id=p.loan_id) END)');
    EXECUTE body;
END $$;

CREATE OR REPLACE FUNCTION staff_group_guarantee_guard()
 RETURNS trigger
 LANGUAGE plpgsql
AS $function$
DECLARE c staff_group_loan; l loan_applications; committed numeric;
BEGIN
 SELECT * INTO c FROM staff_group_loan WHERE loan_id=NEW.loan_id;
 SELECT * INTO l FROM loan_applications WHERE id=NEW.loan_id;
 PERFORM lending_guarantor_capacity_lock(NEW.client_id,c.sacco_id,c.station_id);
 PERFORM lending_personal_capacity(NEW.client_id,c.sacco_id,c.station_id,NEW.loan_id,NEW.amount_cap);
 SELECT sum(amount_cap) INTO committed FROM lending_guarantor_commitment WHERE guarantor_id=NEW.client_id AND sacco_id=c.sacco_id AND loan_id<>NEW.loan_id;
 IF EXISTS(SELECT 1 FROM staff_group_borrower WHERE loan_id=NEW.loan_id AND client_id=NEW.client_id)
 OR NOT EXISTS(SELECT 1 FROM members WHERE id=NEW.client_id AND sacco_id=c.sacco_id AND station_id=c.station_id AND status='ACTIVE' AND is_member)
 OR NEW.amount_cap IS DISTINCT FROM (CASE WHEN l.financial_snapshot->>'calculationVersion'='MONTHLY_MINIMUM_V1' THEN
        (SELECT (g->>'signedAmountCap')::numeric FROM jsonb_array_elements(l.form_data#>'{applicationDetails,guarantors}') g
         WHERE g->>'clientId'=NEW.client_id::text AND g->>'signedOn'=NEW.signed_on::text)
      ELSE (l.financial_snapshot->>'recordedTotalPayable')::numeric END)
 OR NEW.budget<NEW.amount_cap+coalesce(committed,0)
 OR EXISTS(SELECT 1 FROM staff_group_guarantor previous JOIN loan_applications a ON a.id=previous.loan_id WHERE previous.client_id=NEW.client_id AND a.sacco_id=c.sacco_id
   AND a.status NOT IN('PAID','WITHDRAWN','DISBURSEMENT_REVERSED','REJECTED') AND previous.budget<NEW.amount_cap+coalesce(committed,0))
 OR NEW.signed_on>(c.recorded_at AT TIME ZONE 'Africa/Dar_es_Salaam')::date
 OR NOT EXISTS(SELECT 1 FROM jsonb_array_elements(l.attachments_json::jsonb) d WHERE d->>'documentPurpose'='GUARANTOR_CONSENT')
 THEN RAISE EXCEPTION 'simpleGroup.error.guarantee';END IF;
 RETURN NEW;
END $function$;

CREATE OR REPLACE FUNCTION client_exit_blockers(institution text, client uuid)
RETURNS TABLE(kind text, branch varchar, loan uuid) LANGUAGE sql STABLE AS $$
    WITH paid AS (
        SELECT a.id,a.station_id FROM loan_applications a
         WHERE a.sacco_id=institution AND a.status='PAID' AND a.applicant_member_id=client
        UNION SELECT a.id,a.station_id FROM staff_group_borrower b JOIN loan_applications a ON a.id=b.loan_id
         WHERE a.sacco_id=institution AND a.status='PAID' AND b.client_id=client
        UNION SELECT a.id,a.station_id FROM lending_group_shared_allocation b
         JOIN lending_group_shared_facility f USING(cycle_id) JOIN loan_applications a ON a.id=f.loan_id
         WHERE a.sacco_id=institution AND a.status='PAID' AND b.client_id=client
    ), checks AS (
        SELECT a.id,a.station_id,l.principal,l.principal_paid,
            CASE WHEN l.monthly_principal_minimum IS NOT NULL THEN (SELECT amount FROM loan_applications WHERE id=a.id) ELSE (SELECT sum(i.principal) FROM loan_ledger_installments i WHERE i.loan_application_id=a.id) END scheduled,
            CASE WHEN l.monthly_principal_minimum IS NOT NULL THEN (SELECT sum(CASE WHEN t.kind IN ('PAYMENT','PAYOFF') THEN p.principal ELSE -p.principal END) FROM loan_repayment_transactions t JOIN loan_monthly_minimum_allocation p ON p.transaction_id=t.id WHERE t.loan_application_id=a.id) ELSE (SELECT sum(i.principal_paid) FROM loan_ledger_installments i WHERE i.loan_application_id=a.id) END allocated,
            EXISTS(SELECT 1 FROM accountant_loan_post p
                JOIN gl_journal j ON j.id=p.journal_id AND j.state='POSTED'
                WHERE p.loan_id=a.id AND p.kind='DISBURSEMENT' AND p.state='POSTED') posted_opening,
            (EXISTS(SELECT FROM loan_monthly_minimum_cycles(a.id,(current_timestamp AT TIME ZONE 'Africa/Dar_es_Salaam')::date) m WHERE l.monthly_principal_minimum IS NOT NULL AND m.interest>m.interest_paid+m.excluded) OR EXISTS(SELECT 1 FROM loan_ledger_installments i WHERE i.loan_application_id=a.id
                AND loan_interest_unpaid(i.id,(current_timestamp AT TIME ZONE 'Africa/Dar_es_Salaam')::date,true)>0)) interest_due
        FROM paid a LEFT JOIN loan_ledgers l ON l.loan_application_id=a.id
    )
    SELECT * FROM client_exit_base_blockers(institution,client)
    UNION
    SELECT CASE WHEN NOT posted_opening OR principal IS DISTINCT FROM scheduled OR principal_paid IS DISTINCT FROM allocated
                THEN 'UNVERIFIED' ELSE 'BALANCE' END,station_id,id
      FROM checks WHERE NOT posted_opening OR principal IS DISTINCT FROM scheduled OR principal_paid IS DISTINCT FROM allocated OR interest_due
$$;

CREATE CONSTRAINT TRIGGER monthly_minimum_parts AFTER INSERT ON loan_monthly_minimum_allocation
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION validate_monthly_minimum_movement();
