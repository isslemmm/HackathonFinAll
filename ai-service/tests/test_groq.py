import asyncio
import json
import os

import httpx
import pytest

from app.financial_patterns import PatternThresholds
from app.groq_provider import DEFAULT_GROQ_MODEL, GroqInterpreter
from app.health_monitor import monitor
from app.llm_client import GeminiInterpreter, setting
from app.main import configured_interpreter
from app.schemas import MonitorRequest
from test_internal_api import ask, post


@pytest.fixture
def groq_settings(monkeypatch):
    monkeypatch.setenv("LLM_PROVIDER", "groq")
    monkeypatch.setenv("GROQ_API_KEY", "test-only-placeholder")
    monkeypatch.setenv("GROQ_MODEL", DEFAULT_GROQ_MODEL)
    monkeypatch.setenv("LLM_TIMEOUT_SECONDS", "25")
    monkeypatch.setenv("MIZAN_PATTERN_THRESHOLDS", "{}")


def mock_transport(monkeypatch, handler):
    original = httpx.AsyncClient

    def client(**kwargs):
        kwargs.setdefault("transport", httpx.MockTransport(handler))
        return original(**kwargs)

    monkeypatch.setattr(httpx, "AsyncClient", client)


def completion(request, mutate=None):
    body = json.loads(request.content)
    assert request.url.host == "api.groq.com"
    assert body["model"] == DEFAULT_GROQ_MODEL
    schema = body["response_format"]["json_schema"]
    assert schema["strict"] is True
    row = schema["schema"]["properties"]["choices"]["items"]
    assert set(row["required"]) == set(row["properties"]) and row["additionalProperties"] is False
    package = json.loads(body["messages"][1]["content"])
    choices = []
    for item in package["items"]:
        option, refs = next(iter(item["options"].items()))
        choices.append({"item": item["item"], "option": option, "evidence_refs": refs,
                        "question": None, "hypothesis": None})
    content = {"choices": choices}
    if mutate:
        content = mutate(content)
    return httpx.Response(200, json={"choices": [{
        "finish_reason": "stop", "message": {"content": json.dumps(content) if isinstance(content, dict) else content},
    }]})


def test_selection_default_groq_and_explicit_gemini(groq_settings, monkeypatch):
    monkeypatch.delenv("LLM_PROVIDER")
    monkeypatch.setattr("app.main.setting", lambda name, default="": default)
    provider = configured_interpreter()
    assert isinstance(provider, GroqInterpreter)
    assert provider.model == DEFAULT_GROQ_MODEL and provider.timeout_seconds == 25
    monkeypatch.setattr("app.main.setting", lambda *_: "gemini")
    assert isinstance(configured_interpreter(), GeminiInterpreter)


def test_missing_key_does_not_try_gemini(example, groq_settings, monkeypatch, caplog):
    monkeypatch.setenv("GROQ_API_KEY", "")
    monkeypatch.setenv("GEMINI_API_KEY", "test-only-gemini")
    mock_transport(monkeypatch, lambda _: pytest.fail("No provider should be called"))
    with caplog.at_level("INFO", logger="mizan"):
        result = post("monitor/analyze", example).json()
    assert {row["generation_source"] for row in result["insights"]} == {"DETERMINISTIC_FALLBACK"}
    assert any(r.llm_event == "KEY_MISSING" and r.llm_provider == "groq" for r in caplog.records)


@pytest.mark.parametrize(("status", "event", "attempts"), [
    (400, "INVALID_STRUCTURED_OUTPUT", 1), (429, "RATE_LIMITED", 2), (503, "PROVIDER_UNAVAILABLE", 2),
    (None, "TIMEOUT", 2),
])
def test_groq_error_classification(groq_settings, monkeypatch, caplog, status, event, attempts):
    calls = []

    def handler(request):
        calls.append(request.url.host)
        if status is None:
            raise httpx.ReadTimeout("no response", request=request)
        return httpx.Response(status, json={"error": {"message": "private example schema rejection"}})

    mock_transport(monkeypatch, handler)
    with caplog.at_level("INFO", logger="mizan"):
        assert asyncio.run(configured_interpreter().interpret({"mode": "test"})) is None
    assert calls == ["api.groq.com"] * attempts
    assert [row.llm_event for row in caplog.records] == [event] * attempts
    assert all(row.llm_status == status for row in caplog.records)
    assert "private example" not in caplog.text


@pytest.mark.parametrize(("mutation", "event"), [
    (lambda _: "{", "INVALID_STRUCTURED_OUTPUT"),
    (lambda _: {"choices": [{"item": "i0", "option": "impossible", "evidence_refs": ["wrong"]}]},
     "EVIDENCE_VALIDATION_FAILED"),
])
def test_invalid_groq_output_runs_fallback(example, groq_settings, monkeypatch, caplog, mutation, event):
    mock_transport(monkeypatch, lambda request: completion(request, mutation))
    with caplog.at_level("INFO", logger="mizan"):
        result = post("monitor/analyze", {**example, "max_insights": 1}).json()
    assert result["insights"][0]["generation_source"] == "DETERMINISTIC_FALLBACK"
    assert event in caplog.text and "FALLBACK_USED" in caplog.text
    assert "1,700 DT" in result["summary"]
    advisor = ask(example, "Why did my cash flow fall?").json()
    assert advisor["generation_source"] == "DETERMINISTIC_FALLBACK"
    assert advisor["interpretation_status"] == "FALLBACK"


def test_groq_monitor_advisor_and_scenarios(example, groq_settings, monkeypatch, caplog):
    mock_transport(monkeypatch, completion)
    with caplog.at_level("INFO", logger="mizan"):
        result = post("monitor/analyze", example).json()
        assert {insight["generation_source"] for insight in result["insights"]} == {"GROQ"}
        assert "89.47%" in result["summary"] and "17.14%" in result["insights"][1]["diagnosis"]
        diagnosis = ask(example, "Why did my cash flow fall?").json()
        assert diagnosis["generation_source"] == "GROQ" and "1,700 DT" in diagnosis["answer"]
        assert diagnosis["interpretation_status"] == "ACCEPTED"
        scenario = ask(example, "What if sales decreased by 15%?").json()
        assert scenario["generation_source"] == "DETERMINISTIC_FALLBACK" and "1,165 DT" in scenario["answer"]
        assert scenario["interpretation_status"] == "NOT_REQUESTED"
        equipment = ask(example, "Should I buy a machine for 2,000 TND?").json()
        assert equipment["generation_source"] == "DETERMINISTIC_FALLBACK" and "380 DT" in equipment["answer"]
    assert any(r.llm_event == "SUCCESS" and r.llm_provider == "groq" for r in caplog.records)


@pytest.mark.skipif(os.getenv("MIZAN_RUN_LIVE_GROQ") != "1", reason="opt-in real Groq request")
def test_live_groq_financial_interpretation(example, caplog):
    if not setting("GROQ_API_KEY"):
        pytest.skip("Groq key is not configured")
    provider = GroqInterpreter.from_environment()

    class SingleAttempt:
        source = provider.source
        model = provider.model

        async def interpret(self, package):
            return await provider._interpret(package, attempts=1)

    request = MonitorRequest.model_validate({**example, "language": "en"})
    with caplog.at_level("INFO", logger="mizan"):
        result = asyncio.run(monitor(request, PatternThresholds(), SingleAttempt()))
    events = [(r.llm_event, r.llm_status) for r in caplog.records if r.name == "mizan.groq"]
    assert ("STRUCTURED_OUTPUT_VALID", 200) in events, events
    assert len(result.insights) == 3
    assert {row.generation_source for row in result.insights} == {"GROQ"}, events
    assert "89.47%" in result.summary and "1,700 DT" in result.summary
