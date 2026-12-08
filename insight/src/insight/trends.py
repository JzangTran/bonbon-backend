"""
What a shop's customers did over a period, next to the period just before it: how many people saw the shop, opened it, put
something in the cart and ordered; which dishes they looked at and bought; at what time of day; where they came from; and what
people around the shop searched for. Plain counts with their comparison, no verdicts: the seller draws the conclusions.

People are counted by app install (device), so a guest and a signed-in customer count alike and one person opening the shop five
times counts once. Search terms only show when enough different people typed them, so a term never points at one customer.
"""

from dataclasses import dataclass, field
from datetime import datetime

from insight.data import COUNTED, HOURS

# a search term shows only when at least this many different devices typed it in the period
MIN_SEARCHERS = 3
TOP_TERMS = 10
TOP_DISHES = 30
SURFACES = ("HOME", "SEARCH", "CATEGORY", "FAVORITES", "ORDERS", "ASSISTANT", "NOTIFICATION", "LINK", "CART", "OTHER")


@dataclass
class Funnel:
    shown: int = 0  # devices that had the shop on screen in a list
    viewed: int = 0  # devices that opened the shop
    added: int = 0  # devices that put one of its dishes in the cart
    checkout: int = 0  # devices that started checkout at the shop
    ordered: int = 0  # customers who placed an order (not cancelled)
    orders: int = 0  # orders placed (not cancelled)


@dataclass
class DishTrend:
    id: str
    name: str
    viewed: int = 0
    added: int = 0
    sold: int = 0
    previous_viewed: int = 0
    previous_added: int = 0
    previous_sold: int = 0


@dataclass
class Daypart:
    part: str
    viewed: int = 0
    orders: int = 0
    previous_viewed: int = 0
    previous_orders: int = 0


@dataclass
class Source:
    surface: str
    viewed: int = 0
    previous_viewed: int = 0


@dataclass
class Term:
    term: str
    searchers: int
    previous_searchers: int
    matching_dishes: int


@dataclass
class ShopTrends:
    current: Funnel = field(default_factory=Funnel)
    previous: Funnel = field(default_factory=Funnel)
    dishes: list[DishTrend] = field(default_factory=list)
    dayparts: list[Daypart] = field(default_factory=list)
    sources: list[Source] = field(default_factory=list)
    terms: list[Term] = field(default_factory=list)


def daypart_case(column: str) -> str:
    """SQL that names the part of the day a timestamp falls in (Vietnam time), as data.HOURS splits it."""
    hour = f"extract(hour from {column} at time zone 'Asia/Ho_Chi_Minh')"
    whens = []
    for part, (start, end) in HOURS.items():
        cond = f"{hour} >= {start} and {hour} < {end}" if start < end else f"({hour} >= {start} or {hour} < {end})"
        whens.append(f"when {cond} then '{part}'")
    return "case " + " ".join(whens) + " end"


def funnel(conn, shop: str, start: datetime, end: datetime) -> Funnel:
    events = conn.execute(
        """
        select count(distinct device_id) filter (where type = 'IMPRESSION'),
               count(distinct device_id) filter (where type = 'SHOP_VIEW'),
               count(distinct device_id) filter (where type = 'CART_ADD'),
               count(distinct device_id) filter (where type = 'CHECKOUT_START')
        from activity.events
        where occurred_at >= %(start)s and occurred_at < %(end)s
          and ((type = 'IMPRESSION' and items @> jsonb_build_array(jsonb_build_object('shop', %(shop)s::text)))
               or (type in ('SHOP_VIEW', 'CART_ADD', 'CHECKOUT_START') and shop_id = %(shop)s::uuid))
        """,
        {"shop": shop, "start": start, "end": end},
    ).fetchone()
    orders = conn.execute(
        f"""select count(distinct customer_id), count(*) from ordering.orders
            where vendor_id = %s and placed_at >= %s and placed_at < %s and status in {COUNTED}""",
        (shop, start, end),
    ).fetchone()
    return Funnel(*events, *orders)


def dish_counts(conn, shop: str, start: datetime, end: datetime) -> dict[str, tuple[int, int, int]]:
    """Per dish: devices that opened it, devices that added it, portions sold."""
    rows = conn.execute(
        f"""
        with ev as (
            select dish_id, count(distinct device_id) filter (where type = 'DISH_VIEW') as viewed,
                   count(distinct device_id) filter (where type = 'CART_ADD') as added
            from activity.events
            where shop_id = %(shop)s and occurred_at >= %(start)s and occurred_at < %(end)s
              and type in ('DISH_VIEW', 'CART_ADD') and dish_id is not null
            group by dish_id),
        sold as (
            select i.menu_item_id as dish_id, sum(i.quantity) as sold
            from ordering.orders o join ordering.order_items i on i.order_id = o.id
            where o.vendor_id = %(shop)s and o.placed_at >= %(start)s and o.placed_at < %(end)s and o.status in {COUNTED}
            group by i.menu_item_id)
        select coalesce(ev.dish_id, sold.dish_id), coalesce(ev.viewed, 0), coalesce(ev.added, 0), coalesce(sold.sold, 0)
        from ev full join sold on sold.dish_id = ev.dish_id
        """,
        {"shop": shop, "start": start, "end": end},
    ).fetchall()
    return {str(d): (int(v), int(a), int(s)) for d, v, a, s in rows}


def dishes(conn, shop: str, current: tuple[datetime, datetime], previous: tuple[datetime, datetime]) -> list[DishTrend]:
    now = dish_counts(conn, shop, *current)
    before = dish_counts(conn, shop, *previous)
    ids = set(now) | set(before)
    if not ids:
        return []
    names = dict(
        conn.execute("select id::text, name from marketplace.menu_items where id = any(%s::uuid[])", (list(ids),)).fetchall()
    )
    result = [DishTrend(d, names.get(d, ""), *now.get(d, (0, 0, 0)), *before.get(d, (0, 0, 0))) for d in ids if d in names]
    result.sort(key=lambda t: (-(t.viewed + t.sold), -(t.previous_viewed + t.previous_sold), t.name))
    return result[:TOP_DISHES]


def daypart_counts(conn, shop: str, start: datetime, end: datetime) -> dict[str, tuple[int, int]]:
    views = conn.execute(
        f"""select {daypart_case("occurred_at")}, count(distinct device_id) from activity.events
            where shop_id = %s and type = 'SHOP_VIEW' and occurred_at >= %s and occurred_at < %s group by 1""",
        (shop, start, end),
    ).fetchall()
    orders = conn.execute(
        f"""select {daypart_case("placed_at")}, count(*) from ordering.orders
            where vendor_id = %s and placed_at >= %s and placed_at < %s and status in {COUNTED} group by 1""",
        (shop, start, end),
    ).fetchall()
    v, o = dict(views), dict(orders)
    return {p: (int(v.get(p, 0)), int(o.get(p, 0))) for p in HOURS}


def dayparts(conn, shop: str, current: tuple[datetime, datetime], previous: tuple[datetime, datetime]) -> list[Daypart]:
    now = daypart_counts(conn, shop, *current)
    before = daypart_counts(conn, shop, *previous)
    return [Daypart(p, *now[p], *before[p]) for p in HOURS]


def source_counts(conn, shop: str, start: datetime, end: datetime) -> dict[str, int]:
    rows = conn.execute(
        """select coalesce(surface, 'OTHER'), count(distinct device_id) from activity.events
           where shop_id = %s and type = 'SHOP_VIEW' and occurred_at >= %s and occurred_at < %s group by 1""",
        (shop, start, end),
    ).fetchall()
    return {s: int(n) for s, n in rows}


def sources(conn, shop: str, current: tuple[datetime, datetime], previous: tuple[datetime, datetime]) -> list[Source]:
    now = source_counts(conn, shop, *current)
    before = source_counts(conn, shop, *previous)
    found = [Source(s, now.get(s, 0), before.get(s, 0)) for s in SURFACES if now.get(s) or before.get(s)]
    return sorted(found, key=lambda s: (-s.viewed, -s.previous_viewed))


# searches made in a list centred within the shop's delivery radius (rounded positions, so about 100 m loose)
NEARBY = """
    e.lat is not null and v.lat is not null
    and 2 * 6371 * asin(sqrt(power(sin(radians(e.lat - v.lat) / 2), 2)
        + cos(radians(v.lat)) * cos(radians(e.lat)) * power(sin(radians(e.lng - v.lng) / 2), 2))) <= coalesce(v.delivery_radius_km, 3)
"""


def search_counts(conn, shop: str, start: datetime, end: datetime, min_searchers: int) -> dict[str, int]:
    rows = conn.execute(
        f"""
        select lower(trim(e.query)) as term, count(distinct e.device_id)
        from activity.events e join marketplace.vendors v on v.id = %s
        where e.type = 'SEARCH' and e.occurred_at >= %s and e.occurred_at < %s
          and char_length(trim(e.query)) >= 2 and {NEARBY}
        group by 1 having count(distinct e.device_id) >= %s
        """,
        (shop, start, end, min_searchers),
    ).fetchall()
    return {t: int(n) for t, n in rows}


def terms(conn, shop: str, current: tuple[datetime, datetime], previous: tuple[datetime, datetime]) -> list[Term]:
    now = search_counts(conn, shop, *current, MIN_SEARCHERS)
    if not now:
        return []
    top = sorted(now.items(), key=lambda kv: (-kv[1], kv[0]))[:TOP_TERMS]
    before = search_counts(conn, shop, *previous, 1)
    result = []
    for term, n in top:
        matching = conn.execute(
            """select count(*) from marketplace.menu_items
               where vendor_id = %s and archived_at is null and unaccent(lower(name)) like '%%' || unaccent(%s) || '%%'""",
            (shop, term.replace("%", "").replace("_", "")),
        ).fetchone()[0]
        # a term barely searched before still shows its previous count, but only when it reached the threshold now
        result.append(Term(term, n, before.get(term, 0), int(matching)))
    return result


def shop_trends(conn, shop: str, current: tuple[datetime, datetime], previous: tuple[datetime, datetime]) -> ShopTrends:
    return ShopTrends(
        current=funnel(conn, shop, *current),
        previous=funnel(conn, shop, *previous),
        dishes=dishes(conn, shop, current, previous),
        dayparts=dayparts(conn, shop, current, previous),
        sources=sources(conn, shop, current, previous),
        terms=terms(conn, shop, current, previous),
    )
