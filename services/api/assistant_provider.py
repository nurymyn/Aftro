"""Text completion boundary for the room assistant."""
import json
from http.client import HTTPException as HTTPProtocolError
import os
import re
from typing import Protocol
from urllib.error import HTTPError, URLError
from urllib.request import HTTPRedirectHandler, Request, build_opener

DEFAULT_MODEL = "gemini-3.5-flash"


class LLMProvider(Protocol):
    def complete(self, system: str, messages: list[dict[str, str]]) -> str: ...


class ProviderError(Exception):
    def __init__(self, status: int, message: str):
        super().__init__(message)
        self.status = status


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        return None


class GeminiProvider:
    def __init__(self, schema: dict):
        self.schema = schema

    def complete(self, system: str, messages: list[dict[str, str]]) -> str:
        key = os.getenv("GEMINI_API_KEY", "").strip()
        if not key:
            raise ProviderError(503, "Помощник не настроен. На сервере отсутствует ключ Gemini.")
        model = os.getenv("GEMINI_MODEL", "").strip() or DEFAULT_MODEL
        if not re.fullmatch(r"[a-zA-Z0-9._-]+", model) or not re.fullmatch(r"[!-~]+", key):
            raise ProviderError(503, "Проверьте настройки Gemini на сервере.")
        body = {
            "systemInstruction": {"parts": [{"text": system}]},
            "contents": [
                {"role": "model" if m["role"] == "assistant" else "user",
                 "parts": [{"text": m["content"]}]} for m in messages
            ],
            "generationConfig": {
                "responseMimeType": "application/json",
                "responseJsonSchema": self.schema,
                "maxOutputTokens": 4096,
            },
        }
        request = Request(
            f"https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent",
            data=json.dumps(body).encode(),
            headers={"Content-Type": "application/json", "x-goog-api-key": key},
        )
        try:
            with build_opener(NoRedirect()).open(request, timeout=15) as response:
                candidate = json.loads(response.read(262145))["candidates"][0]
                if candidate.get("finishReason") != "STOP":
                    raise ValueError
                parts = candidate["content"]["parts"]
                return "".join(p["text"] for p in parts if not p.get("thought"))
        except HTTPError as exc:
            exc.close()
            if exc.code == 429:
                raise ProviderError(429, "Лимит запросов Gemini исчерпан. Попробуйте позже.") from None
        except TimeoutError:
            raise ProviderError(504, "Gemini не успел ответить. Повторите запрос.") from None
        except (HTTPProtocolError, URLError, OSError, ValueError, LookupError, TypeError, AttributeError, RecursionError):
            pass
        raise ProviderError(502, "Не удалось получить ответ Gemini. Попробуйте позже.")
