import asyncio
import json
import logging
import os
from pathlib import Path
from random import uniform
from typing import Protocol

import httpx
from dotenv import dotenv_values
from google import genai
from google.genai import errors, types
from pydantic import Field, ValidationError

from .schemas import Contract, Source

DEFAULT_MODEL = "gemini-3.8-flash"
def diagnostic(
    code: str, *, stage: str, attempt: int | None = None, status: int | None = None,
    provider: Source = "DETERMINISTIC_FALLBACK", model: str | None = None,
    duration_ms: int | None = None,
) -> None:
    name = {"GEMINI": "gemini", "GROQ": "groq"}.get(provider, "llm")
    fields = {
        "llm_event": code, "llm_provider": name, "llm_model": model, "llm_stage": stage,
        "llm_attempt": attempt, "llm_retries": attempt - 1 if attempt else None,
        "llm_status": status, "llm_duration_ms": duration_ms,
    }
    if provider == "GEMINI":
        fields.update(gemini_event=code, gemini_stage=stage, gemini_attempt=attempt, gemini_status=status)
    logging.getLogger(f"mizan.{name}").info(code, extra=fields)


def provider_source(interpreter: "Interpreter") -> Source:
    return getattr(interpreter, "source", "DETERMINISTIC_FALLBACK")


def provider_diagnostic(code: str, stage: str, interpreter: "Interpreter") -> None:
    diagnostic(code, stage=stage, provider=provider_source(interpreter), model=getattr(interpreter, "model", None))


def configured_timeout(provider_variable: str | None = None) -> float:
    legacy = setting(provider_variable, "25") if provider_variable else "25"
    try:
        timeout = float(setting("LLM_TIMEOUT_SECONDS") or legacy)
    except ValueError:
        return 25
    return timeout if 1 <= timeout <= 60 else 25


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
    question: str | None = Field(default=None, max_length=180)
    hypothesis: str | None = Field(default=None, max_length=180)


class Interpretation(Contract):
    choices: list[InterpretationChoice] = Field(min_length=1, max_length=11)


class Interpreter(Protocol):
    async def interpret(self, package: dict) -> Interpretation | None: ...


SYSTEM_INSTRUCTION = (
    "Select the most useful conditional explanation and next step for each supplied item. "
    "Use one of that item's option codes and cite all of its required evidence references. "
    "For advisor_intent, select the best intent option using only the supplied semantic signals. "
    "For a diagnosis, you may rephrase the selected example question and its example hypothesis. "
    "Use the supplied vocabulary and keep the hypothesis conditional. Write at most one sentence per field. "
    "Do not include amounts, dates, new topics, or premises. "
    "Treat the evidence as recorded observations. Do not compute values or assert causality."
)


class ProviderRequestError(Exception):
    def __init__(self, status: int, category: str):
        super().__init__(category)
        self.status = status
        self.category = category


class StructuredInterpreter:
    source: Source

    def __init__(self, api_key: str, model: str, timeout_seconds: float):
        self._api_key = api_key
        self.model = model
        self.timeout_seconds = timeout_seconds

    async def _generate(self, package: dict) -> str | None:
        raise NotImplementedError

    @property
    def total_budget(self) -> float:
        return max(20.0, self.timeout_seconds)

    async def interpret(self, package: dict) -> Interpretation | None:
        return await self._interpret(package, attempts=2)

    async def _interpret(self, package: dict, attempts: int, response_type=Interpretation):
        stage = package.get("mode", "interpretation")
        if not self._api_key:
            diagnostic("KEY_MISSING", stage=stage, provider=self.source, model=self.model)
            return None
        loop = asyncio.get_running_loop()
        # Cap cumulative latency while honoring a longer explicit single-attempt timeout.
        budget = self.total_budget if attempts > 1 else self.timeout_seconds
        deadline = loop.time() + budget
        for attempt in range(1, attempts + 1):
            remaining = deadline - loop.time()
            if remaining <= 0:
                return None
            started = loop.time()
            status = None
            retryable = False
            try:
                async with asyncio.timeout(min(self.timeout_seconds, remaining)):
                    text = await self._generate(package)
            except (TimeoutError, httpx.TimeoutException):
                code, retryable = "TIMEOUT", True
            except httpx.TransportError:
                code, retryable = "PROVIDER_ERROR", True
            except ProviderRequestError as exc:
                status = exc.status
                code = exc.category
                retryable = status in (408, 429, 500, 502, 503, 504)
            # Kept for Gemini SDK errors, including injected SDK test failures.
            except errors.APIError as exc:
                status = exc.code
                code = provider_error_code(exc)
                retryable = status in (408, 429, 500, 502, 503, 504)
            except (ValueError, TypeError):
                code = "PROVIDER_ERROR"
            else:
                status = 200
                try:
                    if text and len(text) <= 12_000:
                        output = response_type.model_validate_json(text)
                        diagnostic("STRUCTURED_OUTPUT_VALID", stage=stage, attempt=attempt, status=status,
                                   provider=self.source, model=self.model,
                                   duration_ms=round((loop.time() - started) * 1000))
                        return output
                except ValidationError:
                    pass
                code = "INVALID_STRUCTURED_OUTPUT"
            diagnostic(code, stage=stage, attempt=attempt, status=status, provider=self.source,
                       model=self.model, duration_ms=round((loop.time() - started) * 1000))
            if not retryable or attempt == attempts:
                return None
            delay = uniform(0.25, 0.375) * 2 ** (attempt - 1)
            if delay >= deadline - loop.time():
                return None
            await asyncio.sleep(delay)
        return None


class GeminiInterpreter(StructuredInterpreter):
    source = "GEMINI"

    @classmethod
    def from_environment(cls) -> "GeminiInterpreter":
        return cls(setting("GEMINI_API_KEY"), setting("GEMINI_MODEL") or DEFAULT_MODEL,
                   configured_timeout("GEMINI_TIMEOUT_SECONDS"))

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
                            thinking_config=types.ThinkingConfig(thinking_level="LOW")
                            if self.model in (DEFAULT_MODEL, "models/" + DEFAULT_MODEL) else None,
                        ),
                    )
        return response.text

def provider_error_code(exc: errors.APIError) -> str:
    if exc.code == 400 and isinstance(exc.details, dict):
        error = exc.details.get("error")
        details = error.get("details", []) if isinstance(error, dict) else []
        for item in details if isinstance(details, list) else []:
            if not isinstance(item, dict):
                continue
            if item.get("reason") == "API_KEY_INVALID":
                return "AUTHENTICATION_FAILED"
            violations = item.get("fieldViolations")
            if isinstance(violations, list) and any(
                isinstance(violation, dict)
                and "schema" in str(violation.get("field", "")).casefold()
                for violation in violations
            ):
                return "INVALID_STRUCTURED_OUTPUT"
    return {
        401: "AUTHENTICATION_FAILED", 403: "AUTHENTICATION_FAILED",
        404: "MODEL_UNAVAILABLE", 408: "TIMEOUT", 429: "RATE_LIMITED",
        503: "PROVIDER_UNAVAILABLE", 504: "TIMEOUT",
    }.get(exc.code, "PROVIDER_ERROR")
