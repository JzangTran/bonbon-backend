-- Group orders (đặt nhóm, owner 2026-12-09): several customers choose their own dishes from one shop in a shared cart; the host places
-- it as ONE order (one address, one payment, one fee) and pays it. The cart lives in its own schema, only ids point elsewhere.
create schema if not exists grouporder;

create table grouporder.carts (
    id               uuid         primary key,
    host_id          uuid         not null,
    vendor_id        uuid         not null,
    vendor_name      varchar(200) not null,
    code             varchar(12)  not null unique,
    status           varchar(10)  not null check (status in ('OPEN', 'LOCKED', 'PLACED', 'CANCELLED', 'EXPIRED')),
    closes_at        timestamptz,                         -- null: no deadline, the host locks it by hand
    order_id         uuid,
    last_activity_at timestamptz  not null,
    created_at       timestamptz  not null
);
create index carts_host_idx on grouporder.carts (host_id, status);
create index carts_open_idx on grouporder.carts (status, closes_at) where status in ('OPEN', 'LOCKED');

create table grouporder.members (
    cart_id      uuid        not null references grouporder.carts (id) on delete cascade,
    customer_id  uuid        not null,
    display_name varchar(60) not null,
    joined_at    timestamptz not null,
    primary key (cart_id, customer_id)
);
create index members_customer_idx on grouporder.members (customer_id);

create table grouporder.items (
    id           uuid         primary key,
    cart_id      uuid         not null references grouporder.carts (id) on delete cascade,
    member_id    uuid         not null,
    menu_item_id uuid         not null,
    quantity     smallint     not null check (quantity between 1 and 99),
    option_ids   uuid[]       not null default '{}',
    note         varchar(200),
    created_at   timestamptz  not null
);
create index items_cart_idx on grouporder.items (cart_id, created_at);

-- who chose a line of an order placed from a group cart, and the order's cart; null for ordinary orders
alter table ordering.order_items add column member_id uuid;
alter table ordering.order_items add column member_name varchar(60);
alter table ordering.orders add column group_cart_id uuid;
create index order_items_member_idx on ordering.order_items (member_id) where member_id is not null;
