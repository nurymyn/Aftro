"""Read-only apartment and renovation catalog."""

import os
from pathlib import Path

from fastapi import FastAPI
from fastapi.staticfiles import StaticFiles

from accounts import router as accounts_router
from catalog import router as catalog_router
from rendering import router as rendering_router
from workspace import router as workspace_router


app = FastAPI(title="Aftro API", version="0.1.0")
app.include_router(catalog_router)
app.include_router(accounts_router)
app.include_router(workspace_router)
app.include_router(rendering_router)


@app.get("/health/live")
def liveness() -> dict[str, str]:
    return {"status": "ok"}


configured_preview_dir = os.getenv("AFTRO_PREVIEW_DIR")
preview_dir = (
    Path(configured_preview_dir)
    if configured_preview_dir
    else Path(__file__).resolve().parents[2] / "apps" / "web-preview"
)
if preview_dir.is_dir():
    app.mount("/preview", StaticFiles(directory=preview_dir, html=True), name="preview")
