"""Read public room details and finish packages from PostgreSQL."""

import os
from contextlib import contextmanager
from pathlib import Path

import psycopg
from fastapi import APIRouter, HTTPException
from psycopg.rows import dict_row
from pydantic import BaseModel

QUERIES = Path(__file__).resolve().parents[2] / "database" / "queries"
LIST_APARTMENTS_SQL = (QUERIES / "list_apartments.sql").read_text(encoding="utf-8")
GET_APARTMENT_SQL = (QUERIES / "get_apartment.sql").read_text(encoding="utf-8")

router = APIRouter(prefix="/api/v1/apartments", tags=["room catalog"])


class FinishPackage(BaseModel):
    slug: str
    name: str
    wall_finish: str
    floor_finish: str


class ApartmentSummary(BaseModel):
    slug: str
    name: str
    width_m: float
    length_m: float
    height_m: float


class Apartment(ApartmentSummary):
    finishes: list[FinishPackage]


@contextmanager
def catalog_connection():
    database_url = os.getenv("DATABASE_URL")
    if not database_url:
        raise HTTPException(503, "Catalog database is not configured")
    try:
        with psycopg.connect(database_url, row_factory=dict_row, connect_timeout=3) as connection:
            yield connection
    except psycopg.OperationalError as error:
        raise HTTPException(503, "Catalog database is unavailable") from error


@router.get("")
def list_apartments() -> list[ApartmentSummary]:
    with catalog_connection() as connection:
        rows = connection.execute(LIST_APARTMENTS_SQL).fetchall()
    return [ApartmentSummary.model_validate(row) for row in rows]


@router.get("/{slug}")
def get_apartment(slug: str) -> Apartment:
    with catalog_connection() as connection:
        row = connection.execute(GET_APARTMENT_SQL, (slug,)).fetchone()
    if row is None:
        raise HTTPException(404, "Apartment not found")
    return Apartment.model_validate(row)
