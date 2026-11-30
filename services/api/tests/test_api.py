from uuid import uuid4

import psycopg
from fastapi.testclient import TestClient

PASSWORD = "a longer test password"
MOBILE = {"X-Aftro-Client": "mobile"}
ROOM = {"width": 3.2, "length": 4.1, "height": 2.7, "source": "camera", "finish": "light"}


def new_email() -> str:
    return f"{uuid4().hex}@example.test"


def register(client: TestClient, identifier: str | None = None, headers: dict | None = None):
    response = client.post(
        "/api/v1/auth/register",
        json={"identifier": identifier or new_email(), "password": PASSWORD},
        headers=headers,
    )
    assert response.status_code == 201, response.text
    return response


def test_health_endpoints(client):
    assert client.get("/health/live").json() == {"status": "ok"}
    assert client.get("/health/ready").json() == {"status": "ok"}


def test_readiness_without_database_configuration(client, monkeypatch):
    monkeypatch.delenv("DATABASE_URL")
    response = client.get("/health/ready")
    assert response.status_code == 503
    assert response.json() == {"detail": "database_unavailable"}


def test_unreachable_database_returns_503(client, monkeypatch):
    monkeypatch.setenv("DATABASE_URL", "host=127.0.0.1 port=1 dbname=missing connect_timeout=1")
    response = client.get("/api/v1/apartments/demo-apartment")
    assert response.status_code == 503
    assert response.json() == {"detail": "Catalog database is unavailable"}


def test_catalog(client):
    apartment = client.get("/api/v1/apartments/demo-apartment").json()
    assert apartment["width_m"] == 4.5
    assert {item["slug"] for item in apartment["finishes"]} == {"light", "warm"}
    assert client.get("/api/v1/apartments/missing").status_code == 404


def test_security_headers(client):
    headers = client.get("/health/live").headers
    assert headers["X-Content-Type-Options"] == "nosniff"
    assert headers["X-Frame-Options"] == "DENY"
    assert "Strict-Transport-Security" not in headers


def test_browser_session_lifecycle(client):
    email = new_email()
    response = register(client, email.upper())
    assert response.json() == {"identifier": email, "kind": "email"}
    cookie = response.headers["set-cookie"]
    assert "HttpOnly" in cookie and "SameSite=lax" in cookie and "access_token" not in response.text
    assert client.get("/api/v1/auth/me").json()["identifier"] == email

    assert client.post("/api/v1/auth/logout", json={}).status_code == 204
    assert client.get("/api/v1/auth/me").status_code == 401

    wrong = client.post("/api/v1/auth/login", json={"identifier": email, "password": "not the password"})
    assert wrong.status_code == 401
    assert client.post("/api/v1/auth/login", json={"identifier": email, "password": PASSWORD}).status_code == 200


def test_mobile_bearer_session(client):
    response = register(client, headers=MOBILE)
    assert "set-cookie" not in response.headers
    token = response.json()["access_token"]
    bearer = {"Authorization": f"Bearer {token}"}
    assert client.get("/api/v1/auth/me", headers=bearer).status_code == 200
    assert client.get("/api/v1/auth/me", headers={"Authorization": "Bearer " + "x" * 43}).status_code == 401
    assert client.get("/api/v1/auth/me", headers={"Authorization": f"Basic {token}"}).status_code == 401


def test_requests_must_be_json(client):
    response = client.post("/api/v1/auth/login", data={"identifier": new_email(), "password": PASSWORD})
    assert response.status_code == 415


def test_registration_validation(client, monkeypatch):
    for name in ("TWILIO_ACCOUNT_SID", "TWILIO_AUTH_TOKEN", "TWILIO_VERIFY_SERVICE_SID"):
        monkeypatch.delenv(name, raising=False)

    def attempt(**body):
        response = client.post("/api/v1/auth/register", json={"password": PASSWORD, **body})
        return response.status_code, response.json()["detail"]

    assert attempt(identifier=new_email(), password="too short") == (422, "short_password")
    assert attempt(identifier="not-an-email@") == (422, "invalid_identifier")
    assert attempt(identifier="+7 701 000 00 00") == (422, "missing_code")
    assert attempt(identifier="+7 701 000 00 00", code="123456") == (503, "sms_unavailable")

    email = new_email()
    register(client, email)
    assert attempt(identifier=email) == (409, "account_exists")


def test_saved_choices_are_private_to_each_account(client, database_url):
    from main import app

    first = {"Authorization": "Bearer " + register(client, headers=MOBILE).json()["access_token"]}
    second = {"Authorization": "Bearer " + register(client, headers=MOBILE).json()["access_token"]}

    path = "/api/v1/auth/finishes/demo-apartment"
    assert client.put(path, json={"finish_slug": "warm"}, headers=first).status_code == 200
    assert client.put(path, json={"finish_slug": "missing"}, headers=first).status_code == 404
    assert client.get(path, headers=first).json() == {"finish_slug": "warm"}
    assert client.get(path, headers=second).json() == {"finish_slug": None}

    assert client.put("/api/v1/auth/room", json={**ROOM, "height": 9}, headers=first).status_code == 422
    assert client.put("/api/v1/auth/room", json=ROOM, headers=first).json() == ROOM
    assert client.get("/api/v1/auth/room", headers=first).json() == ROOM
    assert client.get("/api/v1/auth/room", headers=second).json() is None
    assert TestClient(app).get("/api/v1/auth/room").status_code == 401


def test_login_attempts_are_rate_limited(client):
    payload = {"identifier": new_email(), "password": "not the password"}
    statuses = [client.post("/api/v1/auth/login", json=payload).status_code for _ in range(21)]
    assert statuses[:20] == [401] * 20
    assert statuses[20] == 429


def test_expired_rate_limit_windows_are_removed(client, database_url):
    with psycopg.connect(database_url) as connection:
        connection.execute(
            "INSERT INTO aftro_auth_attempts VALUES ('login', %s, now() - interval '1 hour', 99)",
            (uuid4().bytes,),
        )
    register(client)
    with psycopg.connect(database_url) as connection:
        stale = connection.execute(
            "SELECT count(*) FROM aftro_auth_attempts WHERE window_start <= now() - interval '10 minutes'"
        ).fetchone()[0]
    assert stale == 0


def test_migrations_are_recorded_once(database_url):
    from local_database import ROOT, prepare_database

    prepare_database(database_url)
    expected = sorted(path.name for path in (ROOT / "database" / "migrations").glob("*.sql"))
    with psycopg.connect(database_url) as connection:
        recorded = [row[0] for row in connection.execute("SELECT name FROM aftro_schema_migrations ORDER BY name")]
        created = connection.execute(
            "SELECT 1 FROM information_schema.columns"
            " WHERE table_name = 'aftro_accounts' AND column_name = 'created_at'"
        ).fetchone()
    assert recorded == expected
    assert created is not None
