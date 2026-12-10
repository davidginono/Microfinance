CREATE OR REPLACE FUNCTION client_exit_loan_participants(loan uuid) RETURNS SETOF uuid LANGUAGE sql STABLE AS $$
    SELECT applicant_member_id FROM loan_applications WHERE id=loan AND applicant_member_id IS NOT NULL
    UNION SELECT client_id FROM staff_group_borrower WHERE loan_id=loan
    UNION SELECT client_id FROM staff_group_guarantor WHERE loan_id=loan
    UNION SELECT client_id FROM lending_group_participant WHERE loan_id=loan
    UNION SELECT a.client_id FROM lending_group_shared_allocation a
      JOIN lending_group_shared_facility f USING(cycle_id) WHERE f.loan_id=loan
    UNION SELECT client_id FROM lending_shared_credit_obligation WHERE loan_id=loan
    UNION SELECT guarantor_id FROM lending_guarantor_commitment WHERE loan_id=loan
    UNION SELECT guarantor_member_id FROM guarantor_requests WHERE loan_application_id=loan AND status IN ('PENDING','APPROVED')
$$;

CREATE OR REPLACE FUNCTION client_exit_lending_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE party uuid;
BEGIN
    IF TG_TABLE_NAME='loan_applications' THEN
        IF TG_OP='UPDATE' AND NEW.applicant_member_id IS NOT DISTINCT FROM OLD.applicant_member_id
            AND NOT (NEW.status IS DISTINCT FROM OLD.status AND (
                NEW.status IN ('SUBMITTED','READY_FOR_DISBURSEMENT') OR
                (NEW.status='DISBURSED' AND OLD.status NOT IN ('PAID','PAR','DEFAULTED','WRITTEN_OFF','DISBURSED')
                   AND OLD.disbursement_date IS NULL)
            )) THEN RETURN NEW; END IF;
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

ALTER FUNCTION client_exit_blockers(text,uuid) RENAME TO client_exit_base_blockers;

-- A historical paid label is insufficient if the posted opening, schedule, or residual obligations cannot be verified.
CREATE FUNCTION client_exit_blockers(institution text, client uuid)
RETURNS TABLE(kind text, branch varchar, loan uuid) LANGUAGE sql STABLE AS $$
    WITH paid AS (
        SELECT a.id,a.station_id FROM loan_applications a
         WHERE a.sacco_id=institution AND a.status='PAID' AND a.applicant_member_id=client
        UNION SELECT a.id,a.station_id FROM staff_group_borrower b JOIN loan_applications a ON a.id=b.loan_id
         WHERE a.sacco_id=institution AND a.status='PAID' AND b.client_id=client
        UNION SELECT a.id,a.station_id FROM lending_group_shared_allocation b
         JOIN lending_group_shared_facility f USING(cycle_id) JOIN loan_applications a ON a.id=f.loan_id
         WHERE a.sacco_id=institution AND a.status='PAID' AND b.client_id=client
    ), checks AS (
        SELECT a.id,a.station_id,l.principal,l.principal_paid,
            (SELECT sum(i.principal) FROM loan_ledger_installments i WHERE i.loan_application_id=a.id) scheduled,
            (SELECT sum(i.principal_paid) FROM loan_ledger_installments i WHERE i.loan_application_id=a.id) allocated,
            EXISTS(SELECT 1 FROM accountant_loan_post p
                JOIN gl_journal j ON j.id=p.journal_id AND j.state='POSTED'
                WHERE p.loan_id=a.id AND p.kind='DISBURSEMENT' AND p.state='POSTED') posted_opening,
            EXISTS(SELECT 1 FROM loan_ledger_installments i WHERE i.loan_application_id=a.id
                AND loan_interest_unpaid(i.id,(current_timestamp AT TIME ZONE 'Africa/Dar_es_Salaam')::date,true)>0) interest_due
        FROM paid a LEFT JOIN loan_ledgers l ON l.loan_application_id=a.id
    )
    SELECT * FROM client_exit_base_blockers(institution,client)
    UNION
    SELECT CASE WHEN NOT posted_opening OR principal IS DISTINCT FROM scheduled OR principal_paid IS DISTINCT FROM allocated
                THEN 'UNVERIFIED' ELSE 'BALANCE' END,station_id,id
      FROM checks WHERE NOT posted_opening OR principal IS DISTINCT FROM scheduled OR principal_paid IS DISTINCT FROM allocated OR interest_due
$$;
