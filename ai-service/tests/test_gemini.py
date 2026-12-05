import asyncio
import json
import os

import pytest
import httpx
from google.genai import errors

from app.evidence_validator import validate_choices
from app.financial_patterns import PatternThresholds
from app.health_monitor import monitor
from app.llm_client import GeminiInterpreter, Interpretation, InterpretationChoice, setting
from app.schemas import MonitorRequest

VALID = '{"choices":[{"item":"i0","option":"review","evidence_refs":["e0"]}]}'
SUPPORTED = {"i0": {"review": {"e0"}}}


def test_missing_api_key(monkeypatch):
    monkeypatch.setenv("GEMINI_API_KEY", "")
    client = GeminiInterpreter.from_environment()

    async def unexpected(_):
        pytest.fail("Missing key must not call Gemini")

    monkeypatch.setattr(client, "_generate", unexpected)
    assert asyncio.run(client.interpret({})) is None


@pytest.mark.parametrize("payload", [
    "malformed JSON",
    '{"choices":[{"item":"i0","option":"review","evidence_refs":["e0"],"amount":999999}]}',
    '{"choices":[{"item":"i0","option":123,"evidence_refs":["e0"]}]}',
])
def test_invalid_provider_payload(monkeypatch, payload):
    client = GeminiInterpreter("fictional", "test-model", 1)

    async def invalid(_):
        return payload

    monkeypatch.setattr(client, "_generate", invalid)
    assert asyncio.run(client.interpret({})) is None


@pytest.mark.parametrize(("option", "refs"), [
    ("observe amount 999999", ["e0"]),
    ("review", ["e999999"]),
    ("review", ["e0", "e0"]),
])
def test_unverified_options_or_refs_are_rejected(option, refs):
    result = Interpretation(choices=[InterpretationChoice(item="i0", option=option, evidence_refs=refs)])
    assert validate_choices(result, SUPPORTED) == {}


@pytest.mark.parametrize("failure", ["timeout", "rate_limit", "unavailable"])
def test_retry_policy(monkeypatch, failure):
    tries = []

    async def generate(_):
        tries.append(failure)
        if failure == "timeout":
            await asyncio.Event().wait()
        if failure == "rate_limit" and len(tries) == 1:
            raise errors.ClientError(429, {"error": {"message": "sensitive provider response"}})
        if failure == "unavailable":
            raise errors.ClientError(404, {"error": {"message": "sensitive provider response"}})
        return VALID

    client = GeminiInterpreter("fictional", "test-model", 0.01)
    monkeypatch.setattr(client, "_generate", generate)
    result = asyncio.run(client.interpret({}))
    assert len(tries) == (1 if failure == "unavailable" else 2)
    assert (validate_choices(result, SUPPORTED) == {"i0": "review"}) == (failure == "rate_limit")


def test_sdk_request_and_valid_structured_response(monkeypatch):
    real_async_client = httpx.AsyncClient
    calls = []

    def reply(request):
        sent = json.loads(request.content)
        calls.append(sent)
        assert sent["generationConfig"]["responseMimeType"] == "application/json"
        assert "responseJsonSchema" in sent["generationConfig"]
        assert request.url.path.endswith("models/gemini-3.8-flash:generateContent")
        return httpx.Response(200, json={
            "candidates": [{"content": {"role": "model", "parts": [{"text": VALID}]}}],
        })

    def client(**kwargs):
        return real_async_client(transport=httpx.MockTransport(reply), **kwargs)

    monkeypatch.setattr(httpx, "AsyncClient", client)
    provider = GeminiInterpreter("fictional", "gemini-3.8-flash", 1)
    result = asyncio.run(provider.interpret({"items": []}))
    assert validate_choices(result, SUPPORTED) == {"i0": "review"}
    assert len(calls) == 1


@pytest.mark.skipif(os.getenv("MIZAN_RUN_LIVE_GEMINI") != "1", reason="opt-in real Gemini request")
def test_live_gemini_structured_output(example):
    client = GeminiInterpreter.from_environment()
    if not setting("GEMINI_API_KEY"):
        pytest.skip("Gemini key is not configured")
    # Reuse the production evidence packaging and validation with one dashboard item.
    # The manual probe disables application retries so this sends at most one request.
    async def once(package):
        async with asyncio.timeout(client.timeout_seconds):
            payload = await client._generate(package)
        return Interpretation.model_validate_json(payload)

    class SingleRequestInterpreter:
        async def interpret(self, package):
            try:
                return await once(package)
            except (errors.APIError, TimeoutError, ValueError, TypeError, httpx.TransportError) as exc:
                code = getattr(exc, "code", None)
                raise pytest.fail.Exception(
                    f"Live Gemini request failed ({type(exc).__name__}, status {code})", pytrace=False,
                ) from None

    request = MonitorRequest.model_validate({**example, "max_insights": 1})
    result = asyncio.run(monitor(request, PatternThresholds(), SingleRequestInterpreter()))
    assert result.insights[0].generation_source == "GEMINI", "Live model did not return an allowed evidence-linked selection"
