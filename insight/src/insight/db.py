from contextlib import contextmanager

from psycopg_pool import ConnectionPool

from insight.config import settings

_pool: ConnectionPool | None = None


def pool() -> ConnectionPool:
    global _pool
    if _pool is None:
        _pool = ConnectionPool(settings().database_url, min_size=1, max_size=4, open=True, kwargs={"autocommit": True})
    return _pool


@contextmanager
def connection():
    with pool().connection() as conn:
        yield conn


def close() -> None:
    global _pool
    if _pool is not None:
        _pool.close()
        _pool = None
