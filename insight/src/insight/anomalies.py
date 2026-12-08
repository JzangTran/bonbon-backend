"""
Things an administrator may want to look at: numbers that left their usual range. Each finding says what moved, by how much and
against what, and nothing more: no verdict, no "fraud". The administrator opens the shop, account or order and decides.

- Platform, per day over the last full week: orders, share of failed orders, average order value, new customer accounts, devices
  using the app, share of searches with no result; each against the same weekday of the four weeks before (median, with the median
  absolute deviation as the spread, so one odd day in the baseline does not hide the next).
- Shops, last full week against the four before: orders far above or below their usual, a jump in failed orders, one customer
  making most of the orders.
- Accounts over the last 30 days: one app install or one delivery phone used by several customer accounts.
- Searches over the last full week that many people made and that found nothing.
"""

import statistics
from dataclasses import dataclass, field
from datetime import date, datetime, time, timedelta

from insight.ranking import VIETNAM

WEEKS = 4
# how far from the usual a day must be, in spreads, to be shown
THRESHOLD = 3.0
FAILED = "('REJECTED', 'CANCELLED', 'NOT_DELIVERED')"
PLACED = "('PLACED', 'CONFIRMED', 'PREPARING', 'OUT_FOR_DELIVERY', 'DELIVERED', 'REJECTED', 'CANCELLED', 'NOT_DELIVERED')"

# per metric: the smallest spread worth talking about, so a quiet platform (3 orders instead of 1) is not news
FLOORS = {
    "ORDERS": 3.0,
    "FAILED_SHARE": 0.05,
    "AVERAGE_ORDER_VALUE": 5000.0,
    "NEW_CUSTOMERS": 3.0,
    "ACTIVE_DEVICES": 5.0,
    "EMPTY_SEARCH_SHARE": 0.05,
}

SPIKE_MIN_ORDERS = 10
SPIKE_FACTOR = 3.0
DROP_MIN_WEEKLY = 10
DROP_FACTOR = 0.25
FAILED_MIN_ORDERS = 5
FAILED_MIN_SHARE = 0.3
ONE_CUSTOMER_MIN_ORDERS = 6
ONE_CUSTOMER_SHARE = 0.5
SHARED_MIN_ACCOUNTS = 3
SHARED_WINDOW = timedelta(days=30)
EMPTY_SEARCH_MIN_DEVICES = 3
LIMIT = 50


@dataclass
class Finding:
    kind: str
    subject_type: str  # PLATFORM, SHOP, DEVICE, PHONE, TERM
    subject_id: str | None = None
    subject_name: str | None = None
    metric: str | None = None
    day: date | None = None  # the day it is about; null for a week or 30 days
    value: float = 0  # what was seen
    expected: float | None = None  # the usual (median, or weekly average)
    count: int = 0  # how many orders, accounts or people it rests on
    accounts: list[str] = field(default_factory=list)


@dataclass
class Report:
    since: date  # first day looked at (Vietnam time)
    until: date  # last day looked at, inclusive
    findings: list[Finding] = field(default_factory=list)


def spread(values: list[float], floor: float) -> tuple[float, float]:
    """Median and a robust spread (1.4826 × MAD, never under the floor nor 15 % of the median)."""
    mid = statistics.median(values)
    mad = statistics.median(abs(v - mid) for v in values)
    return mid, max(1.4826 * mad, 0.15 * abs(mid), floor)


def unusual(value: float, baseline: list[float], floor: float) -> float | None:
    """The usual (median) when value is THRESHOLD spreads or more away from it, else None. Needs a full baseline."""
    if len(baseline) < WEEKS:
        return None
    mid, s = spread(baseline, floor)
    return mid if abs(value - mid) / s >= THRESHOLD else None


def platform_findings(series: dict[str, dict[date, float | None]], days: list[date]) -> list[Finding]:
    """series: per metric, the value of each day (None when there is too little to tell); days: the days to judge."""
    found = []
    for metric, by_day in series.items():
        for d in days:
            value = by_day.get(d)
            if value is None:
                continue
            baseline = [v for w in range(1, WEEKS + 1) if (v := by_day.get(d - timedelta(weeks=w))) is not None]
            usual = unusual(value, baseline, FLOORS[metric])
            if usual is not None:
                found.append(
                    Finding("PLATFORM_METRIC", "PLATFORM", metric=metric, day=d, value=round(value, 4), expected=round(usual, 4))
                )
    return found


@dataclass
class ShopWeek:
    id: str
    name: str
    approved: bool
    orders: int  # last week
    failed: int
    before_orders: int  # the four weeks before, together
    before_failed: int
    top_customer: str | None
    top_customer_orders: int


def shop_findings(shops: list[ShopWeek]) -> list[Finding]:
    found = []
    for s in shops:
        weekly = s.before_orders / WEEKS
        if s.orders >= SPIKE_MIN_ORDERS and s.orders >= SPIKE_FACTOR * max(weekly, 1):
            found.append(
                Finding(
                    "SHOP_ORDERS_SPIKE", "SHOP", s.id, s.name, "ORDERS", value=s.orders, expected=round(weekly, 1), count=s.orders
                )
            )
        elif s.approved and weekly >= DROP_MIN_WEEKLY and s.orders <= DROP_FACTOR * weekly:
            found.append(
                Finding(
                    "SHOP_ORDERS_DROP", "SHOP", s.id, s.name, "ORDERS", value=s.orders, expected=round(weekly, 1), count=s.orders
                )
            )
        if s.orders >= FAILED_MIN_ORDERS:
            share = s.failed / s.orders
            before = s.before_failed / s.before_orders if s.before_orders else 0.0
            if share >= FAILED_MIN_SHARE and share >= 2 * before + 0.1:
                found.append(
                    Finding(
                        "SHOP_FAILED_SHARE",
                        "SHOP",
                        s.id,
                        s.name,
                        "FAILED_SHARE",
                        value=round(share, 4),
                        expected=round(before, 4),
                        count=s.orders,
                    )
                )
        if s.top_customer and s.orders >= ONE_CUSTOMER_MIN_ORDERS and s.top_customer_orders / s.orders >= ONE_CUSTOMER_SHARE:
            found.append(
                Finding(
                    "SHOP_ONE_CUSTOMER",
                    "SHOP",
                    s.id,
                    s.name,
                    "ORDER_SHARE",
                    value=round(s.top_customer_orders / s.orders, 4),
                    count=s.orders,
                    accounts=[s.top_customer],
                )
            )
    return found


def mask_phone(phone: str) -> str:
    digits = "".join(c for c in phone if c.isdigit())
    return "•" * max(len(digits) - 3, 0) + digits[-3:]


# ---- reading -----------------------------------------------------------------------------------------------------------------


def day_bounds(first: date, last: date) -> tuple[datetime, datetime]:
    return datetime.combine(first, time(), VIETNAM), datetime.combine(last + timedelta(days=1), time(), VIETNAM)


def daily(conn, sql: str, start: datetime, end: datetime) -> list[tuple]:
    return conn.execute(sql, {"start": start, "end": end}).fetchall()


LOCAL_DAY = "(({col}) at time zone 'Asia/Ho_Chi_Minh')::date"


def platform_series(conn, first: date, last: date) -> dict[str, dict[date, float | None]]:
    start, end = day_bounds(first, last)
    day = LOCAL_DAY.format(col="placed_at")
    orders = daily(
        conn,
        f"""select {day}, count(*), count(*) filter (where status in {FAILED}), avg(grand_total)
            from ordering.orders where placed_at >= %(start)s and placed_at < %(end)s and status in {PLACED} group by 1""",
        start,
        end,
    )
    customers = daily(
        conn,
        f"""select {LOCAL_DAY.format(col="created_at")}, count(*) from identity.users
            where account_type = 'CUSTOMER' and created_at >= %(start)s and created_at < %(end)s group by 1""",
        start,
        end,
    )
    activity = daily(
        conn,
        f"""select {LOCAL_DAY.format(col="occurred_at")}, count(distinct device_id),
                   count(*) filter (where type = 'SEARCH'), count(*) filter (where type = 'SEARCH' and result_count = 0)
            from activity.events where occurred_at >= %(start)s and occurred_at < %(end)s group by 1""",
        start,
        end,
    )
    every = [first + timedelta(days=i) for i in range((last - first).days + 1)]
    o = {d: (n, f, avg) for d, n, f, avg in orders}
    c = dict(customers)
    a = {d: (dev, s, e) for d, dev, s, e in activity}
    # the app may not have been sending activity yet: no events at all on a day means unknown, not zero
    first_activity = min(a) if a else None
    series: dict[str, dict[date, float | None]] = {k: {} for k in FLOORS}
    for d in every:
        n, f, avg = o.get(d, (0, 0, None))
        series["ORDERS"][d] = float(n)
        series["FAILED_SHARE"][d] = f / n if n >= FAILED_MIN_ORDERS else None
        series["AVERAGE_ORDER_VALUE"][d] = float(avg) if n >= FAILED_MIN_ORDERS and avg is not None else None
        series["NEW_CUSTOMERS"][d] = float(c.get(d, 0))
        dev, s, e = a.get(d, (0, 0, 0))
        known = first_activity is not None and d >= first_activity
        series["ACTIVE_DEVICES"][d] = float(dev) if known else None
        series["EMPTY_SEARCH_SHARE"][d] = e / s if known and s >= 10 else None
    return series


def shop_weeks(conn, first: date, last: date) -> list[ShopWeek]:
    start, end = day_bounds(first, last)
    before = start - timedelta(weeks=WEEKS)
    rows = conn.execute(
        f"""
        with o as (
            select vendor_id, customer_id, status, placed_at >= %(start)s as recent
            from ordering.orders where placed_at >= %(before)s and placed_at < %(end)s and status in {PLACED}),
        top as (
            select distinct on (vendor_id) vendor_id, customer_id, count(*) as n
            from o where recent group by vendor_id, customer_id order by vendor_id, count(*) desc)
        select v.id::text, coalesce(v.name, ''), v.status = 'APPROVED' and v.accepting_orders,
               count(*) filter (where o.recent), count(*) filter (where o.recent and o.status in {FAILED}),
               count(*) filter (where not o.recent), count(*) filter (where not o.recent and o.status in {FAILED}),
               top.customer_id::text, coalesce(top.n, 0)
        from o join marketplace.vendors v on v.id = o.vendor_id left join top on top.vendor_id = o.vendor_id
        group by v.id, v.name, v.status, v.accepting_orders, top.customer_id, top.n
        """,
        {"start": start, "end": end, "before": before},
    ).fetchall()
    return [ShopWeek(*r) for r in rows]


def shared_devices(conn, now: datetime) -> list[Finding]:
    rows = conn.execute(
        """select device_id::text, array_agg(distinct customer_id::text) from activity.events
           where customer_id is not null and occurred_at >= %s group by device_id
           having count(distinct customer_id) >= %s order by count(distinct customer_id) desc limit %s""",
        (now - SHARED_WINDOW, SHARED_MIN_ACCOUNTS, LIMIT),
    ).fetchall()
    return [
        Finding("SHARED_DEVICE", "DEVICE", d, None, "ACCOUNTS", value=len(a), count=len(a), accounts=sorted(a)) for d, a in rows
    ]


def shared_phones(conn, now: datetime) -> list[Finding]:
    rows = conn.execute(
        f"""select regexp_replace(delivery_phone, '\\D', '', 'g') as phone, array_agg(distinct customer_id::text),
                   count(*) filter (where voucher_id is not null)
            from ordering.orders where placed_at >= %s and status in {PLACED} group by 1
            having count(distinct customer_id) >= %s order by count(distinct customer_id) desc limit %s""",
        (now - SHARED_WINDOW, SHARED_MIN_ACCOUNTS, LIMIT),
    ).fetchall()
    # the phone itself stays masked: the accounts are what the administrator opens
    return [
        Finding("SHARED_PHONE", "PHONE", None, mask_phone(p), "ACCOUNTS", value=len(a), count=int(vouchers), accounts=sorted(a))
        for p, a, vouchers in rows
    ]


def empty_searches(conn, first: date, last: date) -> list[Finding]:
    start, end = day_bounds(first, last)
    rows = conn.execute(
        """select lower(trim(query)), count(distinct device_id) from activity.events
           where type = 'SEARCH' and result_count = 0 and occurred_at >= %s and occurred_at < %s and char_length(trim(query)) >= 2
           group by 1 having count(distinct device_id) >= %s order by 2 desc, 1 limit 20""",
        (start, end, EMPTY_SEARCH_MIN_DEVICES),
    ).fetchall()
    return [Finding("SEARCH_NO_RESULT", "TERM", None, t, "SEARCHERS", value=n, count=n) for t, n in rows]


def report(conn, now: datetime) -> Report:
    """The last full week (yesterday and the six days before, Vietnam time)."""
    last = now.astimezone(VIETNAM).date() - timedelta(days=1)
    first = last - timedelta(days=6)
    series = platform_series(conn, first - timedelta(weeks=WEEKS), last)
    days = [first + timedelta(days=i) for i in range(7)]
    findings = (
        platform_findings(series, days)
        + shop_findings(shop_weeks(conn, first, last))[:LIMIT]
        + shared_devices(conn, now)
        + shared_phones(conn, now)
        + empty_searches(conn, first, last)
    )
    return Report(first, last, findings)
