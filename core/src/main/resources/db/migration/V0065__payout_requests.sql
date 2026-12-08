-- How a shop gets its money from Bonbon (Bonbon holds what customers paid until the order is done and the complaint window has passed):
-- the shop either asks for a payout when it wants one, or lets Bonbon ask for it every day or every week.
create table payments.payout_settings (
    vendor_id  uuid primary key,
    mode       varchar(12) not null check (mode in ('ON_REQUEST', 'DAILY', 'WEEKLY')),
    updated_at timestamptz not null default now()
);

-- One request per payout. An admin pays it by bank transfer and records the transfer (PAYOUT ledger entry, id = ledger_entry_id).
create table payments.payout_requests (
    id              uuid primary key default gen_random_uuid(),
    vendor_id       uuid        not null,
    amount          integer     not null check (amount > 0),
    status          varchar(10) not null default 'REQUESTED' check (status in ('REQUESTED', 'PAID', 'CANCELLED')),
    source          varchar(10) not null check (source in ('REQUEST', 'SCHEDULE')),
    requested_at    timestamptz not null default now(),
    paid_at         timestamptz,
    bank_reference  varchar(100),
    ledger_entry_id uuid
);
create index payout_requests_open_idx on payments.payout_requests (vendor_id) where status = 'REQUESTED';
create index payout_requests_status_idx on payments.payout_requests (status, requested_at);
