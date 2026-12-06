-- Sample data for the administrator console lists: shops in every status, orders, reviews, complaints, refunds,
-- penalty points, settlement balances, support tickets, contact requests, reports, data requests, developer access
-- requests and help articles, spread over the last four months so every filter has something to find.
--
--   psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -f demo-data/admin-lists.sql
--
-- Safe to run again: every row has a fixed id and is inserted with ON CONFLICT DO NOTHING, so a second run adds nothing.
-- Every id starts with 5eed and every email ends with @seed.bonbon.test; admin-lists-remove.sql deletes exactly those rows.
-- The seeded accounts have no password and cannot sign in. Nothing here is a real person, shop, phone number or email.
-- Needs the schema up to the current Flyway migration and at least one active leaf category (the category seed has them).

\set QUIET on
begin;
-- the triggers and the queries use unqualified table names, as the backend does
set local search_path to identity, marketplace, ordering, payments, support, communication, operations, public;

-- 5eed<kind>-0000-4000-8000-<n>: one kind per table, n the row within it
create function pg_temp.sid(kind int, n int) returns uuid language sql immutable as
$$ select ('5eed' || lpad(to_hex(kind), 4, '0') || '-0000-4000-8000-' || lpad(to_hex(n), 12, '0'))::uuid $$;

-- the n-th element of a text array, wrapping around
create function pg_temp.pick(items text[], n int) returns text language sql immutable as
$$ select items[1 + ((n - 1) % cardinality(items) + cardinality(items)) % cardinality(items)] $$;

do $seed$
declare
    k_customer constant int := 1;  k_seller constant int := 2;   k_vendor constant int := 3;   k_section constant int := 4;
    k_item constant int := 5;      k_order constant int := 6;    k_line constant int := 7;     k_payment constant int := 8;
    k_review constant int := 9;    k_reply constant int := 10;   k_refund constant int := 11;  k_case constant int := 12;
    k_penalty constant int := 13;  k_ledger constant int := 14;  k_ticket constant int := 15;  k_message constant int := 16;
    k_contact constant int := 17;  k_report constant int := 18;  k_dsr constant int := 19;     k_dev constant int := 20;
    k_article constant int := 21;  k_decision constant int := 22;

    provinces constant text[] := array['Thành phố Hà Nội', 'Thành phố Hồ Chí Minh', 'Thành phố Hà Nội', 'Thành phố Đà Nẵng', 'Thành phố Hồ Chí Minh',
                                       'Thành phố Cần Thơ', 'Thành phố Hà Nội', 'Thành phố Hải Phòng', 'Thành phố Hồ Chí Minh', 'Thành phố Hà Nội'];
    centres constant double precision[] := array[21.0285, 105.8542, 10.7769, 106.7009, 21.0285, 105.8542, 16.0544, 108.2022, 10.7769, 106.7009,
                                                 10.0452, 105.7469, 21.0285, 105.8542, 20.8449, 106.6881, 10.7769, 106.7009, 21.0285, 105.8542];
    wards constant text[] := array['Phường Tây Mỗ', 'Phường Bến Thành', 'Phường Cầu Giấy', 'Phường Hải Châu', 'Phường Tân Định',
                                   'Phường Ninh Kiều', 'Phường Đống Đa', 'Phường Lê Chân', 'Phường Bình Thạnh', 'Phường Hoàn Kiếm'];
    shop_names constant text[] := array['Cơm tấm Sườn Non', 'Bún riêu Cô Ba', 'Phở bò Hàng Than', 'Mì Quảng Bà Mua', 'Bánh mì Hội An',
        'Gà nướng Ò Ó O', 'Bún chả Hương Liên', 'Bánh canh cua Út', 'Cơm gà Hải Nam', 'Lẩu mắm Dạ Lý',
        'Bánh cuốn Thanh Vân', 'Cháo lòng Bà Tư', 'Trà sữa Mộc Trà', 'Cà phê Nhà Gỗ', 'Bánh xèo Mười Xiềm',
        'Hủ tiếu Nam Vang Liên', 'Chè Thái Ý Phương', 'Xôi gà Bà Hằng', 'Bò bía Cô Năm', 'Nem nướng Ninh Hoà',
        'Cơm văn phòng Ngọc Lan', 'Sinh tố Trái Cây Tươi', 'Bánh bao Thọ Phát', 'Gỏi cuốn Sài Gòn', 'Ốc Đào Vĩnh Khánh',
        'Bún bò Huế O Xuân', 'Pizza Lò Củi Nhỏ', 'Bánh tráng trộn Cô Hai', 'Mì vịt tiềm Hoàng', 'Lẩu gà lá é Tao Ngộ'];
    dishes constant text[] := array['Suất đặc biệt', 'Suất thường', 'Phần thêm', 'Đồ uống', 'Món tráng miệng', 'Combo hai người'];
    family constant text[] := array['Nguyễn', 'Trần', 'Lê', 'Phạm', 'Hoàng', 'Vũ', 'Đặng', 'Bùi', 'Đỗ', 'Ngô'];
    given constant text[] := array['Minh Anh', 'Gia Huy', 'Thu Trang', 'Quốc Bảo', 'Ngọc Hân', 'Đức Thắng', 'Khánh Linh', 'Hoài Nam',
                                   'Phương Thảo', 'Tuấn Kiệt', 'Bảo Ngọc', 'Thanh Tùng', 'Mai Chi'];
    comments constant text[] := array['Đồ ăn nóng, giao nhanh, sẽ đặt lại.', 'Hơi mặn so với khẩu vị của mình.', 'Đóng gói cẩn thận, phần ăn đầy đặn.',
        'Giao chậm gần 40 phút, món bị nguội.', 'Ngon, giá hợp lý cho dân văn phòng.', 'Thiếu nước chấm, nhắn quán thì quán gửi bù ngay.',
        'Không giống ảnh, phần thịt ít.', 'Quán dễ thương, ghi chú gì cũng làm theo.', 'Nước dùng đậm đà, bánh mềm.', 'Lần này hơi khô, lần trước ngon hơn.'];
    replies constant text[] := array['Cảm ơn bạn đã ủng hộ quán!', 'Quán xin lỗi vì giao chậm, lần sau quán sẽ chuẩn bị sớm hơn.',
        'Quán đã ghi nhận góp ý về độ mặn, cảm ơn bạn.', 'Cảm ơn bạn, hẹn gặp lại bạn ở đơn sau.'];

    v int; n int; c int; days int; placed timestamptz; finished timestamptz; st text; method text; vstatus text;
    price1 int; price2 int; qty int; items int; fee int; commission int; total int; rating int; leaf uuid; leaf_rate numeric;
    leaf_count int; rstatus text; v_vendor uuid; owner uuid; customer uuid; v_order uuid; created timestamptz; p int;
begin
    select count(*) into leaf_count from marketplace.categories cat
    where cat.active and not exists (select 1 from marketplace.categories x where x.parent_id = cat.id);
    if leaf_count = 0 then
        raise exception 'No active leaf category: run the category seed (Flyway) before this file.';
    end if;

    -- people: 40 customers and 30 sellers, who cannot sign in
    for n in 1..40 loop
        insert into identity.users (id, email, name, phone, email_verified, account_type, created_at, updated_at)
        values (pg_temp.sid(k_customer, n), format('khach%s@seed.bonbon.test', lpad(n::text, 2, '0')),
                pg_temp.pick(family, n) || ' ' || pg_temp.pick(given, n * 3), '0900003' || lpad(n::text, 3, '0'), true, 'CUSTOMER',
                now() - make_interval(days => 150 - n * 3), now() - make_interval(days => 150 - n * 3))
        on conflict (id) do nothing;
        insert into identity.user_roles (user_id, role) values (pg_temp.sid(k_customer, n), 'CUSTOMER') on conflict do nothing;
    end loop;
    for n in 1..30 loop
        insert into identity.users (id, email, name, phone, email_verified, account_type, created_at, updated_at)
        values (pg_temp.sid(k_seller, n), format('chuquan%s@seed.bonbon.test', lpad(n::text, 2, '0')),
                pg_temp.pick(family, n + 4) || ' ' || pg_temp.pick(given, n * 5 + 1), '0900004' || lpad(n::text, 3, '0'), true, 'SELLER',
                now() - make_interval(days => 220 - n * 6), now() - make_interval(days => 220 - n * 6))
        on conflict (id) do nothing;
        insert into identity.user_roles (user_id, role) values (pg_temp.sid(k_seller, n), 'SELLER') on conflict do nothing;
    end loop;

    -- shops: 20 approved, 5 waiting for review (2 of them sent again after a rejection), 2 rejected, 2 suspended, 1 closed
    for v in 1..30 loop
        vstatus := case when v <= 20 then 'APPROVED' when v <= 23 then 'PENDING' when v <= 25 then 'REJECTED'
                        when v <= 27 then 'SUSPENDED' when v = 28 then 'CLOSED' else 'PENDING' end;
        p := 1 + (v - 1) % 10;
        created := case when vstatus = 'PENDING' then now() - make_interval(days => (v % 9) + 1, hours => v)
                        else now() - make_interval(days => 200 - v * 4) end;
        insert into marketplace.vendors (id, owner_user_id, status, name, phone, email, formatted_address, province, ward, address_detail, lat, lng,
                                         delivery_radius_km, delivery_fee, free_delivery_threshold, min_order_value, accepting_orders, rejection_reason,
                                         submitted_at, decided_at, created_at, updated_at, commission_stage, commission_overdue_since, performance_restricted,
                                         closing_reason, closing_requested_at, closed_at)
        values (pg_temp.sid(k_vendor, v), pg_temp.sid(k_seller, v), vstatus, shop_names[v], '0900005' || lpad(v::text, 3, '0'),
                format('quan%s@seed.bonbon.test', lpad(v::text, 2, '0')),
                format('%s Đường Số %s, %s, %s', 10 + v * 3, v, wards[p], provinces[p]), provinces[p], wards[p], format('%s Đường Số %s', 10 + v * 3, v),
                centres[2 * p - 1] + ((v % 7) - 3) * 0.004, centres[2 * p] + ((v % 5) - 2) * 0.005,
                case when v = 7 then 12 else 1.5 + (v % 5) * 0.75 end, 10000 + (v % 3) * 5000, case when v % 4 = 0 then 150000 else 0 end,
                case when v % 3 = 0 then 30000 else 0 end, v not in (5, 14),
                case when vstatus = 'REJECTED' then 'Ảnh giấy tờ mờ, không đọc được số.' end,
                created + interval '1 day', case when vstatus <> 'PENDING' then created + interval '3 days' end, created, created,
                case v when 3 then 'OVERDUE' when 9 then 'OVERDUE' when 11 then 'RESTRICTED' when 16 then 'PAUSED' else 'NONE' end,
                case when v in (3, 9, 11, 16) then now() - make_interval(days => 5 + v) end,
                v in (6, 13),
                case when vstatus = 'CLOSED' then 'TOO_FEW_ORDERS' end,
                case when vstatus = 'CLOSED' then now() - interval '20 days' end,
                case when vstatus = 'CLOSED' then now() - interval '10 days' end)
        on conflict (id) do nothing;
        insert into marketplace.vendor_tax_info (vendor_id, business_type)
        values (pg_temp.sid(k_vendor, v), case when v % 3 = 0 then 'HOUSEHOLD' else 'INDIVIDUAL' end)
        on conflict do nothing;
        if vstatus <> 'PENDING' then
            insert into marketplace.vendor_review_decisions (id, vendor_id, decision, reason, decided_by_type, decided_by_id, decided_at)
            values (pg_temp.sid(k_decision, v), pg_temp.sid(k_vendor, v), case when vstatus = 'REJECTED' then 'REJECTED' else 'APPROVED' end,
                    case when vstatus = 'REJECTED' then 'Ảnh giấy tờ mờ, không đọc được số.' end, 'ADMIN', pg_temp.sid(k_seller, v), created + interval '3 days')
            on conflict (id) do nothing;
        elsif v >= 29 then
            -- sent again after a rejection
            insert into marketplace.vendor_review_decisions (id, vendor_id, decision, reason, decided_by_type, decided_by_id, decided_at)
            values (pg_temp.sid(k_decision, v), pg_temp.sid(k_vendor, v), 'REJECTED', 'Địa chỉ trên bản đồ không khớp địa chỉ đăng ký.', 'ADMIN',
                    pg_temp.sid(k_seller, v), created - interval '2 days')
            on conflict (id) do nothing;
        end if;

        -- a menu of three dishes in one section, each in a leaf category
        insert into marketplace.menu_sections (id, vendor_id, name, created_at, updated_at)
        values (pg_temp.sid(k_section, v), pg_temp.sid(k_vendor, v), 'Món chính', created, created)
        on conflict (id) do nothing;
        for n in 1..3 loop
            select cat.id into leaf from marketplace.categories cat
            where cat.active and not exists (select 1 from marketplace.categories x where x.parent_id = cat.id)
            order by cat.id offset (v + n) % leaf_count limit 1;
            insert into marketplace.menu_items (id, vendor_id, section_id, category_id, name, price, sort_order, created_at, updated_at)
            values (pg_temp.sid(k_item, v * 10 + n), pg_temp.sid(k_vendor, v), pg_temp.sid(k_section, v), leaf,
                    split_part(shop_names[v], ' ', 1) || ' ' || lower(pg_temp.pick(dishes, v + n)), 30000 + ((v * 3 + n) % 8) * 5000, n, created, created)
            on conflict (id) do nothing;
        end loop;
    end loop;

    -- orders: twelve for every shop that has sold, over the last four months
    for v in 1..28 loop
        continue when v between 21 and 25;
        v_vendor := pg_temp.sid(k_vendor, v);
        owner := pg_temp.sid(k_seller, v);
        for c in 1..12 loop
            n := (v - 1) * 12 + c;
            customer := pg_temp.sid(k_customer, 1 + (n * 7) % 40);
            v_order := pg_temp.sid(k_order, n);
            days := (n * 13) % 120;
            placed := now() - make_interval(days => days, hours => 1 + n % 9, mins => (n * 17) % 60);
            finished := placed + make_interval(mins => 30 + n % 25);
            st := case n % 20 when 0 then 'CANCELLED' when 1 then 'CANCELLED' when 2 then 'REJECTED' when 3 then 'NOT_DELIVERED' else 'DELIVERED' end;
            method := case when n % 4 = 0 then 'ONLINE' else 'COD' end;
            select price, category_id into price1, leaf from marketplace.menu_items where id = pg_temp.sid(k_item, v * 10 + 1 + n % 3);
            select coalesce(commission_rate, 0.15) into leaf_rate from marketplace.categories where id = leaf;
            qty := 1 + n % 2;
            price2 := case when n % 3 = 0 then (select price from marketplace.menu_items where id = pg_temp.sid(k_item, v * 10 + 1 + (n + 1) % 3)) else 0 end;
            items := price1 * qty + price2;
            fee := 10000 + (v % 3) * 5000;
            commission := round(items * leaf_rate);
            total := items + fee;
            insert into ordering.orders (id, customer_id, vendor_id, vendor_name, status, payment_method, payment_status, delivery_name, delivery_phone,
                                         delivery_address, delivery_lat, delivery_lng, note, items_total, delivery_fee, grand_total, commission_amount,
                                         idempotency_key, placed_at, confirmed_at, out_for_delivery_at, finished_at, created_at, updated_at, payment_received_at)
            select v_order, customer, v_vendor, shop_names[v], st, method,
                   case when st = 'DELIVERED' or method = 'ONLINE' then 'PAID' else 'PENDING' end,
                   u.name, u.phone, ven.formatted_address, ven.lat + 0.002, ven.lng - 0.002, case when n % 6 = 0 then 'Không lấy hành' end,
                   items, fee, total, case when st = 'DELIVERED' then commission else 0 end, 'seed-' || n, placed,
                   case when st <> 'REJECTED' then placed + interval '3 minutes' end,
                   case when st in ('DELIVERED', 'NOT_DELIVERED') then placed + interval '20 minutes' end,
                   case when st = 'DELIVERED' then finished end, placed, finished,
                   case when st = 'DELIVERED' or method = 'ONLINE' then case when method = 'ONLINE' then placed else finished end end
            from identity.users u, marketplace.vendors ven where u.id = customer and ven.id = v_vendor
            on conflict do nothing;
            insert into ordering.order_items (id, order_id, menu_item_id, position, name, unit_price, quantity, line_total, category_id, commission_rate, commission_amount)
            select pg_temp.sid(k_line, n * 2 - 1), v_order, m.id, 1, m.name, m.price, qty, m.price * qty, m.category_id, leaf_rate, round(m.price * qty * leaf_rate)
            from marketplace.menu_items m where m.id = pg_temp.sid(k_item, v * 10 + 1 + n % 3)
            on conflict (id) do nothing;
            if price2 > 0 then
                insert into ordering.order_items (id, order_id, menu_item_id, position, name, unit_price, quantity, line_total, category_id, commission_rate, commission_amount)
                select pg_temp.sid(k_line, n * 2), v_order, m.id, 2, m.name, m.price, 1, m.price, m.category_id, leaf_rate, round(m.price * leaf_rate)
                from marketplace.menu_items m where m.id = pg_temp.sid(k_item, v * 10 + 1 + (n + 1) % 3)
                on conflict (id) do nothing;
            end if;
            insert into payments.payments (id, order_id, method, status, amount, customer_id, order_number, created_at, updated_at)
            select pg_temp.sid(k_payment, n), v_order, method,
                   case when st = 'DELIVERED' or method = 'ONLINE' then 'SUCCESS' else 'FAILED' end, total, customer, o.number, placed, finished
            from ordering.orders o where o.id = v_order
            on conflict do nothing;

            if st = 'DELIVERED' then
                -- the shop's ledger line for the order: commission owed on cash orders, earnings held on online ones
                insert into payments.ledger_entries (id, vendor_id, type, amount, order_id, acted_by_type, created_at, items_total, discount, delivery_fee, commission)
                values (pg_temp.sid(k_ledger, n), v_vendor, case when method = 'ONLINE' then 'ONLINE_EARNING' else 'COD_COMMISSION' end,
                        case when method = 'ONLINE' then total - commission else -commission end, v_order, 'SYSTEM', finished, items, 0, fee, commission)
                on conflict do nothing;
                -- two orders in three get a review, one review in two a reply
                if n % 3 <> 0 then
                    rating := (array[5, 4, 5, 3, 5, 4, 2, 5, 1, 4, 5, 3])[1 + n % 12];
                    insert into ordering.reviews (id, order_id, vendor_id, customer_id, rating, comment, reviewer_name, created_at, updated_at, hidden_at, hidden_reason)
                    select pg_temp.sid(k_review, n), v_order, v_vendor, customer, rating, case when n % 5 <> 0 then pg_temp.pick(comments, n) end,
                           split_part(u.name, ' ', 3) || ' ' || left(u.name, 1) || '.', finished + interval '2 hours', finished + interval '2 hours',
                           case when n % 29 = 0 then finished + interval '1 day' end, case when n % 29 = 0 then 'Ngôn từ xúc phạm người khác.' end
                    from identity.users u where u.id = customer
                    on conflict do nothing;
                    if n % 2 = 0 then
                        insert into ordering.review_responses (id, review_id, text, acted_by_type, acted_by_id, created_at, updated_at)
                        values (pg_temp.sid(k_reply, n), pg_temp.sid(k_review, n), pg_temp.pick(replies, n), 'SHOP_ACCOUNT', owner,
                                finished + interval '5 hours', finished + interval '5 hours')
                        on conflict do nothing;
                    end if;
                end if;
            end if;

            -- refunds of online payments: the order fell through, or the money came in after the order was closed
            if method = 'ONLINE' and (st <> 'DELIVERED' or n % 16 = 4) then
                -- a gateway refund still waiting would be sent to the gateway by the refund job, so gateway ones are seeded as finished
                rstatus := case when n % 3 = 0 then (array['COMPLETED', 'FAILED'])[1 + n % 2]
                                else (array['REQUESTED', 'NEEDS_DESTINATION', 'COMPLETED', 'REQUESTED', 'FAILED'])[1 + n % 5] end;
                insert into payments.payment_refunds (id, payment_id, reason, amount, status, mode, destination_bank, destination_name, requested_by_type,
                                                      created_at, updated_at, completed_at, transferred_at, failure_reason, bank_reference)
                values (pg_temp.sid(k_refund, n), pg_temp.sid(k_payment, n), case when st <> 'DELIVERED' then 'ORDER_CLOSED' else 'LATE_PAYMENT' end, total,
                        rstatus, case when n % 3 = 0 then 'GATEWAY' else 'MANUAL' end,
                        case when n % 3 <> 0 and rstatus <> 'NEEDS_DESTINATION' then 'Vietcombank' end,
                        case when n % 3 <> 0 and rstatus <> 'NEEDS_DESTINATION' then upper(pg_temp.pick(family, n)) || ' VAN ' || upper(split_part(pg_temp.pick(given, n), ' ', 1)) end,
                        'SYSTEM', finished, finished, case when rstatus = 'COMPLETED' then finished + interval '1 day' end,
                        case when rstatus = 'COMPLETED' and n % 3 <> 0 then finished + interval '1 day' end,
                        case when rstatus = 'FAILED' then 'Giao dịch hoàn bị từ chối, cần chuyển khoản tay.' end,
                        case when rstatus = 'COMPLETED' and n % 3 <> 0 then 'SEED-FT' || n end)
                on conflict do nothing;
            end if;

            -- complaints on delivered orders, in every state of the queue
            if st = 'DELIVERED' and n % 11 = 0 then
                insert into ordering.order_cases (id, order_id, vendor_id, customer_id, type, status, refund_amount, commission_amount, note, shop_response,
                                                  shop_response_note, shop_response_due_at, shop_responded_at, opened_by_type, opened_by_id, opened_at,
                                                  decided_by_type, decided_at, reason, order_number, customer_name)
                select pg_temp.sid(k_case, n), v_order, v_vendor, customer,
                       (array['MISSING_ITEM', 'QUALITY', 'WRONG_ITEM', 'NOT_RECEIVED'])[1 + (n / 11) % 4],
                       (array['AWAITING_SHOP', 'OPEN', 'UPHELD', 'DISMISSED', 'AWAITING_SHOP', 'OPEN'])[1 + (n / 11) % 6],
                       price1, round(price1 * leaf_rate), 'Mở túi ra thấy thiếu món, đã chụp ảnh lại.',
                       case when (n / 11) % 6 in (1, 2, 3, 5) then (array['ACCEPTED', 'DISPUTED'])[1 + (n / 11) % 2] end,
                       case when (n / 11) % 6 in (1, 2, 3, 5) then 'Quán đã kiểm tra camera lúc đóng gói.' end,
                       case when (n / 11) % 6 = 0 then now() - interval '6 hours' when (n / 11) % 6 = 4 then now() + interval '18 hours' else finished + interval '1 day' end,
                       case when (n / 11) % 6 in (1, 2, 3, 5) then finished + interval '5 hours' end,
                       'CUSTOMER', customer, greatest(finished + interval '1 hour', now() - make_interval(days => (n / 11) % 25, hours => 3)),
                       case when (n / 11) % 6 in (2, 3) then 'ADMIN' end, case when (n / 11) % 6 in (2, 3) then now() - interval '1 day' end,
                       case when (n / 11) % 6 in (2, 3) then 'Đối chiếu ảnh của khách và câu trả lời của quán.' end, o.number, o.delivery_name
                from ordering.orders o where o.id = v_order
                on conflict do nothing;
            end if;
        end loop;
    end loop;

    -- the shops' ratings follow their seeded reviews
    update marketplace.vendors ven set rating_sum = r.s, rating_count = r.c
    from (select rv.vendor_id, sum(rv.rating) as s, count(*) as c from ordering.reviews rv where id::text like '5eed%' and rv.hidden_at is null group by rv.vendor_id) r
    where ven.id = r.vendor_id and ven.id::text like '5eed%';

    -- money moves: payouts to some shops, collections from others
    for v in 1..20 loop
        if v % 3 = 0 then
            insert into payments.ledger_entries (id, vendor_id, type, amount, reference, note, acted_by_type, created_at)
            values (pg_temp.sid(k_ledger, 1000 + v), pg_temp.sid(k_vendor, v), 'PAYOUT', -(50000 + v * 10000), 'SEED-PAYOUT-' || v,
                    'Chi trả định kỳ', 'ADMIN', now() - make_interval(days => 10 + v * 3))
            on conflict do nothing;
        elsif v % 4 = 0 then
            insert into payments.ledger_entries (id, vendor_id, type, amount, reference, note, acted_by_type, created_at)
            values (pg_temp.sid(k_ledger, 1000 + v), pg_temp.sid(k_vendor, v), 'COLLECTION', 40000 + v * 5000, 'SEED-THU-' || v,
                    'Quán chuyển trả hoa hồng', 'ADMIN', now() - make_interval(days => 5 + v))
            on conflict do nothing;
        end if;
    end loop;

    -- penalty points for twelve shops, three of them appealing
    for v in 1..12 loop
        insert into ordering.shop_penalties (id, vendor_id, points, source, week_start, finished_orders, fault_orders, reason, status, issued_at, expires_at,
                                             decided_by_type, decided_at, decision_reason, appeal_status, appeal_reason, appealed_at)
        values (pg_temp.sid(k_penalty, v), pg_temp.sid(k_vendor, v), 1 + v % 6, 'WEEKLY', (date_trunc('week', now()) - make_interval(days => 7 * (1 + v % 4)))::date,
                20 + v * 3, 2 + v % 5, 'Tỷ lệ đơn lỗi do quán vượt ngưỡng trong tuần.', case when v = 4 then 'WAIVED' else 'ACTIVE' end,
                date_trunc('week', now()) - make_interval(days => 7 * (v % 4)), date_trunc('week', now()) - make_interval(days => 7 * (v % 4)) + interval '90 days',
                case when v = 4 then 'ADMIN' end, case when v = 4 then now() - interval '2 days' end, case when v = 4 then 'Lỗi do sự cố mất điện cả khu.' end,
                case when v in (2, 5, 9) then 'PENDING' end, case when v in (2, 5, 9) then 'Các đơn lỗi do khách nhập sai địa chỉ.' end,
                case when v in (2, 5, 9) then now() - make_interval(days => v % 4, hours => v) end)
        on conflict do nothing;
    end loop;

    -- support tickets from customers and sellers, each with its first message
    for n in 1..18 loop
        owner := case when n % 2 = 1 then pg_temp.sid(k_customer, n) else pg_temp.sid(k_seller, n) end;
        created := now() - make_interval(days => (n * 2) % 30, hours => n * 3 % 24);
        insert into support.support_tickets (id, user_id, audience, order_id, order_number, subject, status, created_at, updated_at, closed_at, closed_by_type)
        select pg_temp.sid(k_ticket, n), owner, case when n % 2 = 1 then 'CUSTOMER' else 'SHOP' end,
               case when n % 3 = 0 then o.id end, case when n % 3 = 0 then o.number end,
               pg_temp.pick(array['Không nhận được mã giảm giá', 'Đơn bị huỷ nhưng chưa được hoàn tiền', 'Không đổi được số điện thoại',
                                  'Hỏi về cách tính hoa hồng', 'Muốn đổi tài khoản nhận tiền', 'Ứng dụng báo lỗi khi thanh toán',
                                  'Quán giao thiếu món', 'Không đăng nhập được bằng Google', 'Cần xuất hoá đơn tháng'], n),
               (array['OPEN', 'ANSWERED', 'CLOSED'])[1 + n % 3], created,
               created + make_interval(hours => case when n % 3 = 0 then 0 else 2 + n % 5 end),
               case when n % 3 = 2 then created + interval '1 day' end, case when n % 3 = 2 then 'ADMIN' end
        from ordering.orders o where o.id = pg_temp.sid(k_order, n * 5)
        on conflict do nothing;
        insert into support.support_ticket_messages (id, ticket_id, author_type, author_id, body, created_at)
        values (pg_temp.sid(k_message, n), pg_temp.sid(k_ticket, n), 'USER', owner, 'Mình cần hỗ trợ, chi tiết như tiêu đề. Cảm ơn bạn.', created)
        on conflict do nothing;
    end loop;

    -- messages from the public contact form
    for n in 1..18 loop
        created := now() - make_interval(days => (n * 3) % 40, hours => n % 11);
        insert into support.contact_requests (id, full_name, email, role, topic, message, status, created_at, updated_at, closed_at)
        values (pg_temp.sid(k_contact, n), pg_temp.pick(family, n + 2) || ' ' || pg_temp.pick(given, n + 7),
                format('lienhe%s@seed.bonbon.test', lpad(n::text, 2, '0')),
                (array['CUSTOMER', 'SELLER', 'OTHER'])[1 + n % 3], (array['ORDER', 'ACCOUNT', 'SHOP', 'PAYMENT', 'OTHER'])[1 + n % 5],
                pg_temp.pick(array['Tôi muốn mở quán ở khu chung cư, cần chuẩn bị giấy tờ gì?', 'Tài khoản của tôi bị khoá không rõ lý do.',
                                   'Đơn hôm qua giao sai địa chỉ, ai chịu trách nhiệm?', 'Bên mình muốn hợp tác quảng cáo trên ứng dụng.',
                                   'Phí hoa hồng hiện tại là bao nhiêu phần trăm?', 'Tôi chuyển khoản nhầm, làm sao lấy lại?'], n),
                (array['OPEN', 'OPEN', 'ANSWERED', 'CLOSED'])[1 + n % 4], created, created + make_interval(hours => n % 4 * 3),
                case when n % 4 = 3 then created + interval '2 days' end)
        on conflict do nothing;
    end loop;

    -- reports about reviews and shops, some overdue, some contested
    for n in 1..14 loop
        created := now() - make_interval(days => n % 6, hours => 2 + n * 5 % 20);
        if n % 2 = 1 then
            insert into support.content_reports (id, reporter_user_id, reporter_side, target_type, target_id, target_vendor_id, reason_code, note, evidence,
                                                 status, decision_code, decision_reason, decided_at, contested_at, contest_note, created_at)
            select pg_temp.sid(k_report, n), ven.owner_user_id, 'SELLER', 'REVIEW', r.id, r.vendor_id,
                   (array['OFFENSIVE', 'FALSE_INFORMATION', 'SPAM'])[1 + n % 3], 'Đánh giá không đúng sự thật.',
                   jsonb_build_object('rating', r.rating, 'comment', coalesce(r.comment, ''), 'orderId', r.order_id, 'authorId', r.customer_id, 'reviewId', r.id,
                                      'shopName', ven.name, 'vendorId', r.vendor_id, 'createdAt', r.created_at, 'reviewerName', r.reviewer_name),
                   (array['OPEN', 'OPEN', 'ACTIONED', 'DISMISSED'])[1 + n % 4],
                   (array[null, null, 'CONTENT_HIDDEN', 'NO_VIOLATION'])[1 + n % 4], case when n % 4 >= 2 then 'Đã xem nội dung và lịch sử đơn.' end,
                   case when n % 4 >= 2 then created + interval '20 hours' end, case when n % 4 = 3 then created + interval '2 days' end,
                   case when n % 4 = 3 then 'Tôi không đồng ý với quyết định.' end, created
            from ordering.reviews r join marketplace.vendors ven on ven.id = r.vendor_id
            where r.id = (select id from ordering.reviews where id::text like '5eed%' order by id offset n * 3 limit 1)
            on conflict do nothing;
        else
            insert into support.content_reports (id, reporter_user_id, reporter_side, target_type, target_id, target_vendor_id, reason_code, note, evidence,
                                                 status, decision_code, decision_reason, decided_at, contested_at, contest_note, created_at)
            select pg_temp.sid(k_report, n), pg_temp.sid(k_customer, n), 'CUSTOMER', 'SHOP', ven.id, ven.id,
                   (array['SCAM_OR_FRAUD', 'INAPPROPRIATE_IMAGE', 'FALSE_INFORMATION', 'OTHER'])[1 + n % 4], 'Ảnh món ăn không giống thực tế.',
                   jsonb_build_object('shopId', ven.id, 'shopName', ven.name),
                   (array['OPEN', 'OPEN', 'ACTIONED', 'DISMISSED'])[1 + n / 2 % 4],
                   (array[null, null, 'ESCALATED', 'DUPLICATE'])[1 + n / 2 % 4], case when n / 2 % 4 >= 2 then 'Đã đối chiếu với hồ sơ quán.' end,
                   case when n / 2 % 4 >= 2 then created + interval '10 hours' end, null, null, created
            from marketplace.vendors ven where ven.id = pg_temp.sid(k_vendor, n)
            on conflict do nothing;
        end if;
    end loop;

    -- requests about personal data, some past their due date
    for n in 1..10 loop
        created := now() - make_interval(days => n * 4, hours => n);
        insert into identity.data_subject_requests (id, user_id, audience, type, details, status, received_at, ack_due_at, due_at, extended, extension_reason,
                                                    response_note, closed_at)
        values (pg_temp.sid(k_dsr, n), case when n % 3 = 0 then pg_temp.sid(k_seller, n) else pg_temp.sid(k_customer, n) end,
                case when n % 3 = 0 then 'SELLER' else 'CUSTOMER' end,
                (array['ACCESS', 'CORRECT', 'WITHDRAW', 'RESTRICT', 'OBJECT', 'DELETE'])[1 + n % 6], 'Tôi muốn biết nền tảng lưu những dữ liệu nào về tôi.',
                (array['RECEIVED', 'IN_PROGRESS', 'COMPLETED', 'IN_PROGRESS', 'REJECTED'])[1 + n % 5], created, created + interval '3 days',
                created + case when n = 8 then interval '60 days' else interval '30 days' end, n = 8,
                case when n = 8 then 'Yêu cầu phức tạp, cần thêm thời gian tổng hợp.' end,
                case when n % 5 in (2, 4) then 'Đã trả lời qua email.' end, case when n % 5 in (2, 4) then created + interval '7 days' end)
        on conflict do nothing;
    end loop;

    -- developers asking for API access
    for n in 1..9 loop
        created := now() - make_interval(days => n * 5, hours => n);
        insert into identity.developer_access_requests (id, name, email, company, website, purpose, status, reason, decided_at, created_at)
        values (pg_temp.sid(k_dev, n), pg_temp.pick(family, n + 5) || ' ' || pg_temp.pick(given, n + 2), format('dev%s@seed.bonbon.test', n),
                pg_temp.pick(array['Công ty Phần mềm Sao Mai', 'Nhóm sinh viên Bách khoa', 'Chuỗi văn phòng Ánh Dương', null], n),
                case when n % 2 = 0 then format('https://example.com/team%s', n) end,
                pg_temp.pick(array['Đồng bộ thực đơn từ phần mềm bán hàng của quán.', 'Làm đồ án môn học về giao đồ ăn nội khu.',
                                   'Đặt cơm trưa cho nhân viên qua hệ thống nội bộ.'], n),
                (array['PENDING', 'APPROVED', 'REJECTED'])[1 + n % 3], case when n % 3 = 2 then 'Mục đích sử dụng chưa rõ.' end,
                case when n % 3 <> 0 then created + interval '1 day' end, created)
        on conflict do nothing;
    end loop;

    -- help articles, drafts and published, for each audience
    for n in 1..8 loop
        created := now() - make_interval(days => n * 9);
        insert into support.help_articles (id, title, body, audience, status, created_at, updated_at)
        values (pg_temp.sid(k_article, n),
                pg_temp.pick(array['Cách huỷ đơn khi quán chưa xác nhận', 'Khi nào tôi nhận được tiền hoàn', 'Cách đổi tài khoản nhận tiền của quán',
                                   'Điểm phạt được tính thế nào', 'Vì sao quán không hiện trên trang chủ', 'Cách báo cáo một đánh giá sai sự thật',
                                   'Đổi địa chỉ giao hàng mặc định', 'Tạm ngưng nhận đơn khi quán nghỉ'], n) || ' (mẫu)',
                'Bài viết mẫu dùng để thử danh sách bài trợ giúp. Nội dung chính thức sẽ được biên tập lại.',
                (array['ALL', 'CUSTOMER', 'SELLER'])[1 + n % 3], case when n % 3 = 0 then 'DRAFT' else 'PUBLISHED' end, created, created + make_interval(days => n))
        on conflict do nothing;
    end loop;
end
$seed$;

commit;
\set QUIET off
select 'Đã nạp dữ liệu mẫu' as result,
       (select count(*) from marketplace.vendors where id::text like '5eed%') as shops,
       (select count(*) from ordering.orders where id::text like '5eed%') as orders,
       (select count(*) from ordering.reviews where id::text like '5eed%') as reviews,
       (select count(*) from ordering.order_cases where id::text like '5eed%') as cases,
       (select count(*) from payments.payment_refunds where id::text like '5eed%') as refunds;
