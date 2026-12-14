-- The opening journal owns the GL effect. Migration vouchers describe activity already included in that opening.
CREATE TABLE branch_migration (
    id uuid PRIMARY KEY, sacco_id text NOT NULL, station_id text NOT NULL, maker uuid NOT NULL REFERENCES members(id),
    cutoff date NOT NULL, revision integer NOT NULL DEFAULT 0, state text NOT NULL DEFAULT 'DRAFT'
        CHECK (state IN ('DRAFT','FROZEN','POSTED','RETURNED')),
    draft jsonb, catalog_hash text, approval_required boolean, previous_id uuid UNIQUE, workbook_key uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(), UNIQUE(id,sacco_id,station_id),
    FOREIGN KEY(sacco_id,station_id) REFERENCES sacco_stations(sacco_id,station_id),
    FOREIGN KEY(previous_id,sacco_id,station_id) REFERENCES branch_migration(id,sacco_id,station_id),
    CHECK(state='DRAFT' OR (draft IS NOT NULL AND approval_required IS NOT NULL))
);
CREATE UNIQUE INDEX branch_migration_accepted ON branch_migration(sacco_id,station_id) WHERE state IN ('FROZEN','POSTED');
CREATE INDEX branch_migration_history ON branch_migration(sacco_id,station_id,updated_at DESC,id);

CREATE TABLE branch_migration_loan (
    id uuid PRIMARY KEY, batch uuid NOT NULL, sacco_id text NOT NULL, station_id text NOT NULL, source_row integer NOT NULL,
    client_id uuid REFERENCES members(id), group_id uuid, product_id uuid NOT NULL REFERENCES loan_product_settings(id),
    principal_account uuid NOT NULL, interest_account uuid NOT NULL, initial_principal numeric(18,2) NOT NULL,
    cutoff_principal numeric(18,2) NOT NULL CHECK(cutoff_principal BETWEEN 0 AND initial_principal),
    UNIQUE(batch,source_row), UNIQUE(id,sacco_id,station_id),
    FOREIGN KEY(batch,sacco_id,station_id) REFERENCES branch_migration(id,sacco_id,station_id),
    FOREIGN KEY(principal_account,sacco_id) REFERENCES gl_account(id,sacco_id),
    FOREIGN KEY(interest_account,sacco_id) REFERENCES gl_account(id,sacco_id),
    FOREIGN KEY(group_id,sacco_id,station_id) REFERENCES lending_group(id,sacco_id,station_id),
    CHECK(client_id IS NOT NULL OR group_id IS NOT NULL)
);
CREATE TABLE branch_migration_voucher (
    id uuid PRIMARY KEY, batch uuid NOT NULL, sacco_id text NOT NULL, station_id text NOT NULL, source_row integer NOT NULL,
    number text NOT NULL UNIQUE, type text NOT NULL CHECK(type IN ('RECEIPT','PAYMENT','JOURNAL')),
    effective_date date NOT NULL, party_id uuid, party text NOT NULL, description text NOT NULL, money_account uuid,
    total numeric(18,2) NOT NULL CHECK(total>0), lines jsonb NOT NULL CHECK(jsonb_typeof(lines)='array' AND jsonb_array_length(lines)>0),
    UNIQUE(batch,source_row), FOREIGN KEY(batch,sacco_id,station_id) REFERENCES branch_migration(id,sacco_id,station_id),
    FOREIGN KEY(money_account,sacco_id) REFERENCES gl_account(id,sacco_id)
);
CREATE INDEX branch_migration_voucher_register ON branch_migration_voucher(sacco_id,station_id,type,effective_date DESC,id);
CREATE INDEX branch_migration_party_history ON branch_migration_voucher(sacco_id,station_id,party_id,effective_date DESC,id);
CREATE TABLE branch_migration_receipt (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(), voucher_id uuid NOT NULL REFERENCES branch_migration_voucher(id),
    loan_id uuid NOT NULL REFERENCES branch_migration_loan(id), principal numeric(18,2) NOT NULL, interest numeric(18,2) NOT NULL,
    fees numeric(18,2) NOT NULL, remaining_principal numeric(18,2), remaining_interest numeric(18,2),
    UNIQUE(loan_id,voucher_id)
);
CREATE TRIGGER branch_migration_receipt_keep BEFORE UPDATE OR DELETE ON branch_migration_receipt
    FOR EACH ROW EXECUTE FUNCTION gl_protect_evidence();
CREATE TRIGGER branch_migration_voucher_immutable BEFORE UPDATE OR DELETE ON branch_migration_voucher
    FOR EACH ROW EXECUTE FUNCTION gl_protect_evidence();
CREATE TRIGGER branch_migration_loan_immutable BEFORE UPDATE OR DELETE ON branch_migration_loan
    FOR EACH ROW EXECUTE FUNCTION gl_protect_evidence();

CREATE FUNCTION branch_migration_freeze() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.state='DRAFT' AND NEW.state IN ('DRAFT','FROZEN') AND
       ROW(NEW.id,NEW.sacco_id,NEW.station_id,NEW.cutoff,NEW.maker,NEW.previous_id,NEW.workbook_key,NEW.catalog_hash) IS NOT DISTINCT FROM
       ROW(OLD.id,OLD.sacco_id,OLD.station_id,OLD.cutoff,OLD.maker,OLD.previous_id,OLD.workbook_key,OLD.catalog_hash) THEN RETURN NEW; END IF;
    IF OLD.state='FROZEN' AND NEW.state IN ('POSTED','RETURNED') AND
       (to_jsonb(NEW)-ARRAY['updated_at','state'])=(to_jsonb(OLD)-ARRAY['updated_at','state']) AND
       EXISTS(SELECT 1 FROM branch_opening_request q WHERE (q.id,q.sacco_id,q.station_id)=(OLD.id,OLD.sacco_id,OLD.station_id)
          AND q.state=NEW.state AND q.opening_date=OLD.cutoff AND q.maker=OLD.maker) THEN RETURN NEW; END IF;
    RAISE EXCEPTION 'Frozen migration cannot be changed';
END $$;
CREATE TRIGGER branch_migration_freeze BEFORE UPDATE ON branch_migration FOR EACH ROW EXECUTE FUNCTION branch_migration_freeze();
CREATE TRIGGER branch_migration_keep BEFORE DELETE ON branch_migration FOR EACH ROW WHEN (OLD.state<>'DRAFT') EXECUTE FUNCTION gl_protect_evidence();

-- Pending imports contribute the reviewed cutoff schedule. Published imports use their verified cutoff
-- principal as baseline for subsequent dated payments. Original principal remains on each contract.
CREATE OR REPLACE FUNCTION branch_opening_controls_agree(request uuid, institution text, branch text, opening_day date)
RETURNS boolean LANGUAGE sql STABLE AS $$
 WITH positions AS (
   SELECT b.principal_account_id account_id,
       coalesce(origin.cutoff_principal,l.principal)-coalesce(p.paid,0) outstanding
   FROM loan_ledgers l LEFT JOIN loan_product_account_binding b ON b.loan_id=l.loan_application_id AND b.sacco_id=l.sacco_id AND b.station_id=l.station_id
   LEFT JOIN branch_migration_loan origin ON origin.id=l.loan_application_id
   LEFT JOIN LATERAL (SELECT sum(CASE WHEN x.kind='REVERSAL' THEN -x.principal_amount ELSE x.principal_amount END) paid
       FROM accountant_loan_post x WHERE x.loan_id=l.loan_application_id AND x.sacco_id=institution AND x.station_id=branch
       AND x.state='POSTED' AND x.effective_date<=opening_day AND x.kind IN ('PAYMENT','REVERSAL')) p ON true
   WHERE l.sacco_id=institution AND l.station_id=branch AND l.disbursement_date<=opening_day
   UNION ALL
   SELECT (j->>'principalAccount')::uuid,(j->>'outstanding')::numeric
   FROM branch_migration m CROSS JOIN LATERAL jsonb_array_elements(m.draft->'loans') j
   WHERE m.id=request AND m.sacco_id=institution AND m.station_id=branch AND m.cutoff=opening_day AND m.state='FROZEN'
     AND NOT EXISTS(SELECT 1 FROM branch_migration_loan ml JOIN loan_ledgers ll ON ll.loan_application_id=ml.id
                    WHERE ml.batch=m.id AND ml.source_row=(j->>'row')::int)
 ), actual AS (SELECT account_id,sum(outstanding) amount FROM positions GROUP BY account_id),
 proposed AS (
   SELECT a.id account_id,e.debit-e.credit amount FROM branch_opening_entry e JOIN gl_account a ON a.id=e.account_id AND a.sacco_id=e.sacco_id
   WHERE e.request_id=request AND e.sacco_id=institution AND
     (a.purpose IN ('LOAN_PRINCIPAL','INTEREST_RECEIVABLE','FEE_RECEIVABLE','ALLOWANCE') OR EXISTS(SELECT 1 FROM actual WHERE account_id=a.id))
 )
 SELECT NOT EXISTS(SELECT 1 FROM actual FULL JOIN proposed USING(account_id) WHERE coalesce(actual.amount,0)<>coalesce(proposed.amount,0));
$$;

-- An origin exists only for the frozen detail on a posted opening. It is never a funding journal.
CREATE FUNCTION branch_migration_origin(application uuid, institution text, branch text)
RETURNS boolean LANGUAGE sql STABLE AS $$
 SELECT EXISTS(SELECT 1 FROM branch_migration_loan l JOIN branch_migration m ON m.id=l.batch
   JOIN branch_opening_request q ON (q.id,q.sacco_id,q.station_id)=(m.id,m.sacco_id,m.station_id)
   WHERE l.id=application AND l.sacco_id=institution AND l.station_id=branch AND q.state='POSTED' AND m.state IN ('FROZEN','POSTED'));
$$;
CREATE FUNCTION branch_migration_loan_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF NOT EXISTS(SELECT 1 FROM branch_migration m JOIN branch_opening_request q ON q.id=m.id
   CROSS JOIN LATERAL jsonb_array_elements(m.draft->'loans') l
   WHERE (m.id,m.sacco_id,m.station_id)=(NEW.batch,NEW.sacco_id,NEW.station_id) AND m.state='FROZEN' AND q.state='POSTED'
   AND m.cutoff=q.opening_date AND (l->>'row')::int=NEW.source_row AND
   ROW((l->>'client')::uuid,(l->>'group')::uuid,(l->>'product')::uuid,(l->>'principalAccount')::uuid,(l->>'interestAccount')::uuid,
     (l->>'original')::numeric,(l->>'outstanding')::numeric) IS NOT DISTINCT FROM
   ROW(NEW.client_id,NEW.group_id,NEW.product_id,NEW.principal_account,NEW.interest_account,NEW.initial_principal,NEW.cutoff_principal))
 THEN RAISE EXCEPTION 'Migration row does not match the verified branch opening'; END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER branch_migration_source BEFORE INSERT ON branch_migration_loan FOR EACH ROW EXECUTE FUNCTION branch_migration_loan_guard();
CREATE FUNCTION branch_migration_document_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF TG_TABLE_NAME='branch_migration_receipt' THEN
    IF NOT EXISTS(SELECT 1 FROM branch_migration_loan o JOIN branch_migration_voucher v ON v.batch=o.batch
        JOIN branch_migration m ON m.id=o.batch AND m.state='FROZEN'
        WHERE o.id=NEW.loan_id AND v.id=NEW.voucher_id AND v.type='RECEIPT')
    THEN RAISE EXCEPTION 'Receipt requires a matching loan and voucher in the opening'; END IF;
 ELSIF NOT EXISTS(SELECT 1 FROM branch_migration m JOIN branch_opening_request q ON q.id=m.id AND q.state='POSTED'
      CROSS JOIN LATERAL jsonb_array_elements(m.draft->'vouchers') v
      WHERE (m.id,m.sacco_id,m.station_id)=(NEW.batch,NEW.sacco_id,NEW.station_id) AND m.state='FROZEN'
        AND (v->>'row')::int=NEW.source_row AND v->>'type'=NEW.type AND (v->>'date')::date=NEW.effective_date
        AND v->>'description'=NEW.description AND v->>'partyName'=NEW.party
        AND (v->>'party')::uuid IS NOT DISTINCT FROM NEW.party_id AND (v->>'money')::uuid IS NOT DISTINCT FROM NEW.money_account
        AND (v->>'total')::numeric=NEW.total)
 THEN RAISE EXCEPTION 'Historical voucher must match its verified opening'; END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER branch_migration_document_source BEFORE INSERT ON branch_migration_voucher
 FOR EACH ROW EXECUTE FUNCTION branch_migration_document_guard();
CREATE TRIGGER branch_migration_receipt_source BEFORE INSERT ON branch_migration_receipt
 FOR EACH ROW EXECUTE FUNCTION branch_migration_document_guard();
ALTER TABLE branch_migration_loan ADD CONSTRAINT migration_contract FOREIGN KEY(id,sacco_id,station_id)
 REFERENCES loan_applications(id,sacco_id,station_id) DEFERRABLE INITIALLY DEFERRED;

-- Admit verified migration as an additional source for typed contracts. The original checks still
-- apply to ordinary originations, changes in group liability, disbursements and current decisions.
DO $migration$
DECLARE fn text; before_text text; after_text text; definition text;
BEGIN
 FOR fn,before_text,after_text IN SELECT * FROM (VALUES
 ('accountant_loan_record_scope','a.status=''RECORDED''','(a.status=''RECORDED'' OR branch_migration_origin(a.id,a.sacco_id,a.station_id))'),
 ('staff_group_application_guard','IF NEW.applicant_member_id IS NULL AND (','IF NEW.applicant_member_id IS NULL AND NOT branch_migration_origin(NEW.id,NEW.sacco_id,NEW.station_id) AND ('),
 ('staff_group_origination_commit','IF NEW.applicant_member_id IS NULL AND NOT EXISTS','IF NEW.applicant_member_id IS NULL AND NOT branch_migration_origin(NEW.id,NEW.sacco_id,NEW.station_id) AND NOT EXISTS'),
 ('lending_group_shared_commit','IF cycle IS NULL AND NOT EXISTS','IF cycle IS NULL AND NOT branch_migration_origin(NEW.id,NEW.sacco_id,NEW.station_id) AND NOT EXISTS'),
 ('lending_group_organization_funding_guard','AND NOT EXISTS(SELECT 1 FROM staff_group_funding WHERE loan_id=NEW.id)',
  'AND NOT EXISTS(SELECT 1 FROM staff_group_funding WHERE loan_id=NEW.id) AND NOT EXISTS(SELECT 1 FROM branch_migration_loan o JOIN loan_borrower_party b ON b.group_id=o.group_id AND b.group_station_id=o.station_id AND b.sacco_id=o.sacco_id AND b.kind=''JOINT_GROUP'' WHERE b.id=NEW.borrower_party_id AND o.id=NEW.id AND o.client_id IS NULL AND branch_migration_origin(o.id,NEW.sacco_id,NEW.station_id))'),
 ('loan_borrower_identity_guard','IF party.kind=''JOINT_GROUP''','IF party.kind=''JOINT_GROUP'' AND NEW.applicant_member_id IS NULL AND party.group_station_id=NEW.station_id AND EXISTS(SELECT 1 FROM branch_migration_loan l WHERE l.id=NEW.id AND l.group_id=party.group_id AND branch_migration_origin(l.id,NEW.sacco_id,NEW.station_id)) THEN RETURN NEW; END IF; IF party.kind=''JOINT_GROUP'''),
 ('loan_ledger_borrower_guard','SELECT loan_id,sacco_id,station_id FROM lending_group_org_funding','SELECT id AS loan_id,sacco_id,station_id FROM branch_migration_loan WHERE client_id IS NULL AND branch_migration_origin(id,sacco_id,station_id) UNION ALL SELECT loan_id,sacco_id,station_id FROM lending_group_org_funding'),
 ('accountant_loan_commit','l.principal_paid<>(SELECT','l.principal_paid-coalesce((SELECT initial_principal-cutoff_principal FROM branch_migration_loan WHERE id=p.loan_id AND branch_migration_origin(id,p.sacco_id,p.station_id)),0)<>(SELECT'),
 ('accountant_loan_commit','l.interest_paid<>(SELECT','l.interest_paid-coalesce((SELECT sum((s->>''interest'')::numeric-(s->>''unpaidInterest'')::numeric) FROM branch_migration_loan o JOIN branch_migration m ON m.id=o.batch CROSS JOIN LATERAL jsonb_array_elements(m.draft->''loans'') c CROSS JOIN LATERAL jsonb_array_elements(c->''instalments'') s WHERE o.id=p.loan_id AND (c->>''row'')::int=o.source_row AND branch_migration_origin(o.id,p.sacco_id,p.station_id)),0)<>(SELECT'),
 ('product_account_binding_commit','IF NOT EXISTS','IF NOT (NEW.source=''MIGRATION'' AND EXISTS(SELECT 1 FROM branch_migration_loan m WHERE m.id=NEW.loan_id AND m.principal_account=NEW.principal_account_id AND m.interest_account=NEW.interest_account_id AND m.product_id=NEW.product_id AND branch_migration_origin(m.id,NEW.sacco_id,NEW.station_id))) AND NOT EXISTS')
 ) edits(fn,old_fragment,new_fragment) LOOP
   definition=pg_get_functiondef((fn||'()')::regprocedure);
   IF strpos(definition,before_text)=0 THEN RAISE EXCEPTION 'Missing migration-source integration on %',fn; END IF;
   EXECUTE replace(definition,before_text,after_text);
 END LOOP;
END $migration$;
ALTER TABLE loan_product_account_binding DROP CONSTRAINT loan_product_account_binding_source_check;
ALTER TABLE loan_product_account_binding ADD CONSTRAINT loan_product_account_binding_source_check
 CHECK(source IN('DISBURSEMENT','EXISTING_LOAN','MIGRATION'));

CREATE FUNCTION publish_branch_migration() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE m branch_migration; contracts integer; last_no bigint; item jsonb; application uuid; borrower uuid; first_due date;
        first_inst jsonb; ordinal integer=0; v jsonb; mapped_lines jsonb;
BEGIN
 SELECT * INTO m FROM branch_migration WHERE (id,sacco_id,station_id)=(NEW.id,NEW.sacco_id,NEW.station_id) FOR UPDATE;
 IF NOT FOUND THEN RETURN NEW;END IF;
 IF m.state<>'FROZEN' OR NEW.opening_date<>m.cutoff OR NEW.maker<>m.maker THEN RAISE EXCEPTION 'Migration opening mismatch'; END IF;
 IF NEW.state='RETURNED' THEN UPDATE branch_migration SET state='RETURNED',updated_at=now() WHERE id=m.id;RETURN NEW; END IF;
 contracts=jsonb_array_length(m.draft->'loans');
 IF contracts>0 THEN
   INSERT INTO sacco_loan_app_counter(sacco_id,last_number) VALUES(m.sacco_id,100000+contracts)
    ON CONFLICT(sacco_id) DO UPDATE SET last_number=sacco_loan_app_counter.last_number+contracts RETURNING last_number INTO last_no;
 END IF;
 FOR item IN SELECT * FROM jsonb_array_elements(m.draft->'loans') LOOP
   ordinal=ordinal+1;application=gen_random_uuid();borrower=(item->>'client')::uuid;
   IF borrower IS NOT NULL AND NOT EXISTS(SELECT 1 FROM members c WHERE c.id=borrower AND c.sacco_id=m.sacco_id
        AND c.station_id=m.station_id AND c.status='ACTIVE' AND c.is_member) OR
      item->>'group' IS NOT NULL AND NOT EXISTS(SELECT 1 FROM lending_group g WHERE g.id=(item->>'group')::uuid AND
        g.sacco_id=m.sacco_id AND g.station_id=m.station_id AND g.status='ACTIVE') OR
      borrower IS NOT NULL AND item->>'group' IS NOT NULL AND NOT EXISTS(SELECT 1 FROM lending_group_member gm
        WHERE gm.client_id=borrower AND gm.group_id=(item->>'group')::uuid AND gm.sacco_id=m.sacco_id AND gm.station_id=m.station_id
        AND gm.starts_on<=(item->>'funded')::date AND (gm.ends_on IS NULL OR gm.ends_on>=(item->>'funded')::date))
   THEN RAISE EXCEPTION 'Migration party changed'; END IF;
   IF EXISTS(SELECT 1 FROM jsonb_array_elements(item->'charges') c
       LEFT JOIN LATERAL (SELECT * FROM loan_charge_policy p WHERE p.sacco_id=m.sacco_id AND p.product_id=(item->>'product')::uuid
         AND p.effective_from<=m.cutoff ORDER BY p.effective_from DESC,p.recorded_at DESC,p.id LIMIT 1) cp ON cp.enabled
       WHERE (c->>'unpaid')::numeric<>0 OR c->>'account' IS NULL OR (c->>'account')::uuid IS DISTINCT FROM
           CASE c->>'kind' WHEN 'Application' THEN coalesce(cp.application_account_id,cp.management_account_id)
             WHEN 'Processing' THEN coalesce(cp.processing_account_id,cp.management_account_id) WHEN 'Insurance' THEN cp.insurance_account_id END
         OR NOT EXISTS(SELECT 1 FROM gl_account a WHERE a.id=(c->>'account')::uuid AND a.sacco_id=m.sacco_id AND a.active))
   THEN RAISE EXCEPTION 'Historical charge or mapping changed'; END IF;
   INSERT INTO branch_migration_loan VALUES(application,m.id,m.sacco_id,m.station_id,(item->>'row')::int,borrower,(item->>'group')::uuid,
     (item->>'product')::uuid,(item->>'principalAccount')::uuid,(item->>'interestAccount')::uuid,(item->>'original')::numeric,(item->>'outstanding')::numeric);
   IF borrower IS NULL THEN
      INSERT INTO loan_borrower_party(id,sacco_id,kind,group_id,group_station_id)
        VALUES(gen_random_uuid(),m.sacco_id,'JOINT_GROUP',(item->>'group')::uuid,m.station_id) ON CONFLICT DO NOTHING;
      SELECT id INTO STRICT borrower FROM loan_borrower_party WHERE sacco_id=m.sacco_id AND group_station_id=m.station_id AND group_id=(item->>'group')::uuid AND kind='JOINT_GROUP';
   END IF;
   first_inst=item->'instalments'->0;first_due=(first_inst->>'due')::date;
   INSERT INTO loan_applications(id,sacco_id,station_id,applicant_member_id,borrower_party_id,loan_product_setting_id,loan_type,amount,
      tenor_months,repayment_frequency,first_repayment_date,final_due_date,disbursement_date,loan_id,application_number,status,form_data,
      policy_snapshot,financial_snapshot,repayment_schedule_json,required_guarantors,created_at,updated_at,version)
   SELECT application,m.sacco_id,m.station_id,(item->>'client')::uuid,borrower,p.id,p.loan_type,(item->>'original')::numeric,
      greatest(1,(extract(year from age((item->>'maturity')::date,(item->>'funded')::date))*12+extract(month from age((item->>'maturity')::date,(item->>'funded')::date)))::int),
      upper(item->>'frequency'),first_due,(item->>'maturity')::date,(item->>'funded')::date,nextval('loan_disbursement_number_seq')::text,
      last_no-contracts+ordinal,CASE item->>'state' WHEN 'Settled' THEN 'PAID' ELSE 'DISBURSED' END,
      jsonb_build_object('loanFor',CASE WHEN item->>'group' IS NULL THEN 'INDIVIDUAL' ELSE 'GROUP' END,'migration',m.id),
      jsonb_build_object('product',item->>'productName','coverage',item->>'coverage'),
      jsonb_build_object('interestRate',(item->>'rate')::numeric,
        'interestMethod',CASE item->>'method' WHEN 'Flat' THEN 'FLAT_RATE' ELSE 'REDUCING_BALANCE' END,
        'migrationRateBasis',CASE item->>'basis' WHEN 'Month' THEN 'MONTHLY' WHEN 'Week' THEN 'WEEKLY' ELSE 'ANNUAL' END,
        'repaymentFrequency',upper(item->>'frequency'),'numberOfPayments',CASE WHEN item->>'coverage'='From disbursement' THEN jsonb_array_length(item->'instalments') END),
      item->'instalments',0,now(),now(),0
    FROM loan_product_settings p WHERE p.id=(item->>'product')::uuid AND p.sacco_id=m.sacco_id AND p.active;
   IF NOT FOUND THEN RAISE EXCEPTION 'Migration product changed'; END IF;
   INSERT INTO accountant_loan_record(loan_id,sacco_id,station_id,request_key,payload_hash,actor_id,recorded_at,application_date,requested_principal,first_payment_date,product_name,metadata)
    VALUES(application,m.sacco_id,m.station_id,application,encode(sha256(convert_to(item::text,'UTF8')),'hex'),m.maker,now(),
      (item->>'funded')::date,(item->>'original')::numeric,first_due,item->>'productName',jsonb_build_object('migration',m.id,'coverage',item->>'coverage'));
   INSERT INTO loan_product_account_binding(loan_id,sacco_id,station_id,product_id,principal_account_id,interest_account_id,source,linked_by,linked_at)
    VALUES(application,m.sacco_id,m.station_id,(item->>'product')::uuid,(item->>'principalAccount')::uuid,(item->>'interestAccount')::uuid,'MIGRATION',m.maker,now());
   INSERT INTO loan_ledgers(loan_application_id,sacco_id,station_id,loan_id,applicant_member_id,disbursement_date,principal,principal_paid,interest_paid,created_at)
    SELECT application,m.sacco_id,m.station_id,a.loan_id,a.applicant_member_id,a.disbursement_date,a.amount,a.amount-(item->>'outstanding')::numeric,
      (SELECT sum((i->>'interest')::numeric-(i->>'unpaidInterest')::numeric) FROM jsonb_array_elements(item->'instalments') i),now()
    FROM loan_applications a WHERE a.id=application;
   INSERT INTO loan_ledger_installments(id,loan_application_id,installment_number,due_date,principal,interest,principal_paid,interest_paid)
    SELECT gen_random_uuid(),application,(i->>'number')::int,(i->>'due')::date,(i->>'principal')::numeric,(i->>'interest')::numeric,
      (i->>'principal')::numeric-(i->>'unpaidPrincipal')::numeric,(i->>'interest')::numeric-(i->>'unpaidInterest')::numeric
     FROM jsonb_array_elements(item->'instalments') i;
 END LOOP;
 FOR v IN SELECT * FROM jsonb_array_elements(m.draft->'vouchers') LOOP
    IF (v->>'money' IS NOT NULL AND NOT EXISTS(SELECT 1 FROM gl_account a WHERE a.id=(v->>'money')::uuid
         AND a.sacco_id=m.sacco_id AND a.active AND a.type='ASSET' AND a.purpose IN ('CASH','BANK','MOBILE_MONEY')))
       OR EXISTS(SELECT 1 FROM jsonb_array_elements(v->'lines') l WHERE l->>'account' IS NOT NULL AND
           NOT EXISTS(SELECT 1 FROM gl_account a WHERE a.id=(l->>'account')::uuid AND a.sacco_id=m.sacco_id
             AND a.active AND a.kind='POSTING' AND NOT gl_account_requires_loan_source(a.id)))
    THEN RAISE EXCEPTION 'Voucher account changed'; END IF;
    SELECT jsonb_agg((l.value-'loanRow')||jsonb_build_object('loanId',o.id,'chargeAccount',
        CASE l.value->>'charge' WHEN 'Application' THEN coalesce(cp.application_account_id,cp.management_account_id)
          WHEN 'Processing' THEN coalesce(cp.processing_account_id,cp.management_account_id) WHEN 'Insurance' THEN cp.insurance_account_id END)
        ORDER BY l.ord) INTO mapped_lines
      FROM jsonb_array_elements(v->'lines') WITH ORDINALITY l(value,ord)
      LEFT JOIN branch_migration_loan o ON o.batch=m.id AND o.source_row=(l.value->>'loanRow')::integer
      LEFT JOIN LATERAL (SELECT * FROM loan_charge_policy p WHERE p.sacco_id=m.sacco_id AND p.product_id=o.product_id
        AND p.effective_from<=m.cutoff ORDER BY p.effective_from DESC,p.recorded_at DESC,p.id LIMIT 1) cp ON cp.enabled;
    IF EXISTS(SELECT 1 FROM jsonb_array_elements(mapped_lines) l WHERE l->>'kind'='Charge' AND l->>'chargeAccount' IS NULL)
    THEN RAISE EXCEPTION 'Missing historical charge mapping'; END IF;
    INSERT INTO branch_migration_voucher VALUES(gen_random_uuid(),m.id,m.sacco_id,m.station_id,(v->>'row')::int,
      accounting_next_voucher_number(v->>'type',(v->>'date')::date),v->>'type',(v->>'date')::date,(v->>'party')::uuid,v->>'partyName',
      v->>'description',(v->>'money')::uuid,(v->>'total')::numeric,mapped_lines);
 END LOOP;
 INSERT INTO branch_migration_receipt(voucher_id,loan_id,principal,interest,fees,remaining_principal,remaining_interest)
 WITH receipts AS (
   SELECT v.id,v.effective_date,v.source_row,(l->>'loanId')::uuid loan_id,
     sum((l->>'principal')::numeric) principal,sum((l->>'interest')::numeric) interest,
     sum(CASE WHEN l->>'kind'='Charge' THEN (l->>'amount')::numeric ELSE 0 END) fees
   FROM branch_migration_voucher v CROSS JOIN LATERAL jsonb_array_elements(v.lines) l
   WHERE v.batch=m.id AND v.type='RECEIPT' AND l->>'loanId' IS NOT NULL
   GROUP BY v.id,v.effective_date,v.source_row,(l->>'loanId')::uuid
 )
 SELECT r.id,o.id,r.principal,r.interest,r.fees,
   CASE WHEN item_data->>'coverage'='From disbursement' THEN o.initial_principal-sum(r.principal) OVER chronological END,
   CASE WHEN item_data->>'coverage'='From disbursement' THEN
     (SELECT sum((s->>'interest')::numeric) FROM jsonb_array_elements(item_data->'instalments') s)-sum(r.interest) OVER chronological END
 FROM receipts r JOIN branch_migration_loan o ON o.id=r.loan_id
 JOIN jsonb_array_elements(m.draft->'loans') item_data ON (item_data->>'row')::int=o.source_row
 WINDOW chronological AS (PARTITION BY o.id ORDER BY r.effective_date,r.source_row ROWS UNBOUNDED PRECEDING);
 UPDATE branch_migration SET state='POSTED',updated_at=now() WHERE id=m.id;
 RETURN NEW;
END $$;
CREATE TRIGGER branch_migration_publish AFTER UPDATE OF state ON branch_opening_request FOR EACH ROW
 WHEN(OLD.state='SUBMITTED' AND NEW.state IN ('RETURNED','POSTED')) EXECUTE FUNCTION publish_branch_migration();

CREATE FUNCTION branch_migration_payment_date() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF EXISTS(SELECT 1 FROM branch_migration_loan l JOIN branch_migration m ON m.id=l.batch
    WHERE l.id=NEW.loan_application_id AND NEW.payment_date<=m.cutoff)
 THEN RAISE EXCEPTION 'Live repayment overlaps migration opening'; END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER migration_repayment_boundary BEFORE INSERT ON loan_repayment_transactions FOR EACH ROW EXECUTE FUNCTION branch_migration_payment_date();

CREATE VIEW branch_migration_document AS
 SELECT v.*,m.maker,m.updated_at import_time,client.id client_id,client.member_no client_number,
   (g.id IS NOT NULL OR EXISTS(SELECT 1 FROM jsonb_array_elements(v.lines) l
      JOIN branch_migration_loan ml ON ml.id=(l->>'loanId')::uuid WHERE ml.group_id IS NOT NULL)) has_group,
   EXISTS(SELECT 1 FROM jsonb_array_elements(v.lines) l WHERE l->>'loanId' IS NOT NULL) has_loan
 FROM branch_migration_voucher v JOIN branch_migration m ON (m.id,m.sacco_id,m.station_id)=(v.batch,v.sacco_id,v.station_id)
 LEFT JOIN members client ON client.id=v.party_id AND client.sacco_id=v.sacco_id
 LEFT JOIN lending_group g ON (g.id,g.sacco_id,g.station_id)=(v.party_id,v.sacco_id,v.station_id)
 WHERE m.state='POSTED' AND (v.party_id IS NULL OR client.station_id=v.station_id OR g.id IS NOT NULL);

-- A read source for client statements. Live posting and financial reports continue to use their journals.
CREATE VIEW branch_migration_statement_movement AS
 SELECT * FROM accountant_loan_movement
 UNION ALL
 SELECT h.id,h.loan_id,v.sacco_id,v.station_id,'IMPORTED_RECEIPT','POSTED',null::uuid,null::text,v.effective_date,v.number,
    h.principal+h.interest+h.fees,h.principal,h.interest,h.remaining_principal,v.money_account,o.principal_account,o.interest_account,
    money.name,principal.name,interest.name,null::text,v.description,m.maker,
    v.effective_date::timestamp AT TIME ZONE 'Africa/Dar_es_Salaam',null::uuid,null::uuid,null::uuid
 FROM branch_migration_receipt h JOIN branch_migration_voucher v ON v.id=h.voucher_id
 JOIN branch_migration_loan o ON o.id=h.loan_id AND o.batch=v.batch
 JOIN branch_migration m ON m.id=v.batch AND m.state='POSTED'
 JOIN gl_account principal ON principal.id=o.principal_account JOIN gl_account interest ON interest.id=o.interest_account
 JOIN gl_account money ON money.id=v.money_account;
