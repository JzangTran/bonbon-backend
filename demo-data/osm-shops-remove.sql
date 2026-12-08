-- Removes exactly the rows osm-shops.sql added (ids starting with f00d, owners osm-quanNNN@seed.bonbon.test). Refuses when one
-- of those shops already has orders, reviews or conversations: those belong to real use of the demo and are not deleted here.
--
--   psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -f demo-data/osm-shops-remove.sql

\set QUIET on
begin;
set local search_path to identity, marketplace, ordering, payments, support, communication, operations, public;

do $remove$
begin
    if exists (select 1 from orders where vendor_id::text like 'f00d%') then
        raise exception 'Some OSM demo shops have orders; not removing anything.';
    end if;
    delete from menu_item_option_groups where menu_item_id in (select id from menu_items where vendor_id::text like 'f00d%');
    delete from menu_items where vendor_id::text like 'f00d%';
    delete from menu_sections where vendor_id::text like 'f00d%';
    delete from quick_replies where vendor_id::text like 'f00d%';
    delete from shop_opening_hours where vendor_id::text like 'f00d%';
    delete from vendor_review_decisions where vendor_id::text like 'f00d%';
    delete from vendor_tax_info where vendor_id::text like 'f00d%';
    delete from vendors where id::text like 'f00d%';
    delete from user_roles where user_id::text like 'f00d%';
    delete from users where id::text like 'f00d%' and email like 'osm-quan%@seed.bonbon.test';
end
$remove$;

commit;
\echo 'OSM demo shops: removed'
