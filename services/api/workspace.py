"""Role-based access and material estimates for signed-in users."""

from math import hypot
from typing import Literal

from fastapi import APIRouter, Depends, HTTPException, Query, Response
from pydantic import BaseModel, Field

from accounts import RoomDimensions, database, get_account, json_request, public_account

router = APIRouter(prefix="/api/v1/auth")


class RoomPoint(BaseModel):
    x: float = Field(ge=-20, le=20, allow_inf_nan=False)
    z: float = Field(ge=-20, le=20, allow_inf_nan=False)


class EstimateInput(RoomDimensions):
    outline: list[RoomPoint] | None = Field(default=None, min_length=3, max_length=32)


class RoleChoice(BaseModel):
    role: Literal["admin", "user"]


def require_admin(account: dict = Depends(get_account)) -> dict:
    if account["role"] != "admin":
        raise HTTPException(403, "permission_denied")
    return account


def estimate_materials(room: EstimateInput) -> dict[str, float]:
    floor = room.width * room.length
    perimeter = 2 * (room.width + room.length)
    if room.outline:
        edges = list(zip(room.outline, room.outline[1:] + room.outline[:1]))
        lengths = [hypot(b.x - a.x, b.z - a.z) for a, b in edges]
        floor = abs(sum(a.x * b.z - b.x * a.z for a, b in edges)) / 2
        perimeter = sum(lengths)
        if min(lengths) < 0.24 or not 0.63 <= floor <= room.width * room.length + 0.22:
            raise HTTPException(422, "invalid_room_outline")
    return {"floor": floor, "wall": perimeter * room.height, "order": floor * 1.1}


@router.post("/estimate", dependencies=[Depends(json_request), Depends(get_account)])
def estimate(payload: EstimateInput) -> dict[str, float]:
    return estimate_materials(payload)


@router.get("/admin/users", dependencies=[Depends(require_admin)])
def list_users(response: Response, q: str = Query("", max_length=80), after: int = Query(0, ge=0, le=2**63 - 1)) -> dict:
    response.headers["Cache-Control"] = "no-store"
    search = q.strip()
    with database() as connection:
        rows = connection.execute(
            """
            SELECT a.id, a.identifier, a.kind, a.display_name, a.role,
                CASE WHEN r.account_id IS NOT NULL THEN jsonb_build_object(
                    'width', r.width, 'length', r.length, 'height', r.height,
                    'source', r.source, 'finish', r.finish
                ) END AS room
            FROM aftro_accounts a LEFT JOIN aftro_rooms r ON r.account_id = a.id
            WHERE a.id > %s AND (strpos(lower(a.identifier), lower(%s)) > 0
                OR strpos(lower(COALESCE(a.display_name, '')), lower(%s)) > 0)
            ORDER BY a.id
            LIMIT 41
            """,
            (after, search, search),
        ).fetchall()
    return {
        "users": [{**public_account(item), "room": item["room"]} for item in rows[:40]],
        "next": rows[39]["id"] if len(rows) > 40 else None,
    }


@router.patch("/admin/users/{user_id}/role", dependencies=[Depends(json_request)])
def change_role(user_id: int, payload: RoleChoice, account: dict = Depends(require_admin)) -> dict:
    if not 1 <= user_id <= 2**63 - 1:
        raise HTTPException(404, "account_not_found")
    if user_id == account["id"]:
        raise HTTPException(409, "own_role")
    with database() as connection:
        # Serialize role changes and check again after acquiring the lock.
        connection.execute("LOCK TABLE aftro_accounts IN SHARE ROW EXCLUSIVE MODE")
        actor = connection.execute("SELECT role FROM aftro_accounts WHERE id = %s", (account["id"],)).fetchone()
        if actor is None or actor["role"] != "admin":
            raise HTTPException(403, "permission_denied")
        updated = connection.execute(
            """
            UPDATE aftro_accounts SET role = %s WHERE id = %s
            RETURNING id, identifier, kind, display_name, role
            """,
            (payload.role, user_id),
        ).fetchone()
    if updated is None:
        raise HTTPException(404, "account_not_found")
    return public_account(updated)
