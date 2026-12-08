"""Orders the home page for one customer: pure scoring, no database (data.py loads what it needs).

The idea, in the owner's words: someone who just looked at several bún shops without ordering still wants bún, so bún from the
other shops goes up and the shops already looked at go down; someone who orders around 40.000 đ at lunch sees dishes at that
price first at lunch. Every signal is a number between 0 and 1 times a fixed weight, so a score can be explained.
"""

import unicodedata
from dataclasses import dataclass, field
from datetime import datetime, timedelta
from zoneinfo import ZoneInfo

VIETNAM = ZoneInfo("Asia/Ho_Chi_Minh")

# Weights of the dish score.
W_CATEGORY = 1.0  # the customer recently looked at, searched or added dishes of this category
W_PARENT = 0.4  # ... or of a sibling category (same parent: "bún" and "phở" are both noodle soups)
W_SEARCH = 0.8  # the dish name matches what they searched for lately
W_PRICE = 0.5  # the price is near what they usually pay at this time of day
W_POPULAR = 0.3  # the category is what people order most at this time of day, on the whole platform
# Weights of the shop score.
W_SECOND_DISHES = 0.25  # the 2nd and 3rd best dishes count a little: a shop with several fitting dishes beats one lucky match
W_REORDER = 0.6  # they ordered from this shop at this time of day before
W_SEEN = 0.5  # they opened this shop lately and did not order: they did not like what they saw

INTEREST_HALF_LIFE = timedelta(hours=6)
SEEN_HALF_LIFE = timedelta(hours=12)
EVENT_WEIGHT = {"CART_ADD": 1.0, "SEARCH": 1.0, "CATEGORY_OPEN": 0.8, "DISH_VIEW": 0.6}
PRICE_TOLERANCE = 0.5  # a dish half again as dear (or half as cheap) as usual no longer fits at all


def daypart(at: datetime) -> str:
    """The part of the day in Vietnam: people eat differently at breakfast, lunch, afternoon, dinner and late at night."""
    hour = at.astimezone(VIETNAM).hour
    if 5 <= hour < 10:
        return "MORNING"
    if 10 <= hour < 14:
        return "LUNCH"
    if 14 <= hour < 17:
        return "AFTERNOON"
    if 17 <= hour < 21:
        return "EVENING"
    return "NIGHT"


def fold(text: str) -> str:
    """Lower case without Vietnamese marks, so "bun bo" finds "Bún bò"."""
    text = unicodedata.normalize("NFD", text.lower().replace("đ", "d"))
    return "".join(c for c in text if unicodedata.category(c) != "Mn")


def decay(age: timedelta, half_life: timedelta) -> float:
    return 0.5 ** (max(age.total_seconds(), 0) / half_life.total_seconds())


@dataclass(frozen=True)
class Dish:
    id: str
    shop_id: str
    category_id: str
    parent_category_id: str | None
    name: str
    price: int


@dataclass(frozen=True)
class Event:
    """One recent activity of the customer, already resolved to categories (a dish's leaf, or a display category's leaves)."""

    type: str
    at: datetime
    shop_id: str | None = None
    categories: tuple[str, ...] = ()
    parents: tuple[str, ...] = ()
    query: str | None = None


@dataclass
class Signals:
    """What is known about the customer and the moment, each map scaled to at most 1."""

    category: dict[str, float] = field(default_factory=dict)
    parent: dict[str, float] = field(default_factory=dict)
    terms: dict[str, float] = field(default_factory=dict)
    seen: dict[str, float] = field(default_factory=dict)
    reorder: dict[str, float] = field(default_factory=dict)
    popular: dict[str, float] = field(default_factory=dict)
    price_target: int | None = None


def scaled(values: dict[str, float]) -> dict[str, float]:
    top = max(values.values(), default=0)
    return {k: v / top for k, v in values.items() if v > 0} if top > 0 else {}


def signals_from(
    now: datetime,
    events: list[Event],
    ordered_after: dict[str, datetime],
    usual_prices: list[int],
    daypart_shop_orders: dict[str, int],
    daypart_category_orders: dict[str, int],
) -> Signals:
    """
    Turns raw history into signals. {@code ordered_after}: the last time the customer ordered from each shop, so a shop viewed and
    then ordered from is not held against it. {@code usual_prices}: what they paid per dish at this time of day (or any time when
    they rarely order at this hour).
    """
    category: dict[str, float] = {}
    parent: dict[str, float] = {}
    terms: dict[str, float] = {}
    seen: dict[str, float] = {}
    for e in events:
        w = decay(now - e.at, INTEREST_HALF_LIFE)
        weight = EVENT_WEIGHT.get(e.type, 0) * w
        for c in e.categories:
            category[c] = category.get(c, 0) + weight
        for p in e.parents:
            if p:
                parent[p] = parent.get(p, 0) + weight
        if e.type == "SEARCH" and e.query:
            for token in fold(e.query).split():
                if len(token) >= 2:
                    terms[token] = terms.get(token, 0) + weight
        if e.type == "SHOP_VIEW" and e.shop_id:
            ordered = ordered_after.get(e.shop_id)
            if ordered is None or ordered < e.at:
                seen[e.shop_id] = max(seen.get(e.shop_id, 0), decay(now - e.at, SEEN_HALF_LIFE))
    price_target = int(sorted(usual_prices)[len(usual_prices) // 2]) if usual_prices else None
    return Signals(
        category=scaled(category),
        parent=scaled(parent),
        terms=scaled(terms),
        seen=seen,
        reorder={s: min(1.0, n / 3) for s, n in daypart_shop_orders.items()},
        popular=scaled({k: float(v) for k, v in daypart_category_orders.items()}),
        price_target=price_target,
    )


def dish_score(dish: Dish, s: Signals) -> float:
    score = W_CATEGORY * s.category.get(dish.category_id, 0)
    if dish.parent_category_id:
        score += W_PARENT * s.parent.get(dish.parent_category_id, 0)
    if s.terms:
        name = fold(dish.name)
        score += W_SEARCH * max((w for t, w in s.terms.items() if t in name), default=0)
    if s.price_target and dish.price > 0:
        miss = abs(dish.price - s.price_target) / s.price_target
        score += W_PRICE * max(0.0, 1 - miss / PRICE_TOLERANCE)
    score += W_POPULAR * s.popular.get(dish.category_id, 0)
    return score


@dataclass(frozen=True)
class RankedShop:
    id: str
    score: float
    dishes: list[str]  # its dishes, best fitting first (only those with a score)


def rank(shop_ids: list[str], dishes: list[Dish], s: Signals) -> list[RankedShop]:
    """
    Scores every shop of the list; the caller keeps its own order among equal scores (nearest first). Shops without dishes
    here still get their reorder and seen parts.
    """
    by_shop: dict[str, list[tuple[float, Dish]]] = {sid: [] for sid in shop_ids}
    for d in dishes:
        if d.shop_id in by_shop:
            by_shop[d.shop_id].append((dish_score(d, s), d))
    ranked = []
    for sid in shop_ids:
        scored = sorted(by_shop[sid], key=lambda x: -x[0])
        best = [x[0] for x in scored[:3]]
        score = (best[0] if best else 0) + W_SECOND_DISHES * sum(best[1:])
        score += W_REORDER * s.reorder.get(sid, 0) - W_SEEN * s.seen.get(sid, 0)
        ranked.append(RankedShop(sid, round(score, 4), [d.id for sc, d in scored if sc > 0]))
    return ranked
