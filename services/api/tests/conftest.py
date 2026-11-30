"""Run the API against a disposable PostgreSQL database.

The tests use the standard libpq settings (PGHOST, PGPORT, PGUSER, PGPASSWORD) with the
same defaults as scripts/start-local.py: 127.0.0.1 and the postgres role.
The role needs permission to create databases.
"""

import os
import sys
from pathlib import Path
from uuid import uuid4

import psycopg
import pytest
from psycopg import sql
from psycopg.conninfo import make_conninfo

ROOT = Path(__file__).resolve().parents[3]
sys.path[:0] = [str(ROOT / "services" / "api"), str(ROOT / "scripts")]

from local_database import prepare_database  # noqa: E402

SERVER = {"host": os.getenv("PGHOST", "127.0.0.1"), "user": os.getenv("PGUSER", "postgres")}


@pytest.fixture(scope="session")
def database_url():
    name = f"aftro_test_{uuid4().hex[:12]}"
    try:
        admin = psycopg.connect(**SERVER, dbname="postgres", autocommit=True, connect_timeout=4)
    except psycopg.OperationalError as error:
        pytest.exit(f"PostgreSQL is required for the API tests: {error}", returncode=2)
    with admin:
        admin.execute(sql.SQL("CREATE DATABASE {}").format(sql.Identifier(name)))
    dsn = make_conninfo(**SERVER, dbname=name)
    prepare_database(dsn)
    previous = os.environ.get("DATABASE_URL")
    os.environ["DATABASE_URL"] = dsn
    yield dsn

    from db import close_pool

    close_pool()
    if previous is None:
        os.environ.pop("DATABASE_URL", None)
    else:
        os.environ["DATABASE_URL"] = previous
    with psycopg.connect(**SERVER, dbname="postgres", autocommit=True) as admin:
        admin.execute(sql.SQL("DROP DATABASE IF EXISTS {} WITH (FORCE)").format(sql.Identifier(name)))


@pytest.fixture
def client(database_url):
    from fastapi.testclient import TestClient

    from main import app

    # A separate client address per test keeps the per-address rate limits independent.
    with TestClient(app, client=(f"198.51.100.{uuid4().int % 250 + 1}", 50000)) as test_client:
        yield test_client
