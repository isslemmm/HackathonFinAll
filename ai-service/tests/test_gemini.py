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
def test_live_gemini_structured_output(example, caplog):
    client = GeminiInterpreter.from_environment()
    if not setting("GEMINI_API_KEY"):
        pytest.skip("Gemini key is not configured")

    class SingleRequestInterpreter:
        source = "GEMINI"

        async def interpret(self, package):
            return await client._interpret(package, attempts=1)

    request = MonitorRequest.model_validate({**example, "max_insights": 1, "language": "fr"})
    with caplog.at_level("INFO", logger="mizan.gemini"):
        result = asyncio.run(monitor(request, PatternThresholds(), SingleRequestInterpreter()))
    events = [
        f"{record.gemini_event} (status {record.gemini_status})"
        for record in caplog.records if record.name == "mizan.gemini"
    ]
    assert result.insights[0].generation_source == "GEMINI", ", ".join(events)


@pytest.mark.parametrize(("status", "event"), [
    (401, "AUTHENTICATION_FAILED"), (404, "MODEL_UNAVAILABLE"), (429, "RATE_LIMITED"),
    (503, "PROVIDER_UNAVAILABLE"), (504, "TIMEOUT"), (400, "PROVIDER_ERROR"),
])
def test_gemini_diagnostics_do_not_log_provider_messages(monkeypatch, caplog, status, event):
    client = GeminiInterpreter("fictional", "test-model", 1)

    async def fail(_):
        raise errors.ClientError(status, {"error": {"message": "raw provider data, fictional-key"}})

    monkeypatch.setattr(client, "_generate", fail)
    with caplog.at_level("INFO", logger="mizan.gemini"):
        assert asyncio.run(client._interpret({"mode": "test"}, attempts=1)) is None
    assert [(record.gemini_event, record.gemini_status) for record in caplog.records] == [(event, status)]
    assert "fictional-key" not in caplog.text


def test_invalid_gemini_clarification_is_replaced(example, caplog):
    class FabricatedProvider:
        source = "GEMINI"

        async def interpret(self, package):
            item, = package["items"]
            option, refs = next(iter(item["options"].items()))
            return Interpretation(choices=[
                InterpretationChoice(item=item["item"], option=option, evidence_refs=refs,
                                     question="Did you pay 99,999 DT?"),
            ])

    request = MonitorRequest.model_validate({**example, "max_insights": 1})
    with caplog.at_level("INFO", logger="mizan.gemini"):
        result = asyncio.run(monitor(request, PatternThresholds(), FabricatedProvider()))
    assert "99,999" not in result.model_dump_json()
    assert result.clarifying_question == "Did you purchase more units than in the previous period?"
    assert "EVIDENCE_VALIDATION_FAILED" in caplog.text


@pytest.mark.parametrize(("details", "event"), [
    ([{"reason": "API_KEY_INVALID"}], "AUTHENTICATION_FAILED"),
    ([{"fieldViolations": [{"field": "generation_config.response_json_schema"}]}], "INVALID_STRUCTURED_OUTPUT"),
])
def test_gemini_structured_bad_request_codes(details, event):
    from app.llm_client import provider_error_code

    error = errors.ClientError(400, {"error": {"message": "private payload", "details": details}})
    assert provider_error_code(error) == event


@pytest.mark.parametrize(("wording", "accepted"), [
    ("A restock could explain part of the one-off change.", True),
    ("A one-off restock explains the change.", False),
    ("A one-off restock could explain 999 DT of the change.", False),
])
def test_gemini_hypothesis_stays_conditional_and_numeric_free(example, wording, accepted):
    class HypothesisProvider:
        async def interpret(self, package):
            item, = package["items"]
            option, refs = next(iter(item["options"].items()))
            return Interpretation(choices=[
                InterpretationChoice(item=item["item"], option=option, evidence_refs=refs, hypothesis=wording),
            ])

    request = MonitorRequest.model_validate({**example, "max_insights": 1})
    result = asyncio.run(monitor(request, PatternThresholds(), HypothesisProvider()))
    hypothesis = result.insights[0].hypotheses[0].text
    assert (hypothesis == wording) == accepted
    assert result.insights[0].hypotheses[0].evidence_refs


def test_503_retries_with_jitter(monkeypatch, caplog):
    client = GeminiInterpreter("fictional", "test-model", 1)
    attempts, pauses = [], []

    async def generate(_):
        attempts.append(1)
        if len(attempts) == 1:
            raise errors.ServerError(503, {"error": {"message": "provider unavailable"}})
        return VALID

    async def sleep(delay):
        pauses.append(delay)

    monkeypatch.setattr(client, "_generate", generate)
    monkeypatch.setattr(asyncio, "sleep", sleep)
    with caplog.at_level("INFO", logger="mizan.gemini"):
        result = asyncio.run(client.interpret({}))
    assert validate_choices(result, SUPPORTED) == {"i0": "review"}
    assert len(attempts) == 2 and len(pauses) == 1
    assert 0.25 <= pauses[0] <= 0.375
    assert caplog.records[0].gemini_event == "PROVIDER_UNAVAILABLE"


def test_retry_respects_remaining_budget(monkeypatch):
    client = GeminiInterpreter("fictional", "test-model", 19.75)
    remaining_timeouts = []
    timeout_context = asyncio.timeout

    async def run():
        loop = asyncio.get_running_loop()
        original_time = loop.time
        elapsed = 0

        async def generate(_):
            nonlocal elapsed
            if len(remaining_timeouts) == 1:
                elapsed += 19.5
                raise errors.ServerError(503, {"error": {"message": "provider unavailable"}})
            return VALID

        async def sleep(delay):
            nonlocal elapsed
            elapsed += delay

        def timeout(value):
            remaining_timeouts.append(value)
            return timeout_context(value)

        monkeypatch.setattr(loop, "time", lambda: original_time() + elapsed)
        monkeypatch.setattr(client, "_generate", generate)
        monkeypatch.setattr(asyncio, "sleep", sleep)
        monkeypatch.setattr(asyncio, "timeout", timeout)
        monkeypatch.setattr("app.llm_client.uniform", lambda *_: 0.25)
        return await client.interpret({})

    assert validate_choices(asyncio.run(run()), SUPPORTED) == {"i0": "review"}
    assert remaining_timeouts[0] == 19.75
    assert 0 < remaining_timeouts[1] <= 0.25
