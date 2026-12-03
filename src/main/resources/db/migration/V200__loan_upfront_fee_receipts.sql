CREATE TABLE loan_upfront_fee_post (
 posting_id uuid PRIMARY KEY, loan_id uuid NOT NULL, term_id uuid NOT NULL REFERENCES loan_charge_term(id),
 sacco_id varchar(255) NOT NULL, station_id varchar(255) NOT NULL,
 reverses_id uuid UNIQUE REFERENCES loan_upfront_fee_post(posting_id),
 FOREIGN KEY(posting_id,sacco_id,station_id) REFERENCES accountant_loan_post(id,sacco_id,station_id),
 FOREIGN KEY(loan_id,sacco_id,station_id) REFERENCES loan_applications(id,sacco_id,station_id)
);
CREATE INDEX loan_upfront_fee_loan ON loan_upfront_fee_post(loan_id,term_id);
CREATE TRIGGER loan_upfront_fee_post_history BEFORE UPDATE OR DELETE ON loan_upfront_fee_post
 FOR EACH ROW EXECUTE FUNCTION gl_protect_evidence();

CREATE FUNCTION loan_upfront_fees_paid(loan uuid) RETURNS boolean LANGUAGE sql STABLE AS $$
 SELECT NOT EXISTS (
   SELECT 1 FROM loan_applications a
   CROSS JOIN LATERAL jsonb_each_text(coalesce(a.financial_snapshot::jsonb->'chargeCollection','{}'::jsonb)) c
   WHERE a.id=loan AND c.value='UPFRONT' AND NOT EXISTS(
     SELECT 1 FROM loan_charge_term t JOIN loan_upfront_fee_post u ON u.term_id=t.id AND u.loan_id=t.loan_id
     JOIN accountant_loan_post p ON p.id=u.posting_id AND p.state='POSTED' AND p.amount=t.amount
     WHERE t.loan_id=a.id AND t.kind=c.key AND u.reverses_id IS NULL
       AND NOT EXISTS(SELECT 1 FROM loan_upfront_fee_post z JOIN accountant_loan_post x ON x.id=z.posting_id AND x.state='POSTED'
           WHERE z.reverses_id=u.posting_id)))
$$;

CREATE FUNCTION loan_upfront_funding_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF NEW.status='DISBURSED' AND OLD.status='READY_FOR_DISBURSEMENT' AND NOT loan_upfront_fees_paid(OLD.id) THEN
   RAISE EXCEPTION 'Upfront fee receipt required';
 END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER loan_upfront_funding BEFORE UPDATE ON loan_applications
 FOR EACH ROW EXECUTE FUNCTION loan_upfront_funding_guard();

CREATE FUNCTION loan_upfront_fee_validate(j gl_journal) RETURNS boolean LANGUAGE plpgsql AS $$
DECLARE u loan_upfront_fee_post; p accountant_loan_post; original accountant_loan_post;
 t loan_charge_term; a loan_applications; e loan_charge_event; reversal boolean;
BEGIN
 SELECT q.* INTO u FROM loan_upfront_fee_post q JOIN accountant_loan_post o ON o.id=q.posting_id WHERE o.journal_id=j.id;
 IF NOT FOUND THEN RETURN false; END IF;
 SELECT * INTO p FROM accountant_loan_post WHERE id=u.posting_id;
 SELECT * INTO t FROM loan_charge_term WHERE id=u.term_id;
 SELECT * INTO a FROM loan_applications WHERE id=u.loan_id;
 SELECT * INTO e FROM loan_charge_event WHERE journal_id=j.id;
 reversal:=u.reverses_id IS NOT NULL;
 IF p.state<>'POSTED' OR p.id::text<>j.source_reference OR (p.loan_id,p.sacco_id,p.station_id) IS DISTINCT FROM (u.loan_id,j.sacco_id,j.station_id)
    OR p.actor_id<>j.maker_id OR p.effective_date<>j.effective_date OR p.request_key<>j.request_key OR p.payload_hash<>j.payload_hash
    OR p.recorded_at<>j.posted_at OR t.loan_id<>a.id OR t.kind NOT IN('APPLICATION','PROCESSING') OR t.timing<>'SEPARATE'
    OR p.amount<>t.amount OR p.charge_amount<>t.amount OR p.principal_amount<>0 OR p.interest_amount<>0 OR p.transaction_id IS NOT NULL
    OR a.financial_snapshot::jsonb->'chargeCollection'->>t.kind IS DISTINCT FROM 'UPFRONT'
    OR (e.posting_id,e.term_id,e.loan_id,e.actor_id,e.effective_date,e.amount) IS DISTINCT FROM (p.id,t.id,a.id,j.maker_id,j.effective_date,t.amount)
    OR (SELECT count(*) FROM loan_charge_event WHERE journal_id=j.id)<>1
    OR e.kind<>(CASE WHEN reversal THEN 'COLLECT_UNDO' ELSE 'COLLECT' END)
    OR p.kind<>(CASE WHEN reversal THEN 'REVERSAL' ELSE 'PAYMENT' END)
    OR j.source_type<>(CASE WHEN reversal THEN 'LOAN_CHARGE_REVERSAL' ELSE 'LOAN_CHARGE_RECEIPT' END)
    OR NOT EXISTS(SELECT 1 FROM gl_account g WHERE g.id=p.money_account_id AND g.sacco_id=p.sacco_id
       AND g.active AND g.type='ASSET' AND g.kind='POSTING' AND g.purpose IN('CASH','BANK','MOBILE_MONEY'))
    OR (SELECT count(*) FROM gl_journal_line WHERE journal_id=j.id)<>2
    OR EXISTS((SELECT account_id,debit,credit FROM gl_journal_line WHERE journal_id=j.id) EXCEPT ALL
       (SELECT p.money_account_id,CASE WHEN reversal THEN 0 ELSE t.amount END,CASE WHEN reversal THEN t.amount ELSE 0 END
        UNION ALL SELECT t.receivable_account_id,CASE WHEN reversal THEN t.amount ELSE 0 END,CASE WHEN reversal THEN 0 ELSE t.amount END))
 THEN RAISE EXCEPTION 'Upfront fee receipt must match the agreed charge and cash journal'; END IF;
 IF reversal THEN
   SELECT * INTO original FROM accountant_loan_post WHERE id=u.reverses_id;
   IF p.actor_id=original.actor_id OR p.reverses_id IS DISTINCT FROM original.id OR j.reverses_id IS DISTINCT FROM original.journal_id
     OR (p.loan_id,p.sacco_id,p.station_id,p.money_account_id) IS DISTINCT FROM
        (original.loan_id,original.sacco_id,original.station_id,original.money_account_id)
     OR NOT EXISTS(SELECT 1 FROM loan_charge_event z WHERE z.id=e.reverses_id AND z.posting_id=original.id AND z.term_id=t.id)
   THEN RAISE EXCEPTION 'Independent linked fee receipt correction required'; END IF;
 ELSE
   IF p.reverses_id IS NOT NULL OR j.reverses_id IS NOT NULL OR EXISTS(
      SELECT 1 FROM loan_upfront_fee_post old WHERE old.loan_id=u.loan_id AND old.term_id=u.term_id
       AND old.posting_id<>u.posting_id AND old.reverses_id IS NULL AND NOT EXISTS(
           SELECT 1 FROM loan_upfront_fee_post correction WHERE correction.reverses_id=old.posting_id))
   THEN RAISE EXCEPTION 'Upfront fee already received'; END IF;
 END IF;
 RETURN true;
END $$;

DO $$ DECLARE definition text; marker text:='SELECT * INTO p FROM accountant_loan_post WHERE journal_id=j.id'; BEGIN
 SELECT pg_get_functiondef('loan_charge_validate(gl_journal)'::regprocedure) INTO definition;
 IF strpos(definition,marker)=0 THEN RAISE EXCEPTION 'Charge receipt validation marker missing'; END IF;
 EXECUTE replace(definition,marker,'IF loan_upfront_fee_validate(j) THEN RETURN; END IF; '||marker);
END $$;
