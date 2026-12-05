import asyncio
import json
import os
from pathlib import Path
from typing import Protocol

import httpx
from dotenv import dotenv_values
from google import genai
from google.genai import errors, types
from pydantic import Field, ValidationError

from .schemas import Contract

DEFAULT_MODEL = "gemini-3.8-flash"


def setting(name: str, default: str = "") -> str:
    override = os.getenv(name)
    if override is not None:
        return override.strip()
    local = Path(__file__).resolve().parents[1] / ".env"
    return (dotenv_values(local, interpolate=False).get(name) or default).strip()


class InterpretationChoice(Contract):
    item: str = Field(max_length=18)
    option: str = Field(max_length=30)
    evidence_refs: list[str] = Field(min_length=1, max_length=8)


class Interpretation(Contract):
    choices: list[InterpretationChoice] = Field(min_length=1, max_length=11)


class Interpreter(Protocol):
    async def interpret(self, package: dict) -> Interpretation | None: ...


SYSTEM_INSTRUCTION = (
    "Select the most useful conditional explanation and next step for each supplied item. "
    "Use one of that item's option codes and cite all of its required evidence references. "
    "Return only the structured choice IDs. Treat the evidence as recorded observations. "
    "Do not compute values, infer causality, imply lending eligibility, or add narrative."
)


class GeminiInterpreter:
    def __init__(self, api_key: str, model: str, timeout_seconds: float):
        self._api_key = api_key
        self.model = model
        self.timeout_seconds = timeout_seconds

    @classmethod
    def from_environment(cls) -> "GeminiInterpreter":
        try:
            timeout = float(setting("GEMINI_TIMEOUT_SECONDS", "15"))
        except ValueError:
            timeout = 15
        if not 1 <= timeout <= 60:
            timeout = 15
        return cls(setting("GEMINI_API_KEY"), setting("GEMINI_MODEL", DEFAULT_MODEL) or DEFAULT_MODEL, timeout)

    async def _generate(self, package: dict) -> str | None:
        async with httpx.AsyncClient(trust_env=False, timeout=self.timeout_seconds) as transport:
            with genai.Client(
                api_key=self._api_key, vertexai=False,
                http_options=types.HttpOptions(
                    timeout=int(self.timeout_seconds * 1000),
                    retry_options=types.HttpRetryOptions(attempts=1),
                    httpx_async_client=transport,
                ),
            ) as client:
                async with client.aio as session:
                    response = await session.models.generate_content(
                        model=self.model,
                        contents=json.dumps(package, ensure_ascii=True),
                        config=types.GenerateContentConfig(
                            system_instruction=SYSTEM_INSTRUCTION,
                            response_mime_type="application/json",
                            response_json_schema=Interpretation.model_json_schema(),
                            max_output_tokens=4096,
                        ),
                    )
        return response.text

    async def interpret(self, package: dict) -> Interpretation | None:
        if not self._api_key:
            return None
        for attempt in range(2):
            try:
                async with asyncio.timeout(self.timeout_seconds):
                    text = await self._generate(package)
                return Interpretation.model_validate_json(text) if text and len(text) <= 12_000 else None
            except (TimeoutError, httpx.TransportError):
                pass
            except errors.APIError as exc:
                if exc.code not in (408, 429, 500, 502, 503, 504):
                    return None
            except (ValidationError, ValueError):
                return None
            if attempt == 0:
                await asyncio.sleep(0.25 * 2 ** attempt)
        return None
