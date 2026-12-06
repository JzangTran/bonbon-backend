-- Removes what admin-lists.sql added: every row whose id starts with 5eed, and the rows the backend made from them after
-- the seed (its jobs and listeners treat seeded orders, complaints and refunds like real ones: logs, notifications,
-- payment attempts, penalty state, chats with a seeded shop).
--
--   psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -f demo-data/admin-lists-remove.sql
--
-- The ledger is append-only (trigger ledger_entries_no_change), so that trigger is switched off inside this transaction
-- for the delete and switched back on before the commit. The database user must own payments.ledger_entries, which the
-- user Flyway migrates with does.

\set QUIET on
begin;
-- the triggers use unqualified table names, as the backend does
set local search_path to identity, marketplace, ordering, payments, support, communication, operations, public;

create temporary table seed_users on commit drop as select id from identity.users where id::text like '5eed%';
create temporary table seed_vendors on commit drop as select id from marketplace.vendors where id::text like '5eed%';
create temporary table seed_orders on commit drop as
    select id from ordering.orders where id::text like '5eed%' or vendor_id in (select id from seed_vendors) or customer_id in (select id from seed_users);
create temporary table seed_payments on commit drop as select id from payments.payments where order_id in (select id from seed_orders);
create temporary table seed_conversations on commit drop as
    select id from communication.conversations where vendor_id in (select id from seed_vendors) or customer_id in (select id from seed_users);

-- support, legal and developer queues
delete from support.support_ticket_messages where ticket_id in (select id from support.support_tickets where id::text like '5eed%' or user_id in (select id from seed_users));
delete from support.support_tickets where id::text like '5eed%' or user_id in (select id from seed_users) or order_id in (select id from seed_orders);
delete from support.contact_request_answers where request_id in (select id from support.contact_requests where id::text like '5eed%');
delete from support.contact_requests where id::text like '5eed%';
delete from support.content_reports where id::text like '5eed%' or target_vendor_id in (select id from seed_vendors) or reporter_user_id in (select id from seed_users);
update support.help_chat_log set matched_article_id = null where matched_article_id::text like '5eed%';
delete from support.help_articles where id::text like '5eed%';
delete from identity.data_subject_requests where id::text like '5eed%' or user_id in (select id from seed_users);
delete from identity.developer_access_requests where id::text like '5eed%';

-- chats and notifications
delete from communication.messages where conversation_id in (select id from seed_conversations);
delete from communication.conversations where id in (select id from seed_conversations);
delete from communication.notifications where recipient_id in (select id from seed_users);
delete from communication.push_devices where user_id in (select id from seed_users);
delete from communication.notification_preferences where user_id in (select id from seed_users);
delete from communication.notification_quiet_hours where user_id in (select id from seed_users);

-- money
delete from payments.payment_refund_log where refund_id in (select id from payments.payment_refunds where payment_id in (select id from seed_payments));
delete from payments.payment_refunds where payment_id in (select id from seed_payments);
delete from payments.payment_attempts where payment_id in (select id from seed_payments);
alter table payments.ledger_entries disable trigger ledger_entries_no_change;
delete from payments.ledger_entries where vendor_id in (select id from seed_vendors) or order_id in (select id from seed_orders);
alter table payments.ledger_entries enable trigger ledger_entries_no_change;
delete from payments.commission_statements where vendor_id in (select id from seed_vendors);
delete from payments.commission_notices where vendor_id in (select id from seed_vendors);
delete from payments.settlement_case_holds where vendor_id in (select id from seed_vendors);
delete from payments.payments where id in (select id from seed_payments);

-- orders, complaints, reviews, penalties
delete from ordering.order_cases where order_id in (select id from seed_orders) or vendor_id in (select id from seed_vendors);
delete from ordering.reviews where order_id in (select id from seed_orders);
delete from ordering.shop_fault_events where vendor_id in (select id from seed_vendors) or order_id in (select id from seed_orders);
delete from ordering.shop_penalties where vendor_id in (select id from seed_vendors);
delete from ordering.shop_performance_state where vendor_id in (select id from seed_vendors);
delete from ordering.orders where id in (select id from seed_orders);

-- shops and people
delete from marketplace.merchant_suspensions where vendor_id in (select id from seed_vendors);
delete from marketplace.dish_category_cases where vendor_id in (select id from seed_vendors);
delete from marketplace.vouchers where vendor_id in (select id from seed_vendors);
delete from marketplace.menu_item_option_groups where menu_item_id in (select id from marketplace.menu_items where vendor_id in (select id from seed_vendors));
delete from marketplace.menu_items where vendor_id in (select id from seed_vendors);
delete from marketplace.option_groups where vendor_id in (select id from seed_vendors);
delete from marketplace.menu_sections where vendor_id in (select id from seed_vendors);
delete from marketplace.vendors where id in (select id from seed_vendors);
delete from identity.users where id in (select id from seed_users);

commit;
\set QUIET off
select 'Đã xoá dữ liệu mẫu' as result,
       (select count(*) from marketplace.vendors where id::text like '5eed%') as shops_left,
       (select count(*) from identity.users where id::text like '5eed%') as accounts_left;
