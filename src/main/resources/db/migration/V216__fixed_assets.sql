CREATE TABLE fixed_asset_command (
    request_key uuid PRIMARY KEY,
    sacco_id varchar(255) NOT NULL REFERENCES registered_saccos(sacco_id),
    station_id varchar(255) NOT NULL,
    kind varchar(16) NOT NULL CHECK (kind IN ('PURCHASE','DEPRECIATION','DISPOSAL')),
    effective_date date NOT NULL,
    maker_id uuid NOT NULL REFERENCES members(id),
    expected_lines jsonb NOT NULL,
    fingerprint varchar(64) NOT NULL,
    UNIQUE(request_key,sacco_id,station_id)
);

CREATE TABLE fixed_asset (
    id uuid PRIMARY KEY,
    sacco_id varchar(255) NOT NULL REFERENCES registered_saccos(sacco_id),
    station_id varchar(255) NOT NULL,
    tag varchar(40) NOT NULL,
    name varchar(160) NOT NULL,
    category varchar(80) NOT NULL,
    acquired_on date NOT NULL,
    ready_on date NOT NULL CHECK (ready_on>=acquired_on),
    cost numeric(18,2) NOT NULL CHECK (cost>0),
    residual numeric(18,2) NOT NULL CHECK (residual>=0 AND residual<=cost),
    life_months integer NOT NULL CHECK (life_months BETWEEN 1 AND 600),
    opening_on date,
    opening_depreciation numeric(18,2) NOT NULL CHECK (opening_depreciation>=0 AND opening_depreciation<=cost-residual),
    cost_account uuid NOT NULL,
    accumulated_account uuid NOT NULL CHECK (accumulated_account<>cost_account),
    expense_account uuid NOT NULL CHECK (expense_account NOT IN (cost_account,accumulated_account)),
    evidence varchar(500) NOT NULL,
    fingerprint varchar(64) NOT NULL,
    maker_id uuid NOT NULL REFERENCES members(id),
    recorded_at timestamptz NOT NULL,
    source_journal uuid,
    purchase_request uuid UNIQUE,
    CHECK ((source_journal IS NULL)<>(purchase_request IS NULL)),
    CHECK ((opening_on IS NOT NULL AND source_journal IS NOT NULL AND opening_on>=acquired_on)
        OR (opening_on IS NULL AND opening_depreciation=0)),
    UNIQUE(id,sacco_id,station_id),
    UNIQUE(sacco_id,station_id,tag),
    FOREIGN KEY(cost_account,sacco_id) REFERENCES gl_account(id,sacco_id),
    FOREIGN KEY(accumulated_account,sacco_id) REFERENCES gl_account(id,sacco_id),
    FOREIGN KEY(expense_account,sacco_id) REFERENCES gl_account(id,sacco_id),
    FOREIGN KEY(source_journal,sacco_id,station_id) REFERENCES gl_journal(id,sacco_id,station_id),
    FOREIGN KEY(purchase_request,sacco_id,station_id) REFERENCES fixed_asset_command(request_key,sacco_id,station_id)
);
CREATE INDEX fixed_asset_source ON fixed_asset(source_journal) WHERE source_journal IS NOT NULL;
CREATE INDEX fixed_asset_ready ON fixed_asset(sacco_id,station_id,ready_on,id);

CREATE TABLE fixed_asset_event (
    request_key uuid NOT NULL,
    asset_id uuid NOT NULL,
    sacco_id varchar(255) NOT NULL,
    station_id varchar(255) NOT NULL,
    prior_depreciation numeric(18,2) NOT NULL CHECK (prior_depreciation>=0),
    depreciation numeric(18,2) NOT NULL CHECK (depreciation>=0),
    PRIMARY KEY(request_key,asset_id),
    FOREIGN KEY(request_key,sacco_id,station_id) REFERENCES fixed_asset_command(request_key,sacco_id,station_id),
    FOREIGN KEY(asset_id,sacco_id,station_id) REFERENCES fixed_asset(id,sacco_id,station_id)
);
CREATE INDEX fixed_asset_event_asset ON fixed_asset_event(asset_id,request_key);
CREATE TRIGGER fixed_asset_immutable BEFORE UPDATE OR DELETE ON fixed_asset FOR EACH ROW EXECUTE FUNCTION gl_protect_evidence();
CREATE TRIGGER fixed_asset_command_immutable BEFORE UPDATE OR DELETE ON fixed_asset_command FOR EACH ROW EXECUTE FUNCTION gl_protect_evidence();
CREATE TRIGGER fixed_asset_event_immutable BEFORE UPDATE OR DELETE ON fixed_asset_event FOR EACH ROW EXECUTE FUNCTION gl_protect_evidence();

CREATE VIEW fixed_asset_posted_event AS
SELECT e.*,c.kind,j.id journal_id,j.effective_date,j.reverses_id,
       v.id voucher_id,v.number voucher_number,r.effective_date reversed_on
FROM fixed_asset_event e JOIN fixed_asset_command c USING(request_key)
JOIN gl_journal j ON (j.sacco_id,j.station_id,j.request_key)=(e.sacco_id,e.station_id,e.request_key)
    AND j.state='POSTED'
JOIN accounting_voucher v ON v.journal_id=j.id
LEFT JOIN gl_journal r ON r.reverses_id=j.id AND r.state='POSTED';

CREATE VIEW fixed_asset_basis AS
SELECT a.*,j.id acquisition_journal,j.effective_date basis_on,v.id acquisition_voucher,v.number acquisition_number,
       r.effective_date basis_reversed_on
FROM fixed_asset a LEFT JOIN gl_journal j ON (j.sacco_id,j.station_id)=(a.sacco_id,a.station_id)
    AND ((a.source_journal IS NOT NULL AND j.id=a.source_journal)
         OR (a.purchase_request IS NOT NULL AND j.request_key=a.purchase_request))
    AND j.state='POSTED'
LEFT JOIN accounting_voucher v ON v.journal_id=j.id
LEFT JOIN gl_journal r ON r.reverses_id=j.id AND r.state='POSTED';

-- Use equal full calendar months. First and last months are prorated by days in the month,
-- with the rounding remainder absorbed by the final charge. The end date is exclusive.
CREATE FUNCTION fixed_asset_expected(cost numeric, residual numeric, opening numeric, starts date, months integer, through_date date)
RETURNS numeric LANGUAGE sql IMMUTABLE STRICT PARALLEL SAFE AS $$
    SELECT CASE WHEN through_date<starts THEN opening
        WHEN through_date >= (starts+make_interval(months=>months))::date-1 THEN cost-residual
        ELSE least(cost-residual, opening+round((cost-residual-opening) *
            CASE WHEN date_trunc('month',starts)=date_trunc('month',through_date)
                 THEN (through_date-starts+1)::numeric/extract(day FROM date_trunc('month',starts)+interval '1 month - 1 day')
                 ELSE 1-(extract(day FROM starts)-1)/extract(day FROM date_trunc('month',starts)+interval '1 month - 1 day')
                     + 12*(extract(year FROM through_date)-extract(year FROM starts))
                     + extract(month FROM through_date)-extract(month FROM starts)-1
                     + extract(day FROM through_date)/extract(day FROM date_trunc('month',through_date)+interval '1 month - 1 day')
            END/months,2))
        END;
$$;

CREATE FUNCTION lock_fixed_asset_branch(institution text, branch text) RETURNS void LANGUAGE sql AS $$
    SELECT pg_advisory_xact_lock(hashtextextended('FIXED_ASSETS/'||institution||'/'||branch,0));
$$;

CREATE FUNCTION validate_fixed_asset_basis() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE j gl_journal; cost_available numeric; depreciation_available numeric;
BEGIN
    IF NEW.source_journal IS NULL THEN RETURN NEW; END IF;
    PERFORM lock_fixed_asset_branch(NEW.sacco_id,NEW.station_id);
    SELECT * INTO j FROM gl_journal WHERE id=NEW.source_journal;
    IF j.state<>'POSTED' OR j.reverses_id IS NOT NULL OR EXISTS(
        SELECT 1 FROM gl_journal WHERE reverses_id=j.id AND state='POSTED')
        OR (NEW.opening_on IS NULL AND (j.effective_date<>NEW.acquired_on OR NOT EXISTS(
            SELECT 1 FROM accounting_voucher WHERE journal_id=j.id AND type IN ('PAYMENT','JOURNAL'))
            OR EXISTS(SELECT 1 FROM fixed_asset_command WHERE request_key=j.request_key)))
        OR (NEW.opening_on IS NOT NULL AND NOT EXISTS(
            SELECT 1 FROM verified_branch_opening WHERE journal_id=j.id AND opening_date=NEW.opening_on
                AND sacco_id=NEW.sacco_id AND station_id=NEW.station_id))
    THEN RAISE EXCEPTION 'asset.error.source' USING ERRCODE='23514'; END IF;

    SELECT coalesce(sum(debit-credit) FILTER(WHERE account_id=NEW.cost_account),0),
           coalesce(sum(credit-debit) FILTER(WHERE account_id=NEW.accumulated_account),0)
    INTO cost_available,depreciation_available FROM gl_journal_line WHERE journal_id=j.id;
    cost_available := cost_available - coalesce((SELECT sum(cost) FROM fixed_asset
        WHERE source_journal=j.id AND cost_account=NEW.cost_account),0);
    depreciation_available := depreciation_available - coalesce((SELECT sum(opening_depreciation) FROM fixed_asset
        WHERE source_journal=j.id AND accumulated_account=NEW.accumulated_account),0);
    IF NEW.cost>cost_available OR (NEW.opening_on IS NOT NULL AND NEW.opening_depreciation>depreciation_available)
        OR (NEW.opening_on IS NULL AND depreciation_available<>0)
    THEN RAISE EXCEPTION 'asset.error.sourceAmount' USING ERRCODE='23514'; END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER fixed_asset_basis_validation BEFORE INSERT ON fixed_asset FOR EACH ROW EXECUTE FUNCTION validate_fixed_asset_basis();

CREATE FUNCTION fixed_asset_reconciled_for_post(j gl_journal) RETURNS boolean LANGUAGE sql AS $$
    WITH accounts AS (
        SELECT a.cost_account account FROM fixed_asset_event e JOIN fixed_asset a ON a.id=e.asset_id
        WHERE e.request_key=j.request_key
        UNION
        SELECT a.accumulated_account FROM fixed_asset_event e JOIN fixed_asset a ON a.id=e.asset_id
        WHERE e.request_key=j.request_key
    ), balances AS (
        SELECT a.cost_account,a.accumulated_account,a.cost,a.opening_depreciation+coalesce(m.depreciation,0) accumulated
        FROM fixed_asset_basis a
        LEFT JOIN LATERAL (
            SELECT sum(p.depreciation) depreciation,bool_or(p.kind='DISPOSAL') disposed
            FROM fixed_asset_posted_event p WHERE p.asset_id=a.id AND p.effective_date<=j.effective_date
                AND p.request_key<>j.request_key AND (p.reversed_on IS NULL OR p.reversed_on>j.effective_date)
        ) m ON true
        WHERE a.sacco_id=j.sacco_id AND a.station_id=j.station_id AND a.basis_on<=j.effective_date
            AND (a.basis_reversed_on IS NULL OR a.basis_reversed_on>j.effective_date) AND m.disposed IS NOT TRUE
            AND (a.cost_account IN (SELECT account FROM accounts) OR a.accumulated_account IN (SELECT account FROM accounts))
    ), registered AS (
        SELECT account,sum(amount) amount FROM (
            SELECT cost_account account,cost amount FROM balances UNION ALL
            SELECT accumulated_account,-accumulated FROM balances
        ) b GROUP BY account
    ), ledger AS (
        SELECT l.account_id account,sum(l.debit-l.credit) amount
        FROM accounts a JOIN gl_journal_line l ON l.account_id=a.account
        JOIN gl_journal p ON p.id=l.journal_id
        WHERE l.sacco_id=j.sacco_id AND l.station_id=j.station_id AND p.state='POSTED'
            AND p.effective_date<=j.effective_date AND p.id<>j.id GROUP BY l.account_id
    )
    SELECT NOT EXISTS(SELECT 1 FROM accounts a LEFT JOIN registered r USING(account) LEFT JOIN ledger l USING(account)
        WHERE coalesce(r.amount,0)<>coalesce(l.amount,0));
$$;

CREATE FUNCTION validate_fixed_asset_journal() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE c fixed_asset_command; original uuid;
BEGIN
    IF NEW.reverses_id IS NOT NULL THEN
        PERFORM lock_fixed_asset_branch(NEW.sacco_id,NEW.station_id);
        SELECT request_key INTO original FROM gl_journal WHERE id=NEW.reverses_id;
        IF NOT EXISTS(SELECT 1 FROM fixed_asset WHERE source_journal=NEW.reverses_id)
            AND NOT EXISTS(SELECT 1 FROM fixed_asset_command WHERE request_key=original
                AND sacco_id=NEW.sacco_id AND station_id=NEW.station_id) THEN RETURN NEW; END IF;
        IF EXISTS(SELECT 1 FROM fixed_asset WHERE source_journal=NEW.reverses_id)
            OR NEW.effective_date<>(SELECT effective_date FROM gl_journal WHERE id=NEW.reverses_id)
            OR EXISTS(SELECT 1 FROM fixed_asset_posted_event later
                JOIN fixed_asset a ON a.id=later.asset_id
                WHERE later.reversed_on IS NULL AND later.request_key<>original
                  AND (a.purchase_request=original OR EXISTS(
                    SELECT 1 FROM fixed_asset_event e JOIN fixed_asset_command prior USING(request_key)
                    WHERE e.request_key=original AND e.asset_id=later.asset_id
                      AND later.effective_date>=prior.effective_date)))
        THEN RAISE EXCEPTION 'asset.error.reverseOrder' USING ERRCODE='23514'; END IF;
        RETURN NEW;
    END IF;

    SELECT * INTO c FROM fixed_asset_command WHERE request_key=NEW.request_key AND sacco_id=NEW.sacco_id AND station_id=NEW.station_id;
    IF NOT FOUND THEN
        IF EXISTS(SELECT 1 FROM gl_journal_line l JOIN gl_account a ON a.id=l.account_id
            WHERE l.journal_id=NEW.id AND a.type='ASSET' AND a.purpose='FIXED_ASSET')
        THEN PERFORM lock_fixed_asset_branch(NEW.sacco_id,NEW.station_id); END IF;
        RETURN NEW;
    END IF;
    PERFORM lock_fixed_asset_branch(NEW.sacco_id,NEW.station_id);
    IF NEW.source_type<>'CORE_JOURNAL' OR NEW.effective_date<>c.effective_date OR NEW.maker_id<>c.maker_id
        OR EXISTS(
            WITH expected AS (
                SELECT account, sum(debit) debit, sum(credit) credit
                FROM jsonb_to_recordset(c.expected_lines) AS l(account uuid,debit numeric,credit numeric)
                GROUP BY account
            ), actual AS (
                SELECT account_id account, sum(debit) debit, sum(credit) credit
                FROM gl_journal_line WHERE journal_id=NEW.id GROUP BY account_id
            )
            SELECT 1 FROM expected FULL JOIN actual USING(account)
            WHERE (expected.debit,expected.credit) IS DISTINCT FROM (actual.debit,actual.credit))
    THEN RAISE EXCEPTION 'asset.error.changed' USING ERRCODE='23514'; END IF;

    IF c.kind='PURCHASE' THEN
        IF NOT EXISTS(SELECT 1 FROM fixed_asset WHERE purchase_request=c.request_key)
        THEN RAISE EXCEPTION 'asset.error.changed' USING ERRCODE='23514'; END IF;
        RETURN NEW;
    END IF;

    IF NOT EXISTS(SELECT 1 FROM fixed_asset_event WHERE request_key=c.request_key)
        OR EXISTS(SELECT 1 FROM fixed_asset_event e JOIN fixed_asset_basis a ON a.id=e.asset_id
          WHERE e.request_key=c.request_key AND (
              a.basis_on IS NULL OR a.basis_on>c.effective_date OR a.basis_reversed_on IS NOT NULL
              OR EXISTS(SELECT 1 FROM fixed_asset_posted_event p WHERE p.asset_id=a.id AND p.request_key<>c.request_key
                  AND p.reversed_on IS NULL AND (p.effective_date>=c.effective_date OR p.kind='DISPOSAL'))
              OR e.prior_depreciation<>a.opening_depreciation+coalesce((
                  SELECT sum(p.depreciation) FROM fixed_asset_posted_event p WHERE p.asset_id=a.id
                      AND p.request_key<>c.request_key AND p.reversed_on IS NULL),0)
              OR e.prior_depreciation+e.depreciation>a.cost-a.residual))
    THEN RAISE EXCEPTION 'asset.error.stale' USING ERRCODE='23514'; END IF;
    IF NOT fixed_asset_reconciled_for_post(NEW)
    THEN RAISE EXCEPTION 'asset.error.reconcile' USING ERRCODE='23514'; END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER fixed_asset_journal_validation AFTER INSERT OR UPDATE OF state ON gl_journal FOR EACH ROW
    WHEN (NEW.state='POSTED') EXECUTE FUNCTION validate_fixed_asset_journal();
