-- Customers now pay Bonbon's own bank account (one SePay link) instead of the shop's: the per-shop SePay connections are gone and
-- the transfer feed is global (vendor_id stays only on the old rows).
drop table if exists payments.sepay_connections;
alter table payments.sepay_events drop constraint if exists sepay_events_pkey;
alter table payments.sepay_events alter column vendor_id drop not null;
create unique index sepay_events_global_uq on payments.sepay_events (sepay_id) where vendor_id is null;
