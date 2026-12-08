-- Problems on the way (owner 2026-12-09): the shop reports why an order out for delivery is held up and how much longer it needs;
-- the system notices on its own when an order is late or the courier's phone has gone quiet. Either lets the customer cancel for free.
create table ordering.order_delivery_incidents (
    id            uuid         primary key,
    order_id      uuid         not null references ordering.orders (id) on delete cascade,
    reason        varchar(10)  not null check (reason in ('VEHICLE', 'ACCIDENT', 'TRAFFIC', 'WEATHER', 'LOST', 'OTHER')),
    note          varchar(300),
    delay_minutes smallint     not null check (delay_minutes between 5 and 120),
    reported_by   uuid         not null,
    reported_at   timestamptz  not null
);
create index order_delivery_incidents_order_idx on ordering.order_delivery_incidents (order_id, reported_at desc);

-- set once, so each alert is sent once per order
alter table ordering.orders add column delivery_late_at timestamptz;
alter table ordering.orders add column courier_lost_alerted_at timestamptz;

-- a customer who cancels an order stuck on the way: the shop failed to deliver it
alter table ordering.shop_fault_events drop constraint shop_fault_events_type_check;
alter table ordering.shop_fault_events add constraint shop_fault_events_type_check check (type in ('SHOP_REJECTED', 'NO_RESPONSE',
    'HANDOVER_TIMEOUT', 'SHOP_CANCELLED', 'INCIDENT_FULL_REFUND', 'NO_SHOW_SHOP_AT_FAULT', 'DELIVERY_FAILED'));
