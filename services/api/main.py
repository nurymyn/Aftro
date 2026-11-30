"""Read-only apartment and renovation catalog."""

import os
from collections.abc import AsyncIterator
from contextlib import asynccontextmanager
from pathlib import Path

from fastapi import FastAPI, HTTPException, Request
from fastapi.staticfiles import StaticFiles
from pydantic import BaseModel

from accounts import router as accounts_router
from db import close_pool, database

CATALOG_UNAVAILABLE = "Catalog database is unavailable"
CATALOG_UNCONFIGURED = "Catalog database is not configured"
SECURITY_HEADERS = {
    "X-Content-Type-Options": "nosniff",
    "X-Frame-Options": "DENY",
    "Referrer-Policy": "strict-origin-when-cross-origin",
    "Cross-Origin-Opener-Policy": "same-origin",
}


class FinishPackage(BaseModel):
    slug: str
    name: str
    wall_finish: str
    floor_finish: str


class Apartment(BaseModel):
    slug: str
    name: str
    width_m: float
    length_m: float
    height_m: float
    finishes: list[FinishPackage]


@asynccontextmanager
async def lifespan(_: FastAPI) -> AsyncIterator[None]:
    yield
    close_pool()


app = FastAPI(title="Aftro API", version="0.2.0", lifespan=lifespan)
app.include_router(accounts_router)


@app.middleware("http")
async def security_headers(request: Request, call_next):
    response = await call_next(request)
    for name, value in SECURITY_HEADERS.items():
        response.headers.setdefault(name, value)
    if request.url.scheme == "https" or os.getenv("AFTRO_SECURE_COOKIES") == "1":
        response.headers.setdefault("Strict-Transport-Security", "max-age=31536000")
    return response


@app.get("/health/live")
def liveness() -> dict[str, str]:
    return {"status": "ok"}


@app.get("/health/ready")
def readiness() -> dict[str, str]:
    """Report ready only when PostgreSQL answers and the catalog and account schema exist."""
    with database("database_unavailable") as connection:
        connection.execute("SELECT 1 FROM apartments, aftro_accounts LIMIT 1")
    return {"status": "ok"}


@app.get("/api/v1/apartments/{slug}", response_model=Apartment)
def get_apartment(slug: str) -> Apartment:
    with database(CATALOG_UNAVAILABLE, CATALOG_UNCONFIGURED) as connection:
        apartment = connection.execute(
            """
            SELECT
                a.slug,
                a.name,
                a.width_m,
                a.length_m,
                a.height_m,
                COALESCE(
                    (
                        SELECT jsonb_agg(
                            jsonb_build_object(
                                'slug', f.slug,
                                'name', f.name,
                                'wall_finish', f.wall_finish,
                                'floor_finish', f.floor_finish
                            ) ORDER BY f.slug
                        )
                        FROM finish_packages AS f
                        WHERE f.apartment_slug = a.slug
                    ),
                    '[]'::jsonb
                ) AS finishes
            FROM apartments AS a
            WHERE a.slug = %s
            """,
            (slug,),
        ).fetchone()

    if apartment is None:
        raise HTTPException(status_code=404, detail="Apartment not found")

    return Apartment.model_validate(apartment)


configured_preview_dir = os.getenv("AFTRO_PREVIEW_DIR")
preview_dir = (
    Path(configured_preview_dir)
    if configured_preview_dir
    else Path(__file__).resolve().parents[2] / "apps" / "web-preview"
)
if preview_dir.is_dir():
    app.mount("/preview", StaticFiles(directory=preview_dir, html=True), name="preview")
