import hmac
from contextlib import asynccontextmanager

from fastapi import Depends, FastAPI, Header, HTTPException

from insight import db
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
