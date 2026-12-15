-- Only transport state. No form contents, balances, credentials or response bodies.
create table workspace_submission_receipt (
    submission_id uuid primary key,
    owner_hash char(64) not null,
    state varchar(16) not null check (state in ('PENDING', 'CONFIRMED', 'RETURNED', 'UNCERTAIN', 'NOT_RECEIVED')),
    started_at timestamptz not null default current_timestamp,
    finished_at timestamptz
);
