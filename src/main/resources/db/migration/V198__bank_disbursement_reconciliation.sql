-- Report evidence only. The payment amount comes from the original posted bank lines.
CREATE VIEW bank_disbursement_pv AS
SELECT p.id posting_id,p.sacco_id,p.station_id,p.money_account_id,p.journal_id,d.number,
       p.effective_date,p.reference,a.loan_id loan_number,b.full_name client,lines.amount
FROM accountant_loan_post p
JOIN loan_applications a ON (a.id,a.sacco_id,a.station_id)=(p.loan_id,p.sacco_id,p.station_id)
JOIN gl_journal j ON (j.id,j.sacco_id,j.station_id)=(p.journal_id,p.sacco_id,p.station_id) AND j.state='POSTED'
JOIN accounting_system_voucher d ON (d.journal_id,d.sacco_id,d.station_id,d.money_account_id)=(j.id,j.sacco_id,j.station_id,p.money_account_id) AND d.type='PAYMENT'
LEFT JOIN loan_borrower_contact b ON (b.loan_id,b.sacco_id,b.station_id)=(a.id,a.sacco_id,a.station_id)
CROSS JOIN LATERAL (SELECT sum(l.credit-l.debit) amount FROM gl_journal_line l
    WHERE (l.journal_id,l.sacco_id,l.station_id,l.account_id)=(j.id,j.sacco_id,j.station_id,p.money_account_id)) lines
WHERE p.kind='DISBURSEMENT' AND p.state='POSTED' AND lines.amount>0;

CREATE TABLE bank_disbursement_transfer (
 id uuid NOT NULL, revision integer NOT NULL CHECK(revision>0), sacco_id varchar(255) NOT NULL, station_id varchar(255) NOT NULL,
 account_id uuid NOT NULL, reference varchar(100) NOT NULL CHECK(length(trim(reference))>0),
 bank_date date NOT NULL, debit numeric CHECK(debit>0 AND scale(debit)<=2 AND debit<10000000000000000),
 evidence varchar(240) NOT NULL CHECK(length(trim(evidence))>0), actor_id uuid NOT NULL REFERENCES members(id),
 recorded_at timestamptz NOT NULL, superseded_at timestamptz CHECK(superseded_at>=recorded_at),
 PRIMARY KEY(id,revision), UNIQUE(id,revision,sacco_id,station_id),
 FOREIGN KEY(sacco_id,station_id) REFERENCES sacco_stations(sacco_id,station_id),
 FOREIGN KEY(account_id,sacco_id) REFERENCES gl_account(id,sacco_id)
);
CREATE UNIQUE INDEX bank_disbursement_current ON bank_disbursement_transfer(id) WHERE superseded_at IS NULL;
CREATE UNIQUE INDEX bank_disbursement_ref ON bank_disbursement_transfer(sacco_id,account_id,lower(reference)) WHERE superseded_at IS NULL;
CREATE INDEX bank_disbursement_period ON bank_disbursement_transfer(sacco_id,station_id,bank_date DESC,id);

CREATE TABLE bank_disbursement_link (
 transfer_id uuid NOT NULL, revision integer NOT NULL,sacco_id varchar(255) NOT NULL,station_id varchar(255) NOT NULL,
 posting_id uuid NOT NULL, superseded_at timestamptz,
 PRIMARY KEY(transfer_id,revision,posting_id),
 FOREIGN KEY(transfer_id,revision,sacco_id,station_id) REFERENCES bank_disbursement_transfer(id,revision,sacco_id,station_id),
 FOREIGN KEY(posting_id,sacco_id,station_id) REFERENCES accountant_loan_post(id,sacco_id,station_id)
);
CREATE UNIQUE INDEX bank_disbursement_pv_once ON bank_disbursement_link(posting_id) WHERE superseded_at IS NULL;
CREATE FUNCTION bank_disbursement_preserve() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF TG_OP='DELETE' OR OLD.superseded_at IS NOT NULL OR NEW.superseded_at IS NULL OR
    (to_jsonb(NEW)-'superseded_at') IS DISTINCT FROM (to_jsonb(OLD)-'superseded_at') THEN
    RAISE EXCEPTION 'Bank disbursement evidence is immutable';
 END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER bank_disbursement_history BEFORE UPDATE OR DELETE ON bank_disbursement_transfer FOR EACH ROW EXECUTE FUNCTION bank_disbursement_preserve();
CREATE TRIGGER bank_disbursement_link_history BEFORE UPDATE OR DELETE ON bank_disbursement_link FOR EACH ROW EXECUTE FUNCTION bank_disbursement_preserve();
