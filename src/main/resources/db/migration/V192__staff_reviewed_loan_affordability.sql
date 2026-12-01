-- New group contracts preserve optional source facts for staff review.
ALTER TABLE staff_group_borrower ALTER COLUMN income DROP NOT NULL;
ALTER TABLE staff_group_borrower ALTER COLUMN profile_revision DROP NOT NULL;
ALTER TABLE staff_group_borrower DROP CONSTRAINT staff_group_borrower_income_check;
ALTER TABLE staff_group_borrower ADD CONSTRAINT staff_group_borrower_income_check CHECK (income >= 0);

DO $migration$
DECLARE
    definition text := pg_get_functiondef('staff_group_contract_validate(uuid,boolean)'::regprocedure);
    original text := $old$OR NOT EXISTS (SELECT 1 FROM client_onboarding_revision r WHERE r.id=b.profile_revision
                    AND r.client_id=b.client_id AND r.sacco_id=c.sacco_id AND r.station_id=c.station_id AND r.mode<>'DRAFT'
                    AND (r.profile->>'monthlyIncome')::numeric=b.income
                    AND (application_debt OR (r.profile->>'monthlyDebtRepayments')::numeric=b.debt))$old$;
    replacement text := $new$OR (CASE WHEN c.snapshot->>'debtBasis'='MANUAL_REVIEW' THEN
                    (b.profile_revision IS NULL AND (b.income IS NOT NULL OR b.expenses IS NOT NULL))
                    OR (b.profile_revision IS NOT NULL AND NOT EXISTS (
                        SELECT 1 FROM client_onboarding_revision r WHERE r.id=b.profile_revision
                        AND r.client_id=b.client_id AND r.sacco_id=c.sacco_id AND r.station_id=c.station_id AND r.mode<>'DRAFT'
                        AND (r.profile->>'monthlyIncome')::numeric IS NOT DISTINCT FROM b.income
                        AND (r.profile->>'monthlyExpenses')::numeric IS NOT DISTINCT FROM b.expenses))
                    ELSE NOT EXISTS (SELECT 1 FROM client_onboarding_revision r WHERE r.id=b.profile_revision
                    AND r.client_id=b.client_id AND r.sacco_id=c.sacco_id AND r.station_id=c.station_id AND r.mode<>'DRAFT'
                    AND (r.profile->>'monthlyIncome')::numeric=b.income
                    AND (application_debt OR (r.profile->>'monthlyDebtRepayments')::numeric=b.debt)) END)$new$;
BEGIN
    definition := replace(definition,chr(13),'');
    original := replace(original,chr(13),'');
    replacement := replace(replacement,chr(13),'');
    IF strpos(definition, original)=0 THEN RAISE EXCEPTION 'Group profile guard is missing'; END IF;
    definition := replace(definition, original, replacement);
    definition := replace(definition, '''INTERNAL_LEDGER''),false)', '''INTERNAL_LEDGER'',''MANUAL_REVIEW''),false)');
    definition := replace(definition, 'IF c.snapshot->>''debtBasis''=''INTERNAL_LEDGER'' AND (',
        'IF c.snapshot->>''debtBasis'' IN (''INTERNAL_LEDGER'',''MANUAL_REVIEW'') AND (');
    definition := replace(definition, 'person->>''profileRevision''=b.profile_revision::text',
        '(person->>''profileRevision'') IS NOT DISTINCT FROM b.profile_revision::text');
    EXECUTE definition;
END
$migration$;
