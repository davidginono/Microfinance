CREATE TABLE client_exit_event (
    id uuid PRIMARY KEY,
    sacco_id varchar(255) NOT NULL REFERENCES registered_saccos(sacco_id),
    station_id varchar(255) NOT NULL,
    client_id uuid NOT NULL REFERENCES members(id),
    previous_id uuid UNIQUE REFERENCES client_exit_event(id),
    action varchar(18) NOT NULL CHECK(action IN ('REQUEST','CANCEL','CONFIRM','RETURN_TO_EXIT')),
    reason varchar(500) NOT NULL CHECK(btrim(reason)<>''),
    evidence varchar(500) NOT NULL DEFAULT '',
    actor_id uuid REFERENCES members(id),
    recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    CHECK((action='RETURN_TO_EXIT')=(actor_id IS NULL)),
    FOREIGN KEY(sacco_id,station_id) REFERENCES sacco_stations(sacco_id,station_id)
);
CREATE INDEX client_exit_history ON client_exit_event(sacco_id,client_id,recorded_at DESC,id DESC);
CREATE UNIQUE INDEX client_exit_first_event ON client_exit_event(client_id) WHERE previous_id IS NULL;
CREATE TRIGGER client_exit_event_history BEFORE UPDATE OR DELETE ON client_exit_event
    FOR EACH ROW EXECUTE FUNCTION gl_protect_evidence();

CREATE TABLE client_exit_current (
    client_id uuid PRIMARY KEY REFERENCES members(id),
    sacco_id varchar(255) NOT NULL REFERENCES registered_saccos(sacco_id),
    event_id uuid NOT NULL UNIQUE REFERENCES client_exit_event(id),
    state varchar(16) NOT NULL CHECK(state IN ('EXIT_REQUESTED','CLOSED','CANCELLED'))
);

CREATE FUNCTION lock_client_exit(institution text, client uuid) RETURNS void LANGUAGE sql VOLATILE AS $$
    SELECT pg_advisory_xact_lock(hashtextextended('CLIENT_EXIT/'||institution||'/'||client,0))
$$;

CREATE FUNCTION require_lending_client_available(institution text, client uuid) RETURNS void LANGUAGE plpgsql AS $$
BEGIN
    IF client IS NULL THEN RETURN; END IF;
    PERFORM lock_client_exit(institution,client);
    IF EXISTS(SELECT 1 FROM client_exit_current c WHERE c.client_id=client AND c.sacco_id=institution
        AND c.state IN ('EXIT_REQUESTED','CLOSED')) THEN
        RAISE EXCEPTION USING ERRCODE='23514', MESSAGE='clientExit.error.lending', CONSTRAINT='client_exit_lending';
    END IF;
END $$;

CREATE FUNCTION client_exit_loan_participants(loan uuid) RETURNS SETOF uuid LANGUAGE sql STABLE AS $$
    SELECT applicant_member_id FROM loan_applications WHERE id=loan AND applicant_member_id IS NOT NULL
    UNION SELECT client_id FROM staff_group_borrower WHERE loan_id=loan
    UNION SELECT client_id FROM staff_group_guarantor WHERE loan_id=loan
    UNION SELECT client_id FROM lending_shared_credit_obligation WHERE loan_id=loan
    UNION SELECT guarantor_member_id FROM guarantor_requests WHERE loan_application_id=loan AND status IN ('PENDING','APPROVED')
$$;

CREATE FUNCTION client_exit_lending_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE party uuid;
BEGIN
    IF TG_TABLE_NAME='loan_applications' THEN
        IF TG_OP='UPDATE' AND NEW.applicant_member_id IS NOT DISTINCT FROM OLD.applicant_member_id
            AND NOT (NEW.status IS DISTINCT FROM OLD.status AND
                (NEW.status IN ('SUBMITTED','READY_FOR_DISBURSEMENT') OR
                 (NEW.status='DISBURSED' AND OLD.disbursement_date IS NULL))) THEN RETURN NEW; END IF;
        FOR party IN SELECT DISTINCT p FROM (
            SELECT NEW.applicant_member_id p UNION ALL SELECT client_exit_loan_participants(NEW.id)
        ) parties WHERE p IS NOT NULL ORDER BY p LOOP
            PERFORM require_lending_client_available(NEW.sacco_id,party);
        END LOOP;
    ELSIF TG_TABLE_NAME='guarantor_requests' THEN
        IF NEW.status IN ('PENDING','APPROVED') THEN
            PERFORM require_lending_client_available(l.sacco_id,NEW.guarantor_member_id)
                FROM loan_applications l WHERE l.id=NEW.loan_application_id;
        END IF;
    ELSE
        PERFORM require_lending_client_available(l.sacco_id,NEW.client_id)
            FROM loan_applications l WHERE l.id=NEW.loan_id;
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER client_exit_loan_guard BEFORE INSERT OR UPDATE OF status,applicant_member_id ON loan_applications
    FOR EACH ROW EXECUTE FUNCTION client_exit_lending_guard();
CREATE TRIGGER client_exit_guarantee_guard BEFORE INSERT OR UPDATE OF status,guarantor_member_id ON guarantor_requests
    FOR EACH ROW EXECUTE FUNCTION client_exit_lending_guard();
CREATE TRIGGER client_exit_group_borrower BEFORE INSERT ON staff_group_borrower
    FOR EACH ROW EXECUTE FUNCTION client_exit_lending_guard();
CREATE TRIGGER client_exit_group_guarantor BEFORE INSERT ON staff_group_guarantor
    FOR EACH ROW EXECUTE FUNCTION client_exit_lending_guard();

CREATE FUNCTION client_exit_blockers(institution text, client uuid)
RETURNS TABLE(kind text, branch varchar, loan uuid) LANGUAGE sql STABLE AS $$
    WITH owned AS (
        SELECT a.id,a.station_id,a.status,a.disbursement_date FROM loan_applications a
         WHERE a.sacco_id=institution AND a.applicant_member_id=client
        UNION
        SELECT a.id,a.station_id,a.status,a.disbursement_date FROM staff_group_borrower b
         JOIN loan_applications a ON a.id=b.loan_id WHERE a.sacco_id=institution AND b.client_id=client
        UNION
        SELECT a.id,a.station_id,a.status,a.disbursement_date FROM lending_shared_credit_obligation b
         JOIN loan_applications a ON a.id=b.loan_id WHERE a.sacco_id=institution AND b.client_id=client
    ), live AS (
        SELECT * FROM owned WHERE status NOT IN ('WITHDRAWN','DISBURSEMENT_REVERSED','MANAGER_REJECTED',
          'LOAN_OFFICER_REJECTED','CHAIRPERSON_REJECTED','BOARD_REJECTED','CREDIT_COMMITTEE_REJECTED','ACCOUNTANT_REJECTED','REJECTED')
    )
    SELECT 'APPLICATION',a.station_id,a.id FROM live a
     WHERE a.disbursement_date IS NULL AND a.status NOT IN ('PAID','DISBURSED','PAR','DEFAULTED','WRITTEN_OFF')
    UNION
    SELECT CASE WHEN l.loan_application_id IS NULL OR NOT EXISTS(
                     SELECT 1 FROM loan_ledger_installments i WHERE i.loan_application_id=a.id
                ) THEN 'UNVERIFIED' ELSE 'BALANCE' END,a.station_id,a.id
      FROM live a LEFT JOIN loan_ledgers l ON l.loan_application_id=a.id
      LEFT JOIN loan_charge_balance c ON c.loan_id=a.id
     WHERE (a.disbursement_date IS NOT NULL OR a.status IN ('PAID','DISBURSED','PAR','DEFAULTED','WRITTEN_OFF'))
       AND (a.status<>'PAID' OR l.loan_application_id IS NULL OR l.principal<>l.principal_paid
            OR coalesce(c.outstanding,0)<>0 OR NOT EXISTS(
                SELECT 1 FROM loan_ledger_installments i WHERE i.loan_application_id=a.id))
    UNION
    SELECT 'GUARANTEE',g.station_id,g.loan_id FROM lending_guarantor_commitment g
     JOIN loan_applications a ON a.id=g.loan_id
     WHERE g.sacco_id=institution AND g.guarantor_id=client AND a.status<>'WITHDRAWN'
    UNION
    SELECT 'GUARANTEE',a.station_id,a.id FROM guarantor_requests g JOIN loan_applications a ON a.id=g.loan_application_id
     WHERE a.sacco_id=institution AND g.guarantor_member_id=client AND g.status='PENDING'
       AND a.status NOT IN ('WITHDRAWN','PAID','DISBURSEMENT_REVERSED','REJECTED','MANAGER_REJECTED','LOAN_OFFICER_REJECTED',
                            'CHAIRPERSON_REJECTED','BOARD_REJECTED','CREDIT_COMMITTEE_REJECTED','ACCOUNTANT_REJECTED')
    UNION
    SELECT 'COLLATERAL',p.station_id,p.loan_id FROM owned a JOIN lending_collateral_pledge p ON p.loan_id=a.id
     WHERE p.kind='PLEDGE'
    UNION
    SELECT 'REFUND',p.station_id,p.loan_id FROM owned a JOIN loan_payoff_post p ON p.loan_id=a.id
     WHERE p.refund>0 AND p.reverses_id IS NULL AND NOT EXISTS(SELECT 1 FROM loan_payoff_post r WHERE r.reverses_id=p.id)
       AND NOT EXISTS(SELECT 1 FROM loan_payoff_refund r JOIN accounting_voucher v ON v.id=r.voucher_id
          WHERE r.payoff_id=p.id AND NOT EXISTS(SELECT 1 FROM accounting_voucher undo WHERE undo.reverses_id=v.id))
$$;

CREATE FUNCTION apply_client_exit_event() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE current_exit client_exit_current;
BEGIN
    PERFORM lock_client_exit(NEW.sacco_id,NEW.client_id);
    IF NOT EXISTS(SELECT 1 FROM members m WHERE m.id=NEW.client_id AND m.sacco_id=NEW.sacco_id
        AND m.station_id=NEW.station_id AND m.is_member) THEN
        RAISE EXCEPTION 'Client exit outside current client assignment';
    END IF;
    SELECT * INTO current_exit FROM client_exit_current WHERE client_id=NEW.client_id;
    IF current_exit.event_id IS DISTINCT FROM NEW.previous_id
        OR (NEW.action='REQUEST' AND coalesce(current_exit.state,'CANCELLED')<>'CANCELLED')
        OR (NEW.action IN ('CONFIRM','CANCEL') AND current_exit.state IS DISTINCT FROM 'EXIT_REQUESTED')
        OR (NEW.action='RETURN_TO_EXIT' AND current_exit.state IS DISTINCT FROM 'CLOSED') THEN
        RAISE EXCEPTION 'Invalid client exit transition';
    END IF;
    IF NEW.action='CONFIRM' AND EXISTS(SELECT 1 FROM client_exit_blockers(NEW.sacco_id,NEW.client_id)) THEN
        RAISE EXCEPTION 'Client exit has unresolved obligations';
    END IF;
    INSERT INTO client_exit_current(client_id,sacco_id,event_id,state)
    VALUES(NEW.client_id,NEW.sacco_id,NEW.id,CASE NEW.action WHEN 'CONFIRM' THEN 'CLOSED' WHEN 'CANCEL' THEN 'CANCELLED' ELSE 'EXIT_REQUESTED' END)
    ON CONFLICT(client_id) DO UPDATE SET event_id=excluded.event_id,state=excluded.state;
    RETURN NULL;
END $$;
CREATE TRIGGER client_exit_apply AFTER INSERT ON client_exit_event FOR EACH ROW EXECUTE FUNCTION apply_client_exit_event();

CREATE FUNCTION client_exit_recheck_after_correction() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE application uuid; party record; institution text;
BEGIN
    IF TG_TABLE_NAME='loan_applications' THEN application=NEW.id;
    ELSIF TG_TABLE_NAME='loan_charge_event' THEN application=NEW.loan_id;
    ELSIF TG_TABLE_NAME='loan_repayment_transactions' THEN application=NEW.loan_application_id;
    ELSE
        SELECT p.loan_id INTO application FROM loan_payoff_refund r JOIN loan_payoff_post p ON p.id=r.payoff_id
         WHERE r.voucher_id=NEW.reverses_id;
    END IF;
    IF application IS NULL THEN RETURN NULL; END IF;
    SELECT sacco_id INTO institution FROM loan_applications WHERE id=application;
    FOR party IN SELECT m.id,m.station_id FROM client_exit_loan_participants(application) p(id)
                   JOIN members m ON m.id=p.id AND m.sacco_id=institution ORDER BY m.id LOOP
        PERFORM lock_client_exit(institution,party.id);
        INSERT INTO client_exit_event(id,sacco_id,station_id,client_id,previous_id,action,reason,evidence)
        SELECT gen_random_uuid(),institution,party.station_id,party.id,c.event_id,'RETURN_TO_EXIT','OBLIGATION_RESTORED',application::text
          FROM client_exit_current c WHERE c.client_id=party.id AND c.state='CLOSED'
           AND EXISTS(SELECT 1 FROM client_exit_blockers(institution,party.id));
    END LOOP;
    RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER client_exit_loan_correction AFTER UPDATE OF status ON loan_applications
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN (OLD.status IS DISTINCT FROM NEW.status)
    EXECUTE FUNCTION client_exit_recheck_after_correction();
CREATE CONSTRAINT TRIGGER client_exit_repayment_correction AFTER INSERT ON loan_repayment_transactions
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN (NEW.reverses_transaction_id IS NOT NULL)
    EXECUTE FUNCTION client_exit_recheck_after_correction();
CREATE CONSTRAINT TRIGGER client_exit_charge_correction AFTER INSERT ON loan_charge_event
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN (NEW.reverses_id IS NOT NULL)
    EXECUTE FUNCTION client_exit_recheck_after_correction();
CREATE CONSTRAINT TRIGGER client_exit_refund_correction AFTER INSERT ON accounting_voucher
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN (NEW.reverses_id IS NOT NULL)
    EXECUTE FUNCTION client_exit_recheck_after_correction();
