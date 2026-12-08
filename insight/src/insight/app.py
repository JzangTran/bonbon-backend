import hmac
import re
from contextlib import asynccontextmanager
from dataclasses import asdict
from datetime import UTC, datetime
from uuid import UUID

from fastapi import Depends, FastAPI, Header, HTTPException
from pydantic import BaseModel, Field

from insight import anomalies, data, db, ranking, trends
from insight.config import settings


@asynccontextmanager
async def lifespan(_: FastAPI):
    yield
    db.close()


def internal_only(x_internal_token: str = Header(default="")) -> None:
    """Every route but the health check needs core's shared token, even inside the private network."""
    expected = settings().internal_token
    if expected and not hmac.compare_digest(x_internal_token, expected):
        raise HTTPException(status_code=401, detail="internal token required")


app = FastAPI(title="bonbon insight", lifespan=lifespan, docs_url=None, redoc_url=None, openapi_url=None)
internal = Depends(internal_only)


@app.get("/health")
def health() -> dict:
    """Up when the database answers; Docker's healthcheck and core's client use it."""
    try:
        with db.connection() as conn:
            conn.execute("select 1").fetchone()
    except Exception as e:  # any failure means not ready
        raise HTTPException(status_code=503, detail="database unavailable") from e
    return {"status": "UP"}


@app.get("/activity/summary", dependencies=[internal])
def activity_summary(days: int = 7) -> dict:
    """How many events of each type arrived in the last days: a first look at what the apps send."""
    days = max(1, min(days, 180))
    with db.connection() as conn:
        rows = conn.execute(
            "select type, count(*) from activity.events where received_at > now() - make_interval(days => %s) group by type order by type",
            (days,),
        ).fetchall()
    return {"days": days, "events": {t: n for t, n in rows}}


class HomeRankRequest(BaseModel):
    customer_id: UUID = Field(alias="customerId")
    shop_ids: list[UUID] = Field(alias="shopIds", max_length=1000)
    at: datetime | None = None


class RankedShopView(BaseModel):
    id: str
    score: float
    dishes: list[str]


class HomeRankResponse(BaseModel):
    shops: list[RankedShopView]


@app.post("/rank/home", dependencies=[internal])
def rank_home(request: HomeRankRequest) -> HomeRankResponse:
    """
    Scores the shops of a customer's home page from what they did lately, what they usually pay at this time of day, the shops they
    order from at this hour and what everyone orders now. Core sorts by the score (keeping its own order among equals) and puts each
    shop's best fitting dishes first. A customer with no history gets the time-of-day popularity only.
    """
    now = (request.at or datetime.now(UTC)).astimezone(UTC)
    shop_ids = [str(s) for s in request.shop_ids]
    customer = str(request.customer_id)
    if not shop_ids:
        return HomeRankResponse(shops=[])
    with db.connection() as conn:
        signals = ranking.signals_from(
            now,
            data.recent_events(conn, customer, now),
            data.last_orders(conn, customer, now),
            data.usual_prices(conn, customer, now),
            data.shops_ordered_at_this_hour(conn, customer, now),
            data.popular_at_this_hour(conn, now),
        )
        dishes = data.orderable_dishes(conn, shop_ids)
    ranked = ranking.rank(shop_ids, dishes, signals)
    return HomeRankResponse(shops=[RankedShopView(id=r.id, score=r.score, dishes=r.dishes[:10]) for r in ranked])


class ShopTrendsRequest(BaseModel):
    shop_id: UUID = Field(alias="shopId")
    start: datetime = Field(alias="from")
    end: datetime = Field(alias="to")
    previous_start: datetime = Field(alias="previousFrom")
    previous_end: datetime = Field(alias="previousTo")


@app.post("/trends/shop", dependencies=[internal])
def shop_trends(request: ShopTrendsRequest) -> dict:
    """
    What the shop's customers did between from and to (end exclusive), next to the previous period core chose: people who saw,
    opened, added to cart and ordered; dishes; times of day; where the views came from; what people around the shop searched for.
    """
    if request.end <= request.start or request.previous_end <= request.previous_start:
        raise HTTPException(status_code=422, detail="empty period")
    with db.connection() as conn:
        found = trends.shop_trends(
            conn, str(request.shop_id), (request.start, request.end), (request.previous_start, request.previous_end)
        )
    return camel(asdict(found))


class AnomaliesRequest(BaseModel):
    at: datetime | None = None


@app.post("/anomalies", dependencies=[internal])
def find_anomalies(request: AnomaliesRequest) -> dict:
    """What left its usual range over the last full week (and shared accounts over 30 days), for the administrators to look at."""
    now = (request.at or datetime.now(UTC)).astimezone(UTC)
    with db.connection() as conn:
        found = anomalies.report(conn, now)
    return camel(asdict(found))


def camel(value):
    """snake_case keys to the camelCase core reads."""
    if isinstance(value, dict):
        return {re.sub(r"_([a-z])", lambda m: m.group(1).upper(), k): camel(v) for k, v in value.items()}
    if isinstance(value, list):
        return [camel(v) for v in value]
    return value
