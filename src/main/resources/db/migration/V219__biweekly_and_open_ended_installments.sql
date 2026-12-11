-- Approved contracts retain their version, frequency and original cycle identifiers.
ALTER TABLE loan_applications DROP CONSTRAINT loan_applications_repayment_frequency_check;
ALTER TABLE loan_applications ADD CONSTRAINT loan_applications_repayment_frequency_check
    CHECK (repayment_frequency IN ('MONTHLY','WEEKLY','BIWEEKLY'));

ALTER TABLE loan_product_settings DROP CONSTRAINT loan_product_tenure;
ALTER TABLE loan_product_settings ADD CONSTRAINT loan_product_tenure
 CHECK (tenure_unit IS NULL OR (tenure_unit IN ('DAYS','WEEKS','BIWEEKS','MONTHS','YEARS')
  AND min_tenure>0 AND max_tenure>=min_tenure AND (tenure_unit NOT IN ('WEEKS','BIWEEKS') OR max_tenure<=600)));

ALTER TABLE loan_contract_interest_accrual DROP CONSTRAINT loan_contract_interest_accrual_tenure_unit_check;
ALTER TABLE loan_contract_interest_accrual ADD CONSTRAINT loan_contract_interest_accrual_tenure_unit_check
 CHECK (tenure_unit IN ('DAYS','WEEKS','BIWEEKS','MONTHS','YEARS'));

-- Weekly and bi-weekly periodic interest opens at the start of each scheduled repayment period.
CREATE OR REPLACE FUNCTION loan_contract_interest_fraction(mode text, unit text, frequency text,
   disbursement date, prior_due date, due date, as_of date, collectible boolean)
RETURNS numeric LANGUAGE sql IMMUTABLE AS $$
 SELECT CASE
   WHEN as_of<disbursement THEN 0
   WHEN as_of>=due THEN 1
   WHEN mode='DAILY' THEN loan_period_fraction(coalesce(prior_due,disbursement),due,as_of,'ACTUAL_PERIOD')
   WHEN unit='DAYS' THEN
     CASE WHEN prior_due IS NULL THEN loan_period_fraction(disbursement,due,as_of+1,'ACTUAL_PERIOD')
          ELSE loan_period_fraction(prior_due,due,as_of,'ACTUAL_PERIOD') END
   WHEN as_of>=CASE WHEN collectible OR unit IN ('WEEKS','BIWEEKS') OR (unit='MONTHS' AND frequency='MONTHLY')
      THEN coalesce(prior_due+1,disbursement)
      ELSE loan_accrual_bucket_open(disbursement,coalesce(prior_due+1,disbursement),unit)
   END THEN 1
   ELSE 0
 END
$$;

ALTER TABLE loan_product_settings DROP CONSTRAINT monthly_minimum_product_terms;
ALTER TABLE loan_product_settings ADD CONSTRAINT monthly_minimum_product_terms CHECK (NOT monthly_minimum OR
    (interest_method IS NOT DISTINCT FROM 'REDUCING_BALANCE' AND interest_accrual_mode IS NOT NULL
     AND repayment_frequency IN ('MONTHLY','WEEKLY','BIWEEKLY') AND NOT custom_recording_configuration));

ALTER TABLE loan_applications DROP CONSTRAINT monthly_minimum_contract;
ALTER TABLE loan_applications ADD CONSTRAINT monthly_minimum_contract CHECK (
    CASE WHEN financial_snapshot->>'calculationVersion' IN ('MONTHLY_MINIMUM_V1','OPEN_ENDED_V2') THEN
        tenor_months IS NULL AND final_due_date IS NULL AND repayment_frequency IS NOT NULL
        AND CASE WHEN financial_snapshot->>'calculationVersion'='MONTHLY_MINIMUM_V1'
            THEN repayment_frequency='MONTHLY'
            ELSE repayment_frequency IS NOT DISTINCT FROM (financial_snapshot->>'repaymentFrequency') END
        AND (financial_snapshot->>'monthlyPrincipalMinimum')::numeric BETWEEN 0.01 AND amount
        AND financial_snapshot->>'monthlyPrincipalMinimum' IS NOT NULL AND financial_snapshot->>'interestRate' IS NOT NULL
        AND financial_snapshot->>'payoffInterest' IS NOT NULL AND financial_snapshot->>'accrualMode' IS NOT NULL
        AND financial_snapshot->>'accrualMode' IN ('DAILY','PERIODIC')
    ELSE tenor_months IS NOT NULL END);

CREATE OR REPLACE FUNCTION protect_monthly_minimum_pricing() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.disbursement_date IS NOT NULL
       AND (OLD.financial_snapshot->>'calculationVersion' IN ('MONTHLY_MINIMUM_V1','OPEN_ENDED_V2')
            OR NEW.financial_snapshot->>'calculationVersion' IN ('MONTHLY_MINIMUM_V1','OPEN_ENDED_V2'))
       AND ROW(OLD.repayment_frequency, OLD.financial_snapshot->'calculationVersion', OLD.financial_snapshot->'monthlyPrincipalMinimum',
               OLD.financial_snapshot->'interestRate', OLD.financial_snapshot->'accrualMode', OLD.financial_snapshot->'payoffInterest')
           IS DISTINCT FROM ROW(NEW.repayment_frequency, NEW.financial_snapshot->'calculationVersion', NEW.financial_snapshot->'monthlyPrincipalMinimum',
               NEW.financial_snapshot->'interestRate', NEW.financial_snapshot->'accrualMode', NEW.financial_snapshot->'payoffInterest') THEN
        RAISE EXCEPTION 'Funded monthly minimum terms are immutable';
    END IF;
    RETURN NEW;
END $$;

CREATE OR REPLACE FUNCTION monthly_minimum_contract_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP='UPDATE' AND NEW.monthly_principal_minimum IS DISTINCT FROM OLD.monthly_principal_minimum THEN
        RAISE EXCEPTION 'Frozen monthly minimum';
    END IF;
    IF NEW.monthly_principal_minimum IS DISTINCT FROM
       (SELECT (financial_snapshot->>'monthlyPrincipalMinimum')::numeric FROM loan_applications
        WHERE id=NEW.loan_application_id AND financial_snapshot->>'calculationVersion' IN ('MONTHLY_MINIMUM_V1','OPEN_ENDED_V2')) THEN
        RAISE EXCEPTION 'Monthly minimum must match the approved loan';
    END IF;
    RETURN NEW;
END $$;

-- Calculate each due date directly from the original first due date, including short months.
CREATE FUNCTION loan_installment_due_date(anchor date, frequency text, periods integer) RETURNS date
LANGUAGE sql IMMUTABLE STRICT AS $$
    SELECT CASE frequency WHEN 'WEEKLY' THEN anchor + periods*7
                          WHEN 'BIWEEKLY' THEN anchor + periods*14
                          WHEN 'MONTHLY' THEN (anchor+periods*interval '1 month')::date END
$$;

CREATE OR REPLACE FUNCTION loan_monthly_minimum_cycles(loan uuid, as_of date, cutoff timestamptz DEFAULT 'infinity',
                                            staged jsonb DEFAULT '[]',before_sequence bigint DEFAULT NULL)
RETURNS TABLE(id uuid, number integer, due_date date, principal numeric, interest numeric,
              principal_paid numeric, interest_paid numeric, opening_balance numeric, closing_balance numeric,
              payoff_interest numeric, excluded numeric)
LANGUAGE sql STABLE AS $$
WITH RECURSIVE contract AS (
    SELECT l.principal, l.monthly_principal_minimum minimum, l.disbursement_date funded,
           a.first_repayment_date anchor, a.repayment_frequency frequency,(a.financial_snapshot->>'interestRate')::numeric rate,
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
    UNION ALL SELECT n+1,due,loan_installment_due_date(c.anchor,c.frequency,n) FROM calendar CROSS JOIN contract c WHERE due<as_of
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
         ELSE p.opening*p.rate/(CASE p.frequency WHEN 'WEEKLY' THEN 52 WHEN 'BIWEEKLY' THEN 26 ELSE 12 END) END exact_interest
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

CREATE FUNCTION loan_monthly_equivalent(payment numeric,frequency text) RETURNS numeric
LANGUAGE sql IMMUTABLE STRICT AS $$
    SELECT CASE frequency WHEN 'WEEKLY' THEN ceil(payment*5200/12)/100
                          WHEN 'BIWEEKLY' THEN ceil(payment*2600/12)/100
                          WHEN 'MONTHLY' THEN payment END
$$;

CREATE OR REPLACE VIEW lending_shared_credit_obligation AS SELECT * FROM historical_shared_credit_obligation UNION ALL
 SELECT g.loan_id,NULL::uuid,g.sacco_id,g.station_id,b.client_id,(CASE WHEN l.status='DISBURSED' AND coalesce(d.past_due,false) THEN 'PAR' ELSE l.status END)::varchar(255),'JOINT_AND_SEVERAL'::varchar(24),
 l.status IN('DISBURSED','PAR','DEFAULTED','WRITTEN_OFF'),l.status NOT IN('DISBURSED','PAR','DEFAULTED','WRITTEN_OFF'),
 0::numeric,
 CASE WHEN l.status IN('DISBURSED','PAR','DEFAULTED','WRITTEN_OFF') THEN greatest(0,ledger.principal-ledger.principal_paid)+coalesce(d.interest,0)+coalesce(c.outstanding,0)
 ELSE (l.financial_snapshot::jsonb->>'recordedTotalPayable')::numeric END,
 loan_monthly_equivalent((l.financial_snapshot->>'maximumInstallmentAmount')::numeric,l.repayment_frequency),
 (l.status IN('DISBURSED','PAR','DEFAULTED','WRITTEN_OFF') AND (ledger.loan_application_id IS NULL OR f.loan_id IS NULL OR coalesce(d.n,0)=0))
 OR (ledger.loan_application_id IS NULL AND l.financial_snapshot->>'calculationVersion' IN ('MONTHLY_MINIMUM_V1','OPEN_ENDED_V2')) IS TRUE
 FROM staff_group_loan g JOIN staff_group_borrower b ON b.loan_id=g.loan_id JOIN loan_applications l ON l.id=g.loan_id
 LEFT JOIN loan_ledgers ledger ON ledger.loan_application_id=g.loan_id LEFT JOIN staff_group_funding f ON f.loan_id=g.loan_id
 LEFT JOIN loan_charge_balance c ON c.loan_id=g.loan_id
 LEFT JOIN LATERAL(SELECT count(*) n,sum(interest-interest_paid-interest_excluded-interest_waived) interest,
 bool_or(due_date<current_date AND (principal>principal_paid OR due_interest>0)) past_due FROM loan_obligations_on(g.loan_id,current_date))d ON true
 WHERE l.status NOT IN('DRAFT','WITHDRAWN','PAID','DISBURSEMENT_REVERSED','MANAGER_REJECTED','LOAN_OFFICER_REJECTED','CHAIRPERSON_REJECTED','BOARD_REJECTED','CREDIT_COMMITTEE_REJECTED','ACCOUNTANT_REJECTED','REJECTED');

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
 OR NEW.amount_cap IS DISTINCT FROM (CASE WHEN l.financial_snapshot->>'calculationVersion' IN ('MONTHLY_MINIMUM_V1','OPEN_ENDED_V2') THEN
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

-- Preserve the current guarantor-assessment rules and their historical rounding.
DO $$
DECLARE
    body text := pg_get_functiondef('lending_capacity_error(uuid,text,text,date)'::regprocedure);
    weekly text := 'WHEN x.repayment_frequency=''WEEKLY'' THEN scheduled.maximum*52/12';
BEGIN
    IF strpos(body,weekly)=0 THEN RAISE EXCEPTION 'Missing debt frequency calculation'; END IF;
    EXECUTE replace(body,weekly,weekly || ' WHEN x.repayment_frequency=''BIWEEKLY'' THEN scheduled.maximum*26/12');
END $$;
