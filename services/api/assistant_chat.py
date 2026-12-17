"""Validate a complete proposal before returning any room edits."""
import json
import os
from typing import Literal

from fastapi import APIRouter, Depends, HTTPException
from pydantic import BaseModel, Field, ValidationError

from accounts import get_account, json_request, rate_limit
from assistant_provider import GeminiProvider, LLMProvider, OpenAICompatibleProvider, ProviderError
from assistant_prompt import OFF_TOPIC_REPLY, SYSTEM
from room_data import MeasuredRoom, Opening, RoomDimensions, RoomPoint

from workspace import EstimateInput, estimate_materials

router = APIRouter()
HISTORY_SIZE = 8


class Turn(BaseModel):
    role: Literal["user", "assistant"]
    content: str = Field(min_length=1, max_length=2000, pattern=r"\S")


class ChatRequest(BaseModel):
    message: str = Field(min_length=1, max_length=2000, pattern=r"\S")
    room: MeasuredRoom
    history: list[Turn] = Field(default_factory=list, max_length=64)


class Dimensions(RoomDimensions):
    type: Literal["set_dimensions"]


class Outline(BaseModel):
    type: Literal["set_outline"]
    outline: list[RoomPoint] = Field(min_length=3, max_length=32)


class OpeningEdit(BaseModel):
    type: Literal["add_opening", "remove_opening"]
    opening: Opening


class Finish(BaseModel):
    type: Literal["set_finish"]
    finish: Literal["before", "warm", "light"]


class Proposal(BaseModel):
    reply: str = Field(min_length=1, max_length=2000, pattern=r"\S")
    off_topic: bool = False
    commands: list[Dimensions | Outline | OpeningEdit | Finish] = Field(max_length=16)


def provider() -> LLMProvider:
    schema = Proposal.model_json_schema()
    kind = os.getenv("LLM_PROVIDER", "gemini").strip()
    if kind == "openai_compatible":
        return OpenAICompatibleProvider(schema)
    if kind != "gemini":
        raise HTTPException(503, "Неизвестный провайдер помощника.")
    # Gemini supports single-value enums for the fixed command names.
    for definition in schema["$defs"].values():
        tag = definition["properties"].get("type", {})
        if "const" in tag:
            tag["enum"] = [tag.pop("const")]
    return GeminiProvider(schema)


def apply_commands(room: MeasuredRoom, proposal: Proposal) -> MeasuredRoom:
    data = room.model_dump()
    for cmd in proposal.commands:
        if isinstance(cmd, (Dimensions, Finish)):
            data.update(cmd.model_dump(exclude={"type"}))
            continue
        if data["scan"] is None:
            raise ValueError("scan_required")
        layout = data["scan"]["layout"]
        if isinstance(cmd, Outline):
            data["scan"]["layout"] = {
                "outline": [p.model_dump() for p in cmd.outline],
                "openings": layout["openings"] if layout else [],
            }
        elif layout is None:
            raise ValueError("outline_required")
        elif cmd.type == "add_opening":
            layout["openings"].append(cmd.opening.model_dump())
        else:
            layout["openings"].remove(cmd.opening.model_dump())
    return MeasuredRoom.model_validate(data)


def _contains_instruction(reply: str) -> bool:
    # Suppress verbatim prompt excerpts, even when the model marks them on-topic.
    normalized = " ".join(reply.lower().split())
    words = SYSTEM.lower().split()
    return any(" ".join(words[i:i+8]) in normalized for i in range(len(words) - 7))


@router.post("/api/v1/assistant/chat", dependencies=[Depends(json_request)])
def chat(payload: ChatRequest, account: dict = Depends(get_account),
         llm: LLMProvider = Depends(provider)) -> Proposal:
    try:
        rate_limit("assistant_chat", str(account["id"]), 20)
    except HTTPException as exc:
        if exc.status_code != 429:
            raise
        raise HTTPException(429, "Слишком много сообщений. Повторите через 10 минут.") from None

    room = payload.room
    context = room.model_dump(include={"width", "length", "height", "finish"})
    context["hasScan"] = room.scan is not None
    if room.scan and room.scan.layout:
        context["layout"] = room.scan.layout.model_dump()
    context["allowed"] = {
        "width_m": [0.8, 20], "length_m": [0.8, 20], "height_m": [1.8, 6],
        "outline_points": [3, 32], "coordinate_m": [-20, 20], "min_edge_m": 0.24,
        "max_openings": 96, "opening_types": ["door", "window", "opening"],
        "finishes": ["before", "warm", "light"],
    }
    outline = room.scan.layout.outline if room.scan and room.scan.layout else None
    context["estimate_m2"] = estimate_materials(
        EstimateInput(width=room.width, length=room.length, height=room.height, outline=outline))
    messages = [turn.model_dump() for turn in payload.history[-HISTORY_SIZE:]]
    messages.append({"role": "user", "content": json.dumps(
        {"room": context, "message": payload.message}, ensure_ascii=False)})
    try:
        raw = llm.complete(SYSTEM, messages)
        proposal = Proposal.model_validate_json(raw, strict=True)
    except ProviderError as exc:
        raise HTTPException(exc.status, str(exc)) from None
    except ValidationError:
        return Proposal(reply="Не удалось проверить ответ. Уточните запрос и размеры комнаты.", commands=[])
    if proposal.off_topic or _contains_instruction(proposal.reply):
        return Proposal(reply=OFF_TOPIC_REPLY, commands=[], off_topic=True)
    try:
        apply_commands(room, proposal)
    except ValueError as exc:
        reason = "Проверьте размеры, площадь контура и положение проёмов."
        if str(exc) in ("scan_required", "outline_required"):
            reason = "Для работы с контуром и проёмами нужен план сканирования."
        return Proposal(reply="Изменения отклонены. " + reason, commands=[])
    return proposal
