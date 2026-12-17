"""Text completion boundary for the room assistant."""
import json
from http.client import HTTPException as HTTPProtocolError
import os
import re
from typing import Protocol
from urllib.parse import urlsplit
from urllib.error import HTTPError, URLError
from urllib.request import HTTPRedirectHandler, ProxyHandler, Request, build_opener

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
        if not key or key == "ВАШ КЛЮЧ":
            raise ProviderError(503, "Помощник не настроен: вставьте ключ в файл .env")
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
                "maxOutputTokens": 2048,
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


class OpenAICompatibleProvider:
    """OpenAI chat completions served by a local Ollama instance."""

    def __init__(self, schema: dict):
        self.schema = schema

    def complete(self, system: str, messages: list[dict[str, str]]) -> str:
        base = os.getenv("LLM_BASE_URL", "http://127.0.0.1:11434/v1").strip().rstrip("/")
        model = os.getenv("LLM_MODEL", "").strip()
        try:
            url = urlsplit(base)
            local = (url.scheme == "http" and url.hostname in {"127.0.0.1", "::1", "localhost"}
                     and url.username is None and url.password is None and not url.query
                     and not url.fragment and url.path == "/v1" and url.port is not None)
        except ValueError:
            local = False
        if not local or not model:
            raise ProviderError(503, "Помощник не настроен: укажите локальный адрес и модель Ollama.")
        body = {
            "model": model,
            "messages": [{"role": "system", "content": system}, *messages],
            "response_format": {"type": "json_schema", "json_schema": {
                "name": "aftro_proposal", "schema": self.schema}},
            "stream": False,
            "max_tokens": 2048,
        }
        request = Request(base + "/chat/completions", data=json.dumps(body).encode(),
                          headers={"Content-Type": "application/json"})
        try:
            # Disabling proxies keeps room data on this machine.
            with build_opener(NoRedirect(), ProxyHandler({})).open(request, timeout=15) as response:
                choice = json.loads(response.read(262145))["choices"][0]
                content = choice["message"]["content"]
                if choice.get("finish_reason") != "stop" or not isinstance(content, str):
                    raise ValueError
                return content
        except HTTPError as exc:
            exc.close()
            if exc.code == 429:
                raise ProviderError(429, "Лимит запросов исчерпан. Попробуйте позже.") from None
        except TimeoutError:
            raise ProviderError(504, "Модель не успела ответить. Повторите запрос.") from None
        except (HTTPProtocolError, URLError, OSError, ValueError, LookupError, TypeError, RecursionError):
            pass
        raise ProviderError(502, "Локальная модель недоступна или вернула неполный ответ.")
