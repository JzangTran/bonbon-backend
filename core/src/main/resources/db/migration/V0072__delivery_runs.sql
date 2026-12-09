-- A shop's delivery run: several of its orders taken out together (flows/order/order-batching.md).
create table ordering.delivery_runs (
    id          uuid primary key,
    vendor_id   uuid        not null,
    status      varchar(16) not null check (status in ('PLANNED', 'OUT', 'DONE', 'CANCELLED')),
    created_by  uuid        not null,
    created_at  timestamptz not null default now(),
    started_at  timestamptz,
    finished_at timestamptz
);
create index delivery_runs_vendor_idx on ordering.delivery_runs (vendor_id, created_at desc);

alter table ordering.orders
    add column delivery_run_id uuid references ordering.delivery_runs (id),
    add column run_stop smallint,
    add column run_expected_minutes smallint;
create index orders_delivery_run_idx on ordering.orders (delivery_run_id) where delivery_run_id is not null;
