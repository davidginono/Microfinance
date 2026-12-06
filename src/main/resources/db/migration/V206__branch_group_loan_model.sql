ALTER TABLE sacco_station_policies
    ADD COLUMN group_loan_model varchar(16) NOT NULL DEFAULT 'MEMBER',
    ADD CONSTRAINT ck_station_policy_group_loan_model CHECK (group_loan_model IN ('SHARED', 'MEMBER'));
