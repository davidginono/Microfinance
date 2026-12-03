ALTER TABLE loan_product_settings DROP CONSTRAINT loan_product_tenure;
ALTER TABLE loan_product_settings ADD CONSTRAINT loan_product_tenure
 CHECK (tenure_unit IS NULL OR (tenure_unit IN ('DAYS','WEEKS','MONTHS','YEARS')
  AND min_tenure>0 AND max_tenure>=min_tenure AND (tenure_unit<>'WEEKS' OR max_tenure<=600)));

ALTER TABLE loan_contract_interest_accrual DROP CONSTRAINT loan_contract_interest_accrual_tenure_unit_check;
ALTER TABLE loan_contract_interest_accrual ADD CONSTRAINT loan_contract_interest_accrual_tenure_unit_check
 CHECK (tenure_unit IN ('DAYS','WEEKS','MONTHS','YEARS'));

-- Weekly periodic interest opens at the start of each scheduled repayment period.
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
   WHEN as_of>=CASE WHEN collectible OR unit='WEEKS' OR (unit='MONTHS' AND frequency='MONTHLY')
      THEN coalesce(prior_due+1,disbursement)
      ELSE loan_accrual_bucket_open(disbursement,coalesce(prior_due+1,disbursement),unit)
   END THEN 1
   ELSE 0
 END
$$;
