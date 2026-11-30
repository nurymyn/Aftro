"""Shared PostgreSQL connection pool for the Aftro API."""

import os
from collections.abc import Iterator
from contextlib import contextmanager
from threading import Lock

import psycopg
from fastapi import HTTPException
from psycopg.rows import dict_row
from psycopg_pool import ConnectionPool, PoolTimeout

_lock = Lock()
_pool: ConnectionPool | None = None


def _setting(name: str, default: int) -> int:
    try:
        return max(1, int(os.getenv(name, default)))
    except ValueError:
        return default


def _shared_pool(url: str) -> ConnectionPool:
    global _pool
    with _lock:
        if _pool is None or _pool.conninfo != url:
            if _pool is not None:
                _pool.close()
            # Connections open in the background, so the API starts while PostgreSQL is still starting.
            _pool = ConnectionPool(
                url,
                min_size=1,
                max_size=_setting("AFTRO_DB_POOL_SIZE", 10),
                timeout=3,
                kwargs={"row_factory": dict_row, "connect_timeout": 3},
                check=ConnectionPool.check_connection,
                name="aftro",
                open=False,
            )
            _pool.open(wait=False)
        return _pool


def close_pool() -> None:
    global _pool
    with _lock:
        if _pool is not None:
            _pool.close()
            _pool = None


@contextmanager
def database(
    unavailable: str = "accounts_unavailable", unconfigured: str | None = None
) -> Iterator[psycopg.Connection]:
    """Borrow a pooled connection; the transaction commits on success and rolls back on error."""
    url = os.getenv("DATABASE_URL")
    if not url:
        raise HTTPException(503, unconfigured or unavailable)
    try:
        with _shared_pool(url).connection() as connection:
            yield connection
    except (PoolTimeout, psycopg.OperationalError, psycopg.errors.UndefinedTable) as error:
        raise HTTPException(503, unavailable) from error
