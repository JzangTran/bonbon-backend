-- What customers do in the app, for the insight service: searches, what they were shown, the shops and dishes they opened, what went
-- into and out of the cart. Orders are not repeated here: insight reads them from ordering.orders.
-- Written only by core (activity module); insight reads it. One row per event, typed columns rather than a JSON bag so that the
-- analysis is plain SQL. Guests are counted too (customer_id null), tied together by the random install id the app keeps.
create schema if not exists activity;

create table activity.events (
    id           bigint generated always as identity primary key,
    occurred_at  timestamptz not null,                 -- when it happened on the phone (clamped to the receive time when in the future)
    received_at  timestamptz not null default now(),
    customer_id  uuid,                                 -- the signed-in customer, null for a guest
    device_id    uuid        not null,                 -- random id the app makes on install, not a hardware id
    session_id   uuid        not null,                 -- new after 30 minutes in the background
    platform     varchar(8)  check (platform in ('ANDROID', 'IOS', 'WEB')),
    app_version  varchar(20),
    type         varchar(16) not null check (type in ('APP_OPEN', 'SEARCH', 'CATEGORY_OPEN', 'IMPRESSION', 'SHOP_VIEW', 'DISH_VIEW',
                                                      'CART_ADD', 'CART_REMOVE', 'CHECKOUT_START')),
    surface      varchar(12) check (surface in ('HOME', 'SEARCH', 'CATEGORY', 'SHOP', 'FAVORITES', 'ORDERS', 'ASSISTANT', 'NOTIFICATION',
                                                'LINK', 'CART', 'OTHER')),
    shop_id      uuid,
    dish_id      uuid,
    category_id  uuid,
    query        varchar(100),                         -- SEARCH: what was typed, trimmed
    result_count integer check (result_count >= 0),    -- SEARCH: how many results came back
    quantity     integer check (quantity > 0),         -- CART_ADD, CART_REMOVE
    position     integer check (position >= 0),        -- SHOP_VIEW, DISH_VIEW: place in the list it was opened from
    items        jsonb,                                -- IMPRESSION: [{"shop": uuid, "dish": uuid|null, "position": n}], at most 50
    lat          double precision,                     -- where the list was for, rounded to about 100 m
    lng          double precision
);

create index events_customer_idx on activity.events (customer_id, occurred_at) where customer_id is not null;
create index events_device_idx on activity.events (device_id, occurred_at);
create index events_shop_idx on activity.events (shop_id, occurred_at) where shop_id is not null;
create index events_type_time_idx on activity.events (type, occurred_at);
create index events_received_brin on activity.events using brin (received_at);
