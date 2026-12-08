"""
Builds osm-shops.sql: demo shops at the positions of real eateries from OpenStreetMap (© OpenStreetMap contributors, ODbL),
under invented names, with invented menus. Pictures are not in the file: the SQL picks them, when it runs, from the shops and
dishes that already have pictures in that database (seed.mjs + photos.mjs), dish photos by category.

    python demo-data/osm/make_sql.py demo-data/osm/places-binh-thanh.json > demo-data/osm-shops.sql

The input is the JSON of an Overpass query such as
    [out:json];(node["amenity"~"^(restaurant|cafe|fast_food|food_court)$"](around:1500,LAT,LNG);
               way["amenity"~"^(restaurant|cafe|fast_food|food_court)$"](around:1500,LAT,LNG););out center tags;
"""
import json
import random
import sys

sys.stdout.reconfigure(encoding="utf-8")

# kind -> (leaf categories its dishes go in, name prefixes, menu [(section, category, [(dish, description, price)])], hours)
KINDS = {
    "com": (["Cơm tấm", "Cơm nhà", "Cơm gà", "Cơm văn phòng", "Cơm niêu"], [
        ("Cơm", "Cơm", [("Cơm tấm sườn bì chả", "Sườn nướng than, bì, chả trứng.", 45000),
                        ("Cơm gà xối mỡ", "Đùi gà chiên giòn, cơm chiên.", 42000),
                        ("Cơm sườn ram", "Sườn non ram mặn ngọt.", 40000),
                        ("Cơm cá kho tộ", "Cá basa kho tộ, canh rau.", 45000),
                        ("Cơm thịt kho trứng", "Thịt ba chỉ kho trứng vịt.", 40000)]),
        ("Nước", "Trà & nước giải khát", [("Trà đá", "", 5000), ("Nước sâm", "Ly lớn.", 15000)])],
        [("10:00", "14:00"), ("16:30", "21:00")]),
    "pho": (["Phở", "Bún bò", "Hủ tiếu", "Bún riêu", "Phở gà"], [
        ("Món nước", "Bún & phở", [("Phở bò tái nạm", "Bánh phở tươi, nước dùng hầm xương 8 tiếng.", 50000),
                                   ("Bún bò Huế", "Bắp bò, giò heo, chả cua.", 50000),
                                   ("Hủ tiếu Nam Vang", "Tôm, thịt bằm, gan, trứng cút.", 48000),
                                   ("Bún riêu cua", "Riêu cua đồng, đậu hũ, huyết.", 40000)]),
        ("Món thêm", "Bún & phở", [("Quẩy", "2 cái.", 5000), ("Trứng chần", "", 7000)])],
        [("06:00", "10:30"), ("16:00", "21:30")]),
    "mi": (["Mì", "Mì Quảng", "Miến gà", "Mì vịt tiềm", "Mì cay"], [
        ("Mì & miến", "Mì & miến", [("Mì xào bò", "Mì trứng xào bò, cải ngọt.", 50000),
                                     ("Mì Quảng gà", "Gà ta, bánh tráng mè.", 45000),
                                     ("Miến gà", "Miến dong, gà xé, mộc nhĩ.", 40000),
                                     ("Mì cay hải sản", "Cấp độ 1 đến 7.", 55000)])],
        [("09:00", "21:30")]),
    "banhmi": (["Bánh mì", "Xôi", "Bánh mì chảo"], [
        ("Bánh mì & xôi", "Bánh mì & xôi", [("Bánh mì thịt nướng", "Pate, đồ chua, rau thơm.", 25000),
                                             ("Bánh mì ốp la", "2 trứng, chả lụa.", 22000),
                                             ("Xôi mặn", "Lạp xưởng, chả, trứng cút, ruốc.", 25000),
                                             ("Bánh mì chảo", "Bò, trứng, pate, xúc xích.", 45000)]),
        ("Nước", "Cà phê", [("Cà phê sữa đá", "", 18000)])],
        [("06:00", "11:00"), ("15:00", "20:00")]),
    "cafe": (["Cà phê", "Café", "Tiệm cà phê", "Coffee"], [
        ("Cà phê", "Cà phê", [("Cà phê sữa đá", "Phin truyền thống.", 25000),
                              ("Bạc xỉu", "", 29000),
                              ("Cà phê muối", "Kem muối béo.", 35000),
                              ("Americano", "", 35000)]),
        ("Trà & bánh", "Trà & nước giải khát", [("Trà đào cam sả", "", 39000), ("Trà vải", "", 39000)]),
        ("Bánh", "Bánh ngọt", [("Bánh croissant bơ", "", 30000), ("Bánh tiramisu", "", 45000)])],
        [("07:00", "22:00")]),
    "trasua": (["Trà sữa", "Tiệm trà", "Trà chanh"], [
        ("Trà sữa", "Trà sữa", [("Trà sữa trân châu đường đen", "Size M.", 35000),
                                ("Trà sữa matcha", "", 39000),
                                ("Trà sữa khoai môn", "", 37000)]),
        ("Trà trái cây", "Trà & nước giải khát", [("Trà chanh giã tay", "", 20000), ("Trà đào", "", 30000)]),
        ("Sinh tố", "Nước ép & sinh tố", [("Sinh tố bơ", "", 40000)])],
        [("09:00", "22:30")]),
    "anvat": (["Gà rán", "Ăn vặt", "Burger", "Xiên que", "Bánh tráng"], [
        ("Đồ ăn nhanh", "Đồ ăn vặt", [("Gà rán giòn (2 miếng)", "Đùi và cánh.", 59000),
                                       ("Burger bò phô mai", "Bò xay, cheddar, dưa chuột.", 55000),
                                       ("Khoai tây chiên", "Phần vừa.", 25000),
                                       ("Bánh tráng trộn", "Xoài, khô bò, trứng cút.", 20000)]),
        ("Nước", "Trà & nước giải khát", [("Pepsi lon", "", 15000)])],
        [("10:00", "22:00")]),
    "lau": (["Lẩu", "Nướng", "Quán nhậu", "Lẩu nướng"], [
        ("Lẩu", "Lẩu & nướng", [("Lẩu thái hải sản (2 người)", "Tôm, mực, nghêu.", 259000),
                                ("Lẩu gà lá é (2 người)", "", 239000)]),
        ("Nướng", "Lẩu & nướng", [("Ba chỉ nướng", "300 g.", 129000), ("Sườn nướng mật ong", "400 g.", 149000)]),
        ("Nước", "Trà & nước giải khát", [("Trà đá", "", 5000)])],
        [("16:00", "23:00")]),
    "che": (["Chè", "Kem", "Tiệm bánh", "Sữa chua"], [
        ("Chè", "Chè & tráng miệng", [("Chè thái", "", 30000), ("Chè khúc bạch", "", 30000), ("Sữa chua nếp cẩm", "", 25000)]),
        ("Bánh", "Bánh ngọt", [("Bánh flan", "2 cái.", 20000), ("Bánh bông lan trứng muối", "", 45000)])],
        [("09:00", "22:00")]),
}

SUFFIX = ["Cô Ba", "Bà Tư", "Chú Hai", "Mai Anh", "Thanh Hà", "Ngọc Lan", "Minh Châu", "Út Hạnh", "An Nhiên", "Phố Nhỏ", "Góc Phố",
          "Gia Định", "Hẻm Xưa", "Bếp Nhà", "Nắng Mới", "Mây Chiều", "Sông Sài Gòn", "Thảo Điền", "Ông Tạ", "Hai Lúa", "Bờ Kè",
          "Hoa Sứ", "Bàng Đỏ", "Lá Me", "Cây Sung", "Sài Gòn Xưa", "Phượng Hồng", "Tám Lùn", "Bảy Hiền", "Kim Liên"]
FAMILY = ["Nguyễn", "Trần", "Lê", "Phạm", "Hoàng", "Huỳnh", "Phan", "Vũ", "Võ", "Đặng", "Bùi", "Đỗ", "Hồ", "Ngô", "Dương", "Lý"]
GIVEN = ["Văn An", "Thị Bình", "Minh Châu", "Quốc Dũng", "Thị Hoa", "Văn Khoa", "Thị Lan", "Hữu Lộc", "Thị Mai", "Văn Nam",
         "Ngọc Oanh", "Thanh Phong", "Thị Quyên", "Văn Sơn", "Thị Thu", "Đức Trí", "Thị Uyên", "Văn Vinh", "Hải Yến", "Kim Xuân"]


def kind_of(tags, rnd):
    amenity = tags.get("amenity", "")
    cuisine = tags.get("cuisine", "")
    if "bubble_tea" in cuisine or "tea" in cuisine:
        return "trasua"
    if "ice_cream" in cuisine or "dessert" in cuisine or "cake" in cuisine:
        return "che"
    if amenity == "cafe" or "coffee" in cuisine:
        return rnd.choice(["cafe", "cafe", "cafe", "trasua"])
    if amenity == "fast_food" or any(k in cuisine for k in ("burger", "chicken", "pizza", "sandwich")):
        return rnd.choice(["anvat", "anvat", "banhmi"])
    if any(k in cuisine for k in ("noodle", "ramen", "japanese", "korean", "chinese")):
        return rnd.choice(["mi", "pho"])
    if "barbecue" in cuisine or "hotpot" in cuisine or "seafood" in cuisine:
        return "lau"
    return rnd.choice(["com", "com", "pho", "pho", "mi", "banhmi", "lau", "che"])


def q(text):
    return "'" + text.replace("'", "''") + "'"


def main(path):
    rnd = random.Random(20261207)
    places = sorted(json.load(open(path, encoding="utf-8"))["elements"], key=lambda e: (e["type"], e["id"]))
    shops, used = [], set()
    for e in places:
        lat = e.get("lat") or e.get("center", {}).get("lat")
        lng = e.get("lon") or e.get("center", {}).get("lon")
        if lat is None or lng is None:
            continue
        kind = kind_of(e.get("tags", {}), rnd)
        prefixes, menu, hours = KINDS[kind]
        for _ in range(50):
            name = f"{rnd.choice(prefixes)} {rnd.choice(SUFFIX)}"
            if name not in used:
                break
        used.add(name)
        street = e.get("tags", {}).get("addr:street")
        shops.append(dict(n=len(shops) + 1, name=name, kind=kind, lat=round(lat, 6), lng=round(lng, 6), street=street,
                          owner=f"{rnd.choice(FAMILY)} {rnd.choice(GIVEN)}", radius=rnd.choice([1.5, 2, 2.5, 3]),
                          fee=rnd.choice([8000, 10000, 12000, 15000]), free=rnd.choice([0, 0, 150000, 200000]),
                          rating=rnd.choice([0, 0, 1]) and rnd.randint(8, 60)))

    out = []
    w = out.append
    w(f"""-- {len(shops)} demo shops around Bình Thạnh (TP. Hồ Chí Minh), each at the position of a real eatery in OpenStreetMap
-- (© OpenStreetMap contributors, ODbL, https://www.openstreetmap.org/copyright). Only the position comes from OSM: the names,
-- owners, menus, prices and hours are invented. Generated by demo-data/osm/make_sql.py.
--
--   psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -f demo-data/osm-shops.sql
--
-- Pictures: logos and covers are copied from shops that already have them, dish photos from dishes of the same category
-- (run seed.mjs and photos.mjs first, or the new shops have no pictures). Owners are accounts on @seed.bonbon.test with no
-- password: they cannot sign in. Safe to run again (fixed ids, ON CONFLICT DO NOTHING); osm-shops-remove.sql deletes exactly these rows.

\\set QUIET on
begin;
set local search_path to identity, marketplace, ordering, payments, support, communication, operations, public;

-- f00d<kind>-0000-4000-8000-<n>: 1 owner, 2 shop, 3 section, 4 dish
create function pg_temp.fid(kind int, n int) returns uuid language sql immutable as
$$ select ('f00d' || lpad(to_hex(kind), 4, '0') || '-0000-4000-8000-' || lpad(to_hex(n), 12, '0'))::uuid $$;

create temp table osm_shop (n int primary key, name text, owner text, lat float8, lng float8, street text, radius numeric,
                            fee int, free int, opens1 time, closes1 time, opens2 time, closes2 time) on commit drop;
create temp table osm_dish (shop int, section int, section_name text, category text, n int, name text, description text,
                            price int) on commit drop;
""")
    rows = []
    dish_rows = []
    for s in shops:
        prefixes, menu, hours = KINDS[s["kind"]]
        h1 = hours[0]
        h2 = hours[1] if len(hours) > 1 else (None, None)
        addr = f"{s['street']}, " if s["street"] else ""
        rows.append(f"({s['n']}, {q(s['name'])}, {q(s['owner'])}, {s['lat']}, {s['lng']}, {q(addr) if addr else 'null'}, {s['radius']}, "
                    f"{s['fee']}, {s['free']}, '{h1[0]}', '{h1[1]}', {q(h2[0]) if h2[0] else 'null'}, {q(h2[1]) if h2[1] else 'null'})")
        d = 0
        for si, (section, category, dishes) in enumerate(menu, 1):
            for name, desc, price in dishes:
                d += 1
                bump = rnd.choice([-5000, 0, 0, 5000]) if price < 200000 else rnd.choice([-20000, 0, 20000])
                dish_rows.append(f"({s['n']}, {si}, {q(section)}, {q(category)}, {d}, {q(name)}, {q(desc) if desc else 'null'}, {max(5000, price + bump)})")
    w("insert into osm_shop values\n  " + ",\n  ".join(rows) + ";\n")
    w("insert into osm_dish values\n  " + ",\n  ".join(dish_rows) + ";\n")
    w("""
do $seed$
declare
    s record;
    d record;
    created timestamptz;
    logos text[];
    covers text[];
    missing text;
begin
    select string_agg(distinct od.category, ', ') into missing from osm_dish od
    where not exists (select 1 from categories c where c.name = od.category and c.active
                      and not exists (select 1 from categories x where x.parent_id = c.id));
    if missing is not null then
        raise exception 'Missing leaf categories: %', missing;
    end if;
    select array_agg(logo_key order by id) into logos from vendors where logo_key is not null and id::text not like 'f00d%';
    select array_agg(cover_key order by id) into covers from vendors where cover_key is not null and id::text not like 'f00d%';

    for s in select * from osm_shop order by n loop
        created := now() - make_interval(days => 30 + s.n % 90);
        insert into users (id, email, name, phone, email_verified, account_type, created_at, updated_at)
        values (pg_temp.fid(1, s.n), format('osm-quan%s@seed.bonbon.test', lpad(s.n::text, 3, '0')), s.owner,
                '0900006' || lpad(s.n::text, 3, '0'), true, 'SELLER', created, created)
        on conflict (id) do nothing;
        insert into user_roles (user_id, role) values (pg_temp.fid(1, s.n), 'SELLER') on conflict do nothing;

        insert into vendors (id, owner_user_id, status, name, phone, email, formatted_address, province, ward, address_detail, lat, lng,
                             delivery_radius_km, delivery_fee, free_delivery_threshold, min_order_value, accepting_orders,
                             submitted_at, decided_at, created_at, updated_at, logo_key, cover_key)
        values (pg_temp.fid(2, s.n), pg_temp.fid(1, s.n), 'APPROVED', s.name, '0900006' || lpad(s.n::text, 3, '0'),
                format('osm-quan%s@seed.bonbon.test', lpad(s.n::text, 3, '0')),
                coalesce(s.street, '') || 'Phường Bình Thạnh, Thành phố Hồ Chí Minh', 'Thành phố Hồ Chí Minh', 'Phường Bình Thạnh',
                left(coalesce(s.street, 'Bình Thạnh'), 200), s.lat, s.lng, s.radius, s.fee, s.free, 0, true,
                created, created + interval '1 day', created, created,
                case when cardinality(logos) > 0 then logos[1 + s.n % cardinality(logos)] end,
                case when cardinality(covers) > 0 then covers[1 + (s.n * 7) % cardinality(covers)] end)
        on conflict (id) do nothing;
        insert into vendor_tax_info (vendor_id, business_type) values (pg_temp.fid(2, s.n), 'INDIVIDUAL') on conflict do nothing;
        insert into vendor_review_decisions (id, vendor_id, decision, decided_by_type, decided_by_id, decided_at)
        values (pg_temp.fid(5, s.n), pg_temp.fid(2, s.n), 'APPROVED', 'ADMIN', pg_temp.fid(1, s.n), created + interval '1 day')
        on conflict (id) do nothing;
        if not exists (select 1 from shop_opening_hours where vendor_id = pg_temp.fid(2, s.n)) then
            insert into shop_opening_hours (vendor_id, weekday, opens_at, closes_at)
            select pg_temp.fid(2, s.n), wd, s.opens1, s.closes1 from generate_series(1, 7) wd;
            if s.opens2 is not null then
                insert into shop_opening_hours (vendor_id, weekday, opens_at, closes_at)
                select pg_temp.fid(2, s.n), wd, s.opens2, s.closes2 from generate_series(1, 7) wd;
            end if;
        end if;
    end loop;

    for d in select distinct on (shop, section) shop, section, section_name from osm_dish order by shop, section loop
        insert into menu_sections (id, vendor_id, name, sort_order)
        values (pg_temp.fid(3, d.shop * 10 + d.section), pg_temp.fid(2, d.shop), d.section_name, d.section)
        on conflict (id) do nothing;
    end loop;

    for d in select od.*, c.id as category_id,
                    (select array_agg(m.photo_key order by m.id) from menu_items m
                     where m.category_id = c.id and m.photo_key is not null and m.vendor_id::text not like 'f00d%') as photos
             from osm_dish od join categories c on c.name = od.category and c.active
                  and not exists (select 1 from categories x where x.parent_id = c.id) loop
        insert into menu_items (id, vendor_id, section_id, category_id, name, description, price, photo_key, sort_order)
        values (pg_temp.fid(4, d.shop * 100 + d.n), pg_temp.fid(2, d.shop), pg_temp.fid(3, d.shop * 10 + d.section), d.category_id,
                d.name, d.description, d.price,
                case when cardinality(d.photos) > 0 then d.photos[1 + (d.shop + d.n) % cardinality(d.photos)] end, d.n)
        on conflict (id) do nothing;
    end loop;
end
$seed$;

commit;
\\echo 'OSM demo shops: done'
""")
    print("".join(out))


main(sys.argv[1])
