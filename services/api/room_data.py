"""Validation and geometry shared by room storage and material estimates."""

from math import hypot
from typing import Literal
from uuid import UUID

from pydantic import AwareDatetime, BaseModel, Field, model_validator


class RoomDimensions(BaseModel):
    width: float = Field(ge=0.8, le=20, strict=True, allow_inf_nan=False)
    length: float = Field(ge=0.8, le=20, strict=True, allow_inf_nan=False)
    height: float = Field(ge=1.8, le=6, strict=True, allow_inf_nan=False)


class RoomPoint(BaseModel):
    x: float = Field(ge=-20, le=20, strict=True, allow_inf_nan=False)
    z: float = Field(ge=-20, le=20, strict=True, allow_inf_nan=False)


class Door(BaseModel):
    wall: Literal["left", "right", "back", "front"]
    start: float = Field(ge=0, le=20)
    width: float = Field(gt=0, le=20)
    height: float = Field(gt=0, le=6)


class Opening(BaseModel):
    edge: int = Field(ge=0, le=31)
    start: float = Field(ge=0, le=30)
    end: float = Field(gt=0, le=30)
    bottom: float = Field(ge=0, le=6)
    top: float = Field(gt=0, le=6)
    kind: Literal["door", "window", "opening"]


class Layout(BaseModel):
    outline: list[RoomPoint] = Field(min_length=3, max_length=32)
    openings: list[Opening] = Field(max_length=96)


class Scan(BaseModel):
    engine: Literal["arcore", "roomplan"]
    doors: list[Door] = Field(max_length=32)
    heightFromScan: bool
    layout: Layout | None = None


def outline_metrics(room: RoomDimensions, outline: list[RoomPoint]) -> tuple[float, list[float]]:
    edges = list(zip(outline, outline[1:] + outline[:1]))
    spans = [hypot(b.x - a.x, b.z - a.z) for a, b in edges]
    floor = abs(sum(a.x * b.z - b.x * a.z for a, b in edges)) / 2
    if min(spans) < 0.24 or not 0.63 <= floor <= room.width * room.length + 0.22:
        raise ValueError("invalid_room_outline")
    return floor, spans


class MeasuredRoom(RoomDimensions):
    source: Literal["camera", "manual"]
    finish: Literal["before", "warm", "light"] = "warm"
    id: UUID | None = None
    saved_at: AwareDatetime | None = None
    sofa: Literal["compact", "wide"] | None = None
    scan: Scan | None = None

    @model_validator(mode="after")
    def check_scan(self):
        if (self.id is None) != (self.saved_at is None):
            raise ValueError("room_id_and_saved_at_must_be_paired")
        if self.scan is None:
            return self
        if self.source != "camera":
            raise ValueError("scan_requires_camera_source")
        if self.scan.layout:
            _, spans = outline_metrics(self, self.scan.layout.outline)
            for opening in self.scan.layout.openings:
                if (opening.edge >= len(spans)
                    or not opening.start < opening.end <= spans[opening.edge] + 0.01
                    or not opening.bottom < opening.top <= self.height):
                    raise ValueError("invalid_room_opening")
        return self
