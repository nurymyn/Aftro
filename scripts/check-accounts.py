"""Exercise Aftro accounts against the running development API."""

import json
import os
from http.cookiejar import CookieJar
from urllib.error import HTTPError
from urllib.request import HTTPCookieProcessor, Request, build_opener
from uuid import uuid4

import psycopg

BASE = os.getenv("AFTRO_TEST_URL", "http://127.0.0.1:8000") + "/api/v1/auth"
PASSWORD = "a longer test password"


def request(client, path, status, method="GET", body=None, extra_headers=None):
    data = json.dumps(body or {}).encode() if method != "GET" else None
    headers = {"Content-Type": "application/json"} if data is not None else {}
    headers.update(extra_headers or {})
    req = Request(BASE + path, data=data, headers=headers, method=method)
    try:
        response = client.open(req, timeout=8)
    except HTTPError as error:
        response = error
    with response:
        payload = response.read()
        assert response.status == status, (path, response.status, payload)
        return json.loads(payload) if payload else None, response.headers


account = build_opener(HTTPCookieProcessor(CookieJar()))
other = build_opener(HTTPCookieProcessor(CookieJar()))
first_email = f"{uuid4().hex}@example.test"
second_email = f"{uuid4().hex}@example.test"
credentials = {"identifier": first_email, "password": PASSWORD, "name": "Test Administrator"}
finish_path = "/finishes/demo-apartment"

request(account, "/me", 401)
request(account, "/register", 422, "POST", {"identifier": "+77000000000", "password": PASSWORD})
profile, headers = request(account, "/register", 201, "POST", credentials)
assert profile["identifier"] == first_email and profile["kind"] == "email"
assert profile["name"] == "Test Administrator" and profile["role"] == "user"
assert isinstance(profile["id"], int)
assert "HttpOnly" in headers["Set-Cookie"] and "SameSite=lax" in headers["Set-Cookie"]
assert request(account, "/me", 200)[0] == profile
request(account, "/register", 409, "POST", credentials)
request(account, finish_path, 200, "PUT", {"finish_slug": "warm"})
assert request(account, finish_path, 200)[0] == {"finish_slug": "warm"}
request(account, finish_path, 404, "PUT", {"finish_slug": "missing"})
revoked_cookie = request(account, "/login", 200, "POST", credentials)[1]["Set-Cookie"].split(";", 1)[0]
request(account, "/logout", 204, "POST")
request(account, "/me", 401)
try:
    other.open(Request(BASE + "/me", headers={"Cookie": revoked_cookie}), timeout=8)
except HTTPError as error:
    assert error.code == 401
else:
    raise AssertionError("A logged-out session was accepted")
request(account, "/login", 401, "POST", {**credentials, "password": "wrong password"})
request(account, "/login", 200, "POST", {**credentials, "identifier": first_email.upper()})
assert request(account, finish_path, 200)[0] == {"finish_slug": "warm"}
request(other, "/register", 201, "POST", {"identifier": second_email, "password": PASSWORD})
assert request(other, finish_path, 200)[0] == {"finish_slug": None}
request(other, finish_path, 200, "PUT", {"finish_slug": "light"})
assert request(account, finish_path, 200)[0] == {"finish_slug": "warm"}
print("Account checks passed: registration, login, revocation, validation, and separate saved finishes.")

mobile = build_opener()
mobile_headers = {"X-Aftro-Client": "mobile"}
mobile_email = f"{uuid4().hex}@example.test"
mobile_credentials = {"identifier": mobile_email, "password": "Aftro!82"}
request(mobile, "/room", 401)
request(mobile, "/room", 401, "PUT", {"width": 3.2, "length": 4.1, "height": 2.7, "source": "camera"})
short_password, _ = request(
    mobile, "/register", 422, "POST",
    {**mobile_credentials, "password": mobile_credentials["password"][:-1]}, mobile_headers,
)
assert short_password == {"detail": "short_password"}
mobile_profile, mobile_response = request(
    mobile, "/register", 201, "POST", mobile_credentials, mobile_headers,
)
assert mobile_profile["identifier"] == mobile_email
assert "Set-Cookie" not in mobile_response and mobile_response["Cache-Control"] == "no-store"
mobile_headers["Authorization"] = "Bearer " + mobile_profile["access_token"]
assert request(mobile, "/me", 200, extra_headers=mobile_headers)[0] == {
    key: mobile_profile[key] for key in ("id", "identifier", "kind", "name", "role")
}
room = {"width": 3.2, "length": 4.1, "height": 2.7, "source": "camera", "finish": "light"}
request(mobile, "/room", 422, "PUT", {**room, "width": 0}, mobile_headers)
assert request(mobile, "/room", 200, "PUT", room, mobile_headers)[0] == room
assert request(mobile, "/room", 200, extra_headers=mobile_headers)[0] == room
assert request(other, "/room", 200)[0] is None
request(mobile, "/logout", 204, "POST", extra_headers=mobile_headers)
request(mobile, "/me", 401, extra_headers=mobile_headers)
login, _ = request(mobile, "/login", 200, "POST", mobile_credentials, {"X-Aftro-Client": "mobile"})
mobile_headers["Authorization"] = "Bearer " + login["access_token"]
assert request(mobile, "/room", 200, extra_headers=mobile_headers)[0] == room
print("Mobile checks passed: required auth, bearer sessions, room validation, persistence, and account isolation.")

request(other, "/admin/users", 403)
request(mobile, "/admin/users", 403, extra_headers=mobile_headers)
request(mobile, f"/admin/users/{profile['id']}/role", 403, "PATCH", {"role": "admin"}, mobile_headers)
with psycopg.connect(os.getenv("DATABASE_URL", ""), host=os.getenv("PGHOST", "127.0.0.1")) as connection:
    digest, salt = connection.execute(
        "SELECT password_hash, password_salt FROM aftro_accounts WHERE id = %s", (profile["id"],),
    ).fetchone()
    assert bytes(digest) != PASSWORD.encode() and len(salt) == 16
    connection.execute("UPDATE aftro_accounts SET role = 'admin' WHERE id = %s", (profile["id"],))

admin, _ = request(account, "/login", 200, "POST", credentials)
assert admin["role"] == "admin"
found, _ = request(account, "/admin/users?q=" + mobile_email.replace("@", "%40"), 200)
assert len(found["users"]) == 1 and found["users"][0]["room"] == room
request(account, f"/admin/users/{profile['id']}/role", 409, "PATCH", {"role": "user"})
target_path = f"/admin/users/{mobile_profile['id']}/role"
assert request(account, target_path, 200, "PATCH", {"role": "admin"})[0]["role"] == "admin"
assert request(mobile, "/me", 200, extra_headers=mobile_headers)[0]["role"] == "admin"
request(mobile, "/admin/users", 200, extra_headers=mobile_headers)
assert request(account, target_path, 200, "PATCH", {"role": "user"})[0]["role"] == "user"
request(mobile, "/admin/users", 403, extra_headers=mobile_headers)
request(account, "/logout", 204, "POST")
request(account, "/admin/users", 401)
print("Role checks passed: names and roles from PostgreSQL, user isolation, admin search and role changes.")

rectangular = {"width": 4, "length": 3, "height": 2.5}
estimate, _ = request(other, "/estimate", 200, "POST", rectangular)
assert estimate["floor"] == 12 and estimate["wall"] == 35 and abs(estimate["order"] - 13.2) < 1e-10
request(other, "/estimate", 422, "POST", {**rectangular, "width": 0})
minimum = request(other, "/estimate", 200, "POST", {"width": 0.8, "length": 0.8, "height": 1.8})[0]
assert abs(minimum["floor"] - 0.64) < 1e-10
outline = [{"x": x, "z": z} for x, z in [(-3, -2), (3, -2), (3, 0), (0, 0), (0, 2), (-3, 2)]]
l_shaped = {"width": 6, "length": 4, "height": 2.7, "outline": outline}
estimate, _ = request(other, "/estimate", 200, "POST", l_shaped)
assert estimate["floor"] == 18 and estimate["wall"] == 54
request(other, "/estimate", 422, "POST", {**l_shaped, "outline": [outline[0]] * 3})
print("Material checks passed: rectangular and scanned floor, invalid values and minimum dimensions.")

manual = {**rectangular, "source": "manual", "finish": "warm"}
assert request(other, "/room", 200, "PUT", manual)[0] == manual
assert request(other, "/room", 200)[0] == manual
print("PASS [1] Manual input: 4 × 3 × 2.5 m, source=manual, PUT 200.")

for value in (0, "", True):
    request(other, "/room", 422, "PUT", {**manual, "width": value})
request(other, "/room", 422, "PUT", {k: v for k, v in manual.items() if k != "height"})
assert request(other, "/room", 200)[0] == manual
print("PASS [2] Invalid input: zero, blank, boolean and missing height return 422.")

scan = {
    "engine": "roomplan", "doors": [], "heightFromScan": True,
    "layout": {"outline": outline, "openings": [
        {"edge": 0, "start": 0.5, "end": 1.3, "bottom": 0, "top": 2, "kind": "door"}
    ]},
}
snapshot = {
    "id": str(uuid4()), "saved_at": "2026-12-08T03:20:00Z",
    "width": 6, "length": 4, "height": 2.7, "source": "camera", "finish": "light", "sofa": "compact",
    "scan": scan,
}
assert request(mobile, "/room", 200, "PUT", snapshot, mobile_headers)[0] == snapshot
invalid_scan = {**scan, "layout": {**scan["layout"], "outline": [outline[0]] * 3}}
request(mobile, "/room", 422, "PUT", {**snapshot, "scan": invalid_scan}, mobile_headers)
assert abs(estimate["order"] - 19.8) < 1e-10
print("PASS [3] Camera fixture: 6 vertices; floor=18 m², walls=54 m², flooring=19.8 m².")

with psycopg.connect(os.getenv("DATABASE_URL", ""), host=os.getenv("PGHOST", "127.0.0.1")) as connection:
    saved = connection.execute(
        "SELECT source, width, length, height, finish, scan FROM aftro_rooms WHERE account_id = %s",
        (mobile_profile["id"],),
    ).fetchone()
    assert saved == ("camera", 6, 4, 2.7, "light", scan)
print("PASS [4] PostgreSQL SELECT: camera | 6 | 4 | 2.7 | light | scan JSONB.")

request(mobile, "/logout", 204, "POST", extra_headers=mobile_headers)
request(mobile, "/room", 401, extra_headers=mobile_headers)
fresh = build_opener()
login, _ = request(fresh, "/login", 200, "POST", mobile_credentials, {"X-Aftro-Client": "mobile"})
fresh_headers = {"Authorization": "Bearer " + login["access_token"]}
assert request(fresh, "/room", 200, extra_headers=fresh_headers)[0] == snapshot
assert request(other, "/room", 200)[0] == manual
print("PASS [5] Fresh session: GET 200 restores the full scan, finish and room ID; accounts stay separate.")
