-- Sales over the last eight weeks for every approved shop, so the trend lines have something to draw: the shop list's
-- "Xu hướng 8 tuần" and the "xu hướng bán" beside each dish in a seller's menu. Each shop gets its own shape (rising,
-- falling, steady, new, or up and down), about 25 delivered orders in all, spread over its own dishes with a few
-- favourites, each with its payment and ledger line like a real delivered order.
--
--   psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -f demo-data/sales-trends.sql
--
-- Safe to run again: the ids come from the shop and the order's place in the shape, and every insert is ON CONFLICT DO
-- NOTHING. Every id starts with 5eed, so admin-lists-remove.sql takes these rows away too. The orders are dated from the
-- time of the run, so run it again some weeks later to move the window (new rows are added for the new dates).
-- Needs at least one customer account with a name and phone, and shops with dishes; the customers are accounts already there.

\set QUIET on
begin;
set local search_path to identity, marketplace, ordering, payments, support, communication, operations, public;

-- 5eed<kind>-0000-4000-8000-<12 hex>: kind 0x1e orders, 0x1f lines, 0x20 payments, 0x21 ledger, from the shop, week and order
create function pg_temp.tid(kind int, vendor uuid, week int, j int) returns uuid language sql immutable as
$$ select ('5eed' || lpad(to_hex(kind), 4, '0') || '-0000-4000-8000-'
           || substr(md5(vendor::text || ':' || week || ':' || j || ':' || to_char(current_date, 'IYYY-IW')), 1, 12))::uuid $$;

do $trend$
declare
    -- orders per week, oldest week first
    shapes constant int[] := array[
        1, 1, 2, 2, 3, 4, 5, 6,     -- rising
        6, 5, 5, 4, 3, 2, 2, 1,     -- falling
        3, 4, 3, 4, 3, 4, 3, 4,     -- steady
        0, 0, 0, 0, 1, 2, 4, 5,     -- new
        2, 4, 6, 4, 2, 3, 5, 4];    -- up and down
    customers uuid[];
    ven record;
    dish_ids uuid[]; d1 uuid; d2 uuid;
    shape int; w int; j int; per_week int; k int; dishes int;
    v_order uuid; customer uuid; placed timestamptz; finished timestamptz; method text;
    qty int; price1 int; price2 int; cat1 uuid; rate1 numeric; rate2 numeric; items int; fee int; commission int; total int;
    added int := 0;
begin
    select array_agg(u.id order by u.id) into customers
    from identity.users u join identity.user_roles r on r.user_id = u.id and r.role = 'CUSTOMER'
    where u.phone is not null and u.name is not null;
    if customers is null then
        raise notice 'Không có tài khoản khách nào có tên và số điện thoại: không thêm đơn.';
        return;
    end if;

    for ven in select v.id, v.name, v.formatted_address, v.lat, v.lng from marketplace.vendors v where v.status = 'APPROVED' order by v.id loop
        select array_agg(m.id order by m.sort_order, m.id) into dish_ids
        from marketplace.menu_items m where m.vendor_id = ven.id and m.archived_at is null and m.section_id is not null;
        continue when dish_ids is null;
        dishes := cardinality(dish_ids);
        shape := abs(hashtext(ven.id::text)) % 5;

        for w in 0..7 loop
            per_week := shapes[shape * 8 + w + 1];
            for j in 1..per_week loop
                k := w * 10 + j;
                v_order := pg_temp.tid(30, ven.id, w, j);
                customer := customers[1 + abs(hashtext(v_order::text)) % cardinality(customers)];
                -- week w covers the days (7 - w) * 7 .. (7 - w) * 7 + 6 before now; the latest week ends a few hours ago
                placed := now() - make_interval(days => (7 - w) * 7 + (j * 3) % 6, hours => 3 + (k * 5) % 9, mins => (k * 17) % 60);
                finished := placed + make_interval(mins => 25 + k % 20);
                method := case when k % 4 = 0 then 'ONLINE' else 'COD' end;
                -- the first dishes of the menu sell most
                d1 := dish_ids[1 + ((j * j + w) % least(dishes, 3))];
                d2 := case when k % 3 = 0 and dishes > 1 then dish_ids[1 + (k * 7) % dishes] end;
                if d2 = d1 then d2 := null; end if;
                qty := 1 + k % 2;
                select m.price, m.category_id, coalesce(c.commission_rate, 0.15) into price1, cat1, rate1
                from marketplace.menu_items m join marketplace.categories c on c.id = m.category_id where m.id = d1;
                price2 := 0;
                if d2 is not null then
                    select m.price, coalesce(c.commission_rate, 0.15) into price2, rate2
                    from marketplace.menu_items m join marketplace.categories c on c.id = m.category_id where m.id = d2;
                end if;
                items := price1 * qty + price2;
                commission := round(price1 * qty * rate1) + case when d2 is not null then round(price2 * rate2) else 0 end;
                fee := 10000 + (abs(hashtext(ven.id::text)) % 3) * 5000;
                total := items + fee;

                insert into ordering.orders (id, customer_id, vendor_id, vendor_name, status, payment_method, payment_status, delivery_name, delivery_phone,
                                             delivery_address, delivery_lat, delivery_lng, items_total, delivery_fee, grand_total, commission_amount,
                                             idempotency_key, placed_at, confirmed_at, out_for_delivery_at, finished_at, created_at, updated_at, payment_received_at)
                select v_order, customer, ven.id, ven.name, 'DELIVERED', method, 'PAID', u.name, u.phone,
                       ven.formatted_address, ven.lat + 0.002, ven.lng - 0.002, items, fee, total, commission, 'trend-' || v_order, placed,
                       placed + interval '3 minutes', placed + interval '18 minutes', finished, placed, finished,
                       case when method = 'ONLINE' then placed else finished end
                from identity.users u where u.id = customer
                on conflict do nothing;
                continue when not found;
                added := added + 1;

                insert into ordering.order_items (id, order_id, menu_item_id, position, name, unit_price, quantity, line_total, category_id, commission_rate, commission_amount)
                select pg_temp.tid(31, ven.id, w, j * 2 - 1), v_order, m.id, 1, m.name, m.price, qty, m.price * qty, m.category_id, rate1, round(m.price * qty * rate1)
                from marketplace.menu_items m where m.id = d1
                on conflict (id) do nothing;
                if d2 is not null then
                    insert into ordering.order_items (id, order_id, menu_item_id, position, name, unit_price, quantity, line_total, category_id, commission_rate, commission_amount)
                    select pg_temp.tid(31, ven.id, w, j * 2), v_order, m.id, 2, m.name, m.price, 1, m.price, m.category_id, rate2, round(m.price * rate2)
                    from marketplace.menu_items m where m.id = d2
                    on conflict (id) do nothing;
                end if;

                insert into payments.payments (id, order_id, method, status, amount, customer_id, order_number, created_at, updated_at)
                select pg_temp.tid(32, ven.id, w, j), v_order, method, 'SUCCESS', total, customer, o.number, placed, finished
                from ordering.orders o where o.id = v_order
                on conflict do nothing;

                -- the shop's ledger line: commission owed on a cash order, earnings held on an online one
                insert into payments.ledger_entries (id, vendor_id, type, amount, order_id, acted_by_type, created_at, items_total, discount, delivery_fee, commission)
                values (pg_temp.tid(33, ven.id, w, j), ven.id, case when method = 'ONLINE' then 'ONLINE_EARNING' else 'COD_COMMISSION' end,
                        case when method = 'ONLINE' then total - commission else -commission end, v_order, 'SYSTEM', finished, items, 0, fee, commission)
                on conflict do nothing;
            end loop;
        end loop;
    end loop;
    raise notice 'Đã thêm % đơn đã giao trong 8 tuần.', added;
end
$trend$;

commit;
\set QUIET off
select 'Đã nạp xu hướng bán' as result,
       (select count(*) from ordering.orders where id::text like '5eed001e%') as trend_orders,
       (select count(distinct vendor_id) from ordering.orders where id::text like '5eed001e%') as shops;
