-- Both the preview and the locked registration check use these contact lookups.
CREATE INDEX client_registration_phone ON members (phone) WHERE phone IS NOT NULL;
CREATE INDEX client_registration_employee ON members (sacco_id, upper(station_id), upper(employee_number))
    WHERE employee_number IS NOT NULL;

CREATE TABLE client_registration_import (
    id uuid PRIMARY KEY,
    sacco_id text NOT NULL,
    station_id text NOT NULL,
    actor_id uuid NOT NULL REFERENCES members(id),
    expires_at timestamptz NOT NULL DEFAULT (now() + interval '24 hours'),
    FOREIGN KEY (sacco_id, station_id) REFERENCES sacco_stations(sacco_id, station_id)
);
CREATE INDEX client_registration_import_owner ON client_registration_import
    (sacco_id, station_id, actor_id, expires_at DESC);
CREATE INDEX client_registration_import_expiry ON client_registration_import (expires_at);

CREATE TABLE client_registration_import_row (
    batch_id uuid NOT NULL REFERENCES client_registration_import(id) ON DELETE CASCADE,
    row_number integer NOT NULL CHECK (row_number BETWEEN 2 AND 101),
    cells jsonb NOT NULL CHECK (jsonb_typeof(cells) = 'array' AND jsonb_array_length(cells) = 6),
    client_id uuid REFERENCES members(id),
    conflict_field text CHECK (conflict_field IN ('phone','email','employeeNumber')),
    PRIMARY KEY (batch_id, row_number),
    CHECK (num_nonnulls(client_id, conflict_field) <= 1)
);
