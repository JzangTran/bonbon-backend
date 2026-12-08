from datetime import date, timedelta

from insight.anomalies import ShopWeek, mask_phone, platform_findings, shop_findings, unusual


def test_a_day_far_from_its_usual_weekday_is_shown_and_a_normal_one_is_not():
    day = date(2026, 12, 7)
    orders = {day - timedelta(weeks=w): v for w, v in [(1, 40.0), (2, 42.0), (3, 38.0), (4, 41.0)]}
    found = platform_findings({"ORDERS": {**orders, day: 90.0}}, [day])
    assert [(f.metric, f.value, f.expected) for f in found] == [("ORDERS", 90.0, 40.5)]
    assert platform_findings({"ORDERS": {**orders, day: 44.0}}, [day]) == []


def test_one_odd_day_in_the_baseline_does_not_hide_the_next():
    assert unusual(100.0, [40.0, 41.0, 39.0, 200.0], 3.0) == 40.5


def test_small_numbers_are_not_news_and_a_short_baseline_says_nothing():
    assert unusual(4.0, [1.0, 1.0, 1.0, 1.0], 3.0) is None
    assert unusual(100.0, [1.0, 1.0], 3.0) is None


def test_unknown_days_are_skipped():
    day = date(2026, 12, 7)
    series = {"FAILED_SHARE": {day: None, **{day - timedelta(weeks=w): 0.05 for w in range(1, 5)}}}
    assert platform_findings(series, [day]) == []


def shop(**kw):
    base = {
        "id": "s",
        "name": "Quán",
        "approved": True,
        "orders": 0,
        "failed": 0,
        "before_orders": 0,
        "before_failed": 0,
        "top_customer": None,
        "top_customer_orders": 0,
    }
    return ShopWeek(**{**base, **kw})


def test_shop_spikes_drops_failures_and_one_customer():
    kinds = lambda s: [f.kind for f in shop_findings([s])]
    assert kinds(shop(orders=30, before_orders=40)) == ["SHOP_ORDERS_SPIKE"]
    assert kinds(shop(orders=2, before_orders=60)) == ["SHOP_ORDERS_DROP"]
    assert kinds(shop(orders=2, before_orders=60, approved=False)) == []
    assert kinds(shop(orders=10, failed=5, before_orders=40, before_failed=2)) == ["SHOP_FAILED_SHARE"]
    assert kinds(shop(orders=8, top_customer="c", top_customer_orders=5, before_orders=32)) == ["SHOP_ONE_CUSTOMER"]
    assert kinds(shop(orders=12, failed=1, before_orders=40, before_failed=1, top_customer="c", top_customer_orders=3)) == []


def test_phones_keep_only_their_last_digits():
    assert mask_phone("0912 345 678") == "•••••••678"
