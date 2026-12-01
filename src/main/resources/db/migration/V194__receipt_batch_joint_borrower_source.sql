CREATE OR REPLACE FUNCTION receipt_batch_posted_source() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    posted accountant_loan_receipt;
    batch receipt_batch;
    joint boolean;
BEGIN
    IF NEW.state<>'POSTED' THEN RETURN NULL; END IF;
    SELECT * INTO STRICT posted FROM accountant_loan_receipt WHERE id=NEW.receipt_id;
    SELECT * INTO STRICT batch FROM receipt_batch WHERE id=NEW.batch_id;
    SELECT EXISTS (
        SELECT 1 FROM loan_borrower_party
        WHERE id=posted.borrower_party_id AND sacco_id=NEW.sacco_id AND kind='JOINT_GROUP'
    ) INTO joint;
    IF batch.state<>'POSTING' OR posted.request_key<>NEW.id OR posted.posted_by<>batch.created_by
        OR posted.reverses_id IS NOT NULL OR posted.total<>NEW.total
        OR posted.borrower_party_id::text IS DISTINCT FROM (NEW.form_json->>'clientId')
        OR posted.money_account_id::text IS DISTINCT FROM (NEW.form_json->>'moneyAccountId')
        OR posted.effective_date IS DISTINCT FROM NEW.payment_date
        OR posted.reference IS DISTINCT FROM btrim(NEW.form_json->>'reference')
        OR posted.transaction_count<>jsonb_array_length(NEW.form_json->'rows')
        OR (joint AND (coalesce(posted.payer_name,'')='' OR
            posted.payer_name IS DISTINCT FROM btrim(NEW.form_json->>'loanPayer')))
    THEN RAISE EXCEPTION 'Batch result must link its complete original receipt'; END IF;
    RETURN NULL;
END $$;
