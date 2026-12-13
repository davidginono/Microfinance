-- Existing reviews keep their original evidence. A null count denotes the former manual balances form.
ALTER TABLE financial_year_evidence ADD COLUMN bank_postings bigint CHECK(bank_postings >= 0);
ALTER TABLE financial_year ADD COLUMN earnings_account uuid, ADD COLUMN review_required boolean NOT NULL DEFAULT true,
    ADD COLUMN bank_pdf_required boolean NOT NULL DEFAULT false,
    ADD FOREIGN KEY(earnings_account,sacco_id) REFERENCES gl_account(id,sacco_id);
UPDATE financial_year y SET earnings_account=p.earnings_account FROM financial_year_policy p
    WHERE y.sacco_id=p.sacco_id AND p.earnings_account IS NOT NULL;
ALTER TABLE financial_year_event DROP CONSTRAINT financial_year_event_action_check,
    ADD CHECK(action IN ('OPEN','PREPARE','CLOSE','REOPEN','RETURN','CONFIGURE'));

ALTER TABLE financial_year_event DROP CONSTRAINT financial_year_event_check,
    ADD CHECK ((snapshot IS NULL)=(fingerprint IS NULL) AND
               (action='CLOSE' OR (action='PREPARE')=(snapshot IS NOT NULL)));
ALTER TABLE financial_year_event ADD COLUMN settings jsonb;

CREATE TABLE financial_year_transfer (
    request_key uuid PRIMARY KEY,
    sacco_id varchar(255) NOT NULL,
    station_id varchar(255) NOT NULL,
    year integer NOT NULL,
    earnings_account uuid NOT NULL,
    actor_id uuid NOT NULL REFERENCES members(id),
    plan_hash varchar(64) NOT NULL,
    form_hash varchar(64) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    FOREIGN KEY(sacco_id,year) REFERENCES financial_year(sacco_id,year),
    FOREIGN KEY(sacco_id,station_id) REFERENCES sacco_stations(sacco_id,station_id),
    FOREIGN KEY(earnings_account,sacco_id) REFERENCES gl_account(id,sacco_id)
);
CREATE INDEX financial_year_transfer_branch ON financial_year_transfer(sacco_id,year,station_id,created_at DESC);
CREATE TRIGGER financial_year_transfer_history BEFORE UPDATE OR DELETE ON financial_year_transfer
    FOR EACH ROW EXECUTE FUNCTION gl_protect_evidence();

-- Shared by the preview, final voucher posting, and close checks. Debit balances are negative closing debits.
CREATE FUNCTION financial_year_closing_lines(institution text, branch text, number integer)
RETURNS TABLE(account_id uuid, amount numeric) LANGUAGE sql STABLE AS $$
    SELECT l.account_id,sum(l.credit-l.debit)
    FROM gl_journal j JOIN gl_journal_line l ON l.journal_id=j.id JOIN gl_account a ON a.id=l.account_id
    WHERE j.sacco_id=institution AND j.station_id=branch AND j.state='POSTED'
        AND j.effective_date BETWEEN make_date(number,1,1) AND make_date(number,12,31)
        AND a.type IN ('INCOME','EXPENSE')
    GROUP BY l.account_id HAVING sum(l.credit-l.debit)<>0
$$;

-- Only the scoped, generated close (or its exact linked reversal) may clear loan-owned income.
CREATE FUNCTION year_close_account_allowed(j gl_journal, account uuid) RETURNS boolean LANGUAGE sql STABLE AS $$
    SELECT EXISTS(SELECT 1 FROM financial_year_transfer t JOIN gl_account a ON a.sacco_id=t.sacco_id
        WHERE t.sacco_id=j.sacco_id AND t.station_id=j.station_id AND a.id=account AND a.type IN ('INCOME','EXPENSE')
        AND ((j.source_type='CORE_JOURNAL' AND j.request_key=t.request_key)
          OR (j.source_type='CORE_REVERSAL' AND EXISTS(SELECT 1 FROM gl_journal o
              WHERE o.id=j.reverses_id AND o.request_key=t.request_key AND o.source_type='CORE_JOURNAL'))))
$$;
DO $$
DECLARE original text; changed text;
BEGIN
    original:=pg_get_functiondef('validate_core_voucher_post(gl_journal)'::regprocedure);
    changed:=replace(original,'gl_account_requires_loan_source(a.id)',
        '(gl_account_requires_loan_source(a.id) AND NOT year_close_account_allowed(j,a.id))');
    IF original=changed THEN RAISE EXCEPTION 'Missing core account check'; END IF;
    EXECUTE changed;
    original:=pg_get_functiondef('protect_generated_loan_accounts()'::regprocedure);
    changed:=replace(original,'gl_account_requires_loan_source(l.account_id)',
        'gl_account_requires_loan_source(l.account_id) AND NOT year_close_account_allowed(NEW,l.account_id)');
    IF original=changed THEN RAISE EXCEPTION 'Missing loan account check'; END IF;
    EXECUTE changed;
END $$;

CREATE FUNCTION check_year_close_transfer() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE transfer financial_year_transfer;
BEGIN
    SELECT * INTO transfer FROM financial_year_transfer WHERE request_key=NEW.request_key;
    IF NOT FOUND THEN RETURN NEW; END IF;
    IF (NEW.sacco_id,NEW.station_id,NEW.effective_date,NEW.source_type) IS DISTINCT FROM
       (transfer.sacco_id,transfer.station_id,make_date(transfer.year,12,31),'CORE_JOURNAL'::text)
       OR transfer.earnings_account IS DISTINCT FROM (SELECT earnings_account FROM financial_year
           WHERE sacco_id=transfer.sacco_id AND year=transfer.year)
       OR transfer.request_key<>(SELECT request_key FROM financial_year_transfer
          WHERE sacco_id=transfer.sacco_id AND station_id=transfer.station_id AND year=transfer.year
          ORDER BY created_at DESC,request_key DESC LIMIT 1)
       OR EXISTS(SELECT 1 FROM gl_journal_line l JOIN gl_account a ON a.id=l.account_id WHERE l.journal_id=NEW.id
          AND a.type NOT IN ('INCOME','EXPENSE') AND a.id<>transfer.earnings_account)
       OR EXISTS(WITH actual AS (SELECT l.account_id,sum(l.debit-l.credit) amount FROM gl_journal_line l
           WHERE l.journal_id=NEW.id AND l.account_id<>transfer.earnings_account GROUP BY l.account_id)
          SELECT 1 FROM actual FULL JOIN financial_year_closing_lines(transfer.sacco_id,transfer.station_id,transfer.year) expected
           USING(account_id) WHERE actual.amount IS DISTINCT FROM expected.amount)
       THEN RAISE EXCEPTION USING ERRCODE='23514',MESSAGE='financialYear.error.transferStale'; END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER year_close_check BEFORE UPDATE OF state ON gl_journal
    FOR EACH ROW WHEN (NEW.state='POSTED' AND OLD.state<>'POSTED') EXECUTE FUNCTION check_year_close_transfer();
