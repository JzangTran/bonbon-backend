from datetime import UTC, datetime, timedelta

from insight.ranking import Dish, Event, Signals, daypart, fold, rank, signals_from

NOON = datetime(2026, 12, 8, 5, 30, tzinfo=UTC)  # 12:30 in Vietnam
BUN, PHO, COM, NOODLE_SOUP, RICE = "bun", "pho", "com", "noodle-soup", "rice"


def dish(id, shop, category, price, name=None):
    parent = NOODLE_SOUP if category in (BUN, PHO) else RICE
    return Dish(id, shop, category, parent, name or id, price)


def ids(ranked):
    return [r.id for r in sorted(ranked, key=lambda r: -r.score)]


def test_dayparts_follow_vietnam_time():
    assert daypart(NOON) == "LUNCH"
    assert daypart(datetime(2026, 12, 8, 0, 0, tzinfo=UTC)) == "MORNING"  # 07:00
    assert daypart(datetime(2026, 12, 8, 16, 0, tzinfo=UTC)) == "NIGHT"  # 23:00


def test_fold_drops_vietnamese_marks():
    assert fold("Bún Bò Huế") == "bun bo hue"
    assert fold("Đậu hũ") == "dau hu"


def test_bun_looked_at_elsewhere_lifts_other_bun_shops_and_lowers_the_ones_seen():
    """Two bún shops opened and left without ordering: a third bún shop now comes first, the two seen ones after it, rice last."""
    events = [
        Event("DISH_VIEW", NOON - timedelta(minutes=20), "seen-1", (BUN,), (NOODLE_SOUP,)),
        Event("SHOP_VIEW", NOON - timedelta(minutes=20), "seen-1"),
        Event("DISH_VIEW", NOON - timedelta(minutes=10), "seen-2", (BUN,), (NOODLE_SOUP,)),
        Event("SHOP_VIEW", NOON - timedelta(minutes=10), "seen-2"),
    ]
    signals = signals_from(NOON, events, {}, [], {}, {})
    dishes = [
        dish("rice-1", "rice-shop", COM, 40000),
        dish("bun-a", "seen-1", BUN, 40000),
        dish("bun-b", "seen-2", BUN, 40000),
        dish("bun-c", "new-bun", BUN, 40000),
        dish("pho-c", "pho-shop", PHO, 40000),
    ]
    order = ids(rank(["rice-shop", "seen-1", "seen-2", "new-bun", "pho-shop"], dishes, signals))
    assert order[0] == "new-bun"
    assert order.index("pho-shop") < order.index("rice-shop")  # a sibling of bún beats rice
    assert order[-1] == "rice-shop"


def test_a_shop_viewed_then_ordered_from_is_not_held_against():
    events = [Event("SHOP_VIEW", NOON - timedelta(hours=1), "liked")]
    signals = signals_from(NOON, events, {"liked": NOON - timedelta(minutes=30)}, [], {}, {})
    assert signals.seen == {}


def test_dishes_near_the_usual_lunch_price_come_first_and_lead_their_shop():
    signals = signals_from(NOON, [], {}, [38000, 40000, 42000], {}, {})
    assert signals.price_target == 40000
    dishes = [dish("cheap", "a", COM, 15000), dish("usual", "a", COM, 40000), dish("dear", "b", COM, 120000)]
    ranked = {r.id: r for r in rank(["a", "b"], dishes, signals)}
    assert ranked["a"].dishes[0] == "usual"
    assert ranked["a"].score > ranked["b"].score
    assert "dear" not in ranked["b"].dishes  # nothing fits: no reason to move it


def test_searches_match_dish_names_without_marks():
    events = [Event("SEARCH", NOON - timedelta(minutes=5), query="bun bo")]
    signals = signals_from(NOON, events, {}, [], {}, {})
    dishes = [dish("x", "a", COM, 30000, "Cơm tấm"), dish("y", "b", BUN, 30000, "Bún bò Huế")]
    assert ids(rank(["a", "b"], dishes, signals))[0] == "b"


def test_old_interest_fades():
    fresh = signals_from(NOON, [Event("CART_ADD", NOON, "s", (BUN,), ())], {}, [], {}, {})
    old = signals_from(
        NOON,
        [Event("CART_ADD", NOON - timedelta(hours=60), "s", (BUN,), ()), Event("CART_ADD", NOON, "s", (COM,), ())],
        {},
        [],
        {},
        {},
    )
    assert fresh.category[BUN] == 1.0
    assert old.category[BUN] < 0.01


def test_without_history_only_what_everyone_orders_now_counts():
    signals = signals_from(NOON, [], {}, [], {}, {COM: 30, BUN: 10})
    dishes = [dish("b", "bun-shop", BUN, 40000), dish("c", "rice-shop", COM, 40000)]
    assert ids(rank(["bun-shop", "rice-shop"], dishes, signals)) == ["rice-shop", "bun-shop"]


def test_a_shop_ordered_from_at_this_hour_is_lifted():
    signals = Signals(reorder={"usual": 1.0})
    ranked = {r.id: r.score for r in rank(["usual", "other"], [], signals)}
    assert ranked["usual"] > ranked["other"] == 0
