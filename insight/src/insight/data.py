"""What the home-page ranking reads from the shared database (read only): the customer's recent activity and orders, what everyone
orders at this time of day, and the dishes of the shops on the list."""

from datetime import datetime, timedelta

from insight.ranking import VIETNAM, Dish, Event, daypart

RECENT = timedelta(days=3)
HISTORY = timedelta(days=180)
POPULAR_WINDOW = timedelta(days=30)
# a customer with fewer orders than this at the time of day is judged by all their orders
MIN_DAYPART_ORDERS = 3
COUNTED = "('PLACED', 'CONFIRMED', 'PREPARING', 'OUT_FOR_DELIVERY', 'DELIVERED')"

# the hours of each part of the day, in Vietnam time (ranking.daypart)
HOURS = {
    "MORNING": (5, 10),
    "LUNCH": (10, 14),
    "AFTERNOON": (14, 17),
    "EVENING": (17, 21),
    "NIGHT": (21, 5),
}


def hour_filter(column: str, part: str) -> str:
    start, end = HOURS[part]
    hour = f"extract(hour from {column} at time zone 'Asia/Ho_Chi_Minh')"
    return f"({hour} >= {start} and {hour} < {end})" if start < end else f"({hour} >= {start} or {hour} < {end})"


def recent_events(conn, customer_id: str, now: datetime) -> list[Event]:
    rows = conn.execute(
        """
        select e.type, e.occurred_at, e.shop_id, e.query,
               case when di.id is not null then array[di.category_id::text]
                    else coalesce(array_agg(distinct l.category_id::text) filter (where l.category_id is not null), '{}') end,
               case when di.id is not null then array_remove(array[dc.parent_id::text], null)
                    else coalesce(array_agg(distinct lc.parent_id::text) filter (where lc.parent_id is not null), '{}') end
        from activity.events e
        left join marketplace.menu_items di on di.id = e.dish_id
        left join marketplace.categories dc on dc.id = di.category_id
        left join marketplace.display_category_leaves l on e.type = 'CATEGORY_OPEN' and l.display_category_id = e.category_id
        left join marketplace.categories lc on lc.id = l.category_id
        where e.customer_id = %s and e.occurred_at > %s
          and e.type in ('SEARCH', 'CATEGORY_OPEN', 'SHOP_VIEW', 'DISH_VIEW', 'CART_ADD')
        group by e.id, di.id, di.category_id, dc.parent_id
        """,
        (customer_id, now - RECENT),
    ).fetchall()
    return [
        Event(type=t, at=at, shop_id=str(shop) if shop else None, query=q, categories=tuple(cats), parents=tuple(parents))
        for t, at, shop, q, cats, parents in rows
    ]


def last_orders(conn, customer_id: str, now: datetime) -> dict[str, datetime]:
    rows = conn.execute(
        f"select vendor_id, max(placed_at) from ordering.orders where customer_id = %s and placed_at > %s and status in {COUNTED} group by vendor_id",
        (customer_id, now - RECENT),
    ).fetchall()
    return {str(v): at for v, at in rows}


def usual_prices(conn, customer_id: str, now: datetime) -> list[int]:
    """What the customer paid per dish at this time of day over the last months, or at any time when they rarely order at this hour."""
    part = daypart(now)
    query = f"""
        select i.unit_price from ordering.orders o join ordering.order_items i on i.order_id = o.id
        where o.customer_id = %s and o.placed_at > %s and o.status in {COUNTED} {{hours}}
        order by o.placed_at desc limit 200"""
    in_part = conn.execute(query.format(hours="and " + hour_filter("o.placed_at", part)), (customer_id, now - HISTORY)).fetchall()
    orders_in_part = conn.execute(
        f"select count(*) from ordering.orders o where o.customer_id = %s and o.placed_at > %s and o.status in {COUNTED} and {hour_filter('o.placed_at', part)}",
        (customer_id, now - HISTORY),
    ).fetchone()[0]
    if orders_in_part >= MIN_DAYPART_ORDERS:
        return [p for (p,) in in_part]
    return [p for (p,) in conn.execute(query.format(hours=""), (customer_id, now - HISTORY)).fetchall()]


def shops_ordered_at_this_hour(conn, customer_id: str, now: datetime) -> dict[str, int]:
    rows = conn.execute(
        f"""select vendor_id, count(*) from ordering.orders o
            where o.customer_id = %s and o.placed_at > %s and o.status in {COUNTED} and {hour_filter("o.placed_at", daypart(now))}
            group by vendor_id""",
        (customer_id, now - HISTORY),
    ).fetchall()
    return {str(v): n for v, n in rows}


def popular_at_this_hour(conn, now: datetime) -> dict[str, int]:
    rows = conn.execute(
        f"""select i.category_id, count(*) from ordering.orders o join ordering.order_items i on i.order_id = o.id
            where o.placed_at > %s and o.status in {COUNTED} and {hour_filter("o.placed_at", daypart(now))}
            group by i.category_id""",
        (now - POPULAR_WINDOW,),
    ).fetchall()
    return {str(c): n for c, n in rows}


def orderable_dishes(conn, shop_ids: list[str]) -> list[Dish]:
    """The dishes a customer could order now in these shops (the same rule as the home page)."""
    rows = conn.execute(
        """
        select i.id, i.vendor_id, i.category_id, c.parent_id, i.name, i.price
        from marketplace.menu_items i join marketplace.categories c on c.id = i.category_id
        where i.vendor_id = any(%s::uuid[]) and i.archived_at is null and i.status = 'AVAILABLE'
          and (i.stock_quantity is null or i.stock_quantity > 0) and not i.category_restricted
        """,
        (shop_ids,),
    ).fetchall()
    return [Dish(str(i), str(v), str(c), str(p) if p else None, name, price) for i, v, c, p, name, price in rows]


def local_now() -> datetime:
    return datetime.now(VIETNAM)
