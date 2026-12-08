from contextlib import contextmanager

import pytest
from fastapi.testclient import TestClient

from insight import app as app_module
from insight.config import settings


class FakeCursor:
    def __init__(self, rows):
        self.rows = rows

    def fetchone(self):
        return self.rows[0] if self.rows else None

    def fetchall(self):
        return self.rows


class FakeConnection:
    def __init__(self, rows=None, fail=False):
        self.rows = rows or [(1,)]
        self.fail = fail
        self.queries = []

    def execute(self, sql, params=None):
        if self.fail:
            raise RuntimeError("down")
        self.queries.append((sql, params))
        return FakeCursor(self.rows)


@pytest.fixture
def fake_db(monkeypatch):
    conn = FakeConnection()

    @contextmanager
    def connection():
        yield conn

    monkeypatch.setattr(app_module.db, "connection", connection)
    return conn


@pytest.fixture
def client(monkeypatch):
    monkeypatch.setenv("INSIGHT_INTERNAL_TOKEN", "secret")
    settings.cache_clear()
    yield TestClient(app_module.app)
    settings.cache_clear()


def test_health_is_up_when_the_database_answers(client, fake_db):
    assert client.get("/health").json() == {"status": "UP"}


def test_health_is_503_when_the_database_is_down(client, fake_db):
    fake_db.fail = True
    assert client.get("/health").status_code == 503


def test_internal_routes_need_cores_token(client, fake_db):
    assert client.get("/activity/summary").status_code == 401
    assert client.get("/activity/summary", headers={"X-Internal-Token": "wrong"}).status_code == 401


def test_summary_counts_events_by_type_and_clamps_the_window(client, fake_db):
    fake_db.rows = [("APP_OPEN", 3), ("SEARCH", 2)]
    response = client.get("/activity/summary?days=999", headers={"X-Internal-Token": "secret"})
    assert response.json() == {"days": 180, "events": {"APP_OPEN": 3, "SEARCH": 2}}
    assert fake_db.queries[-1][1] == (180,)
