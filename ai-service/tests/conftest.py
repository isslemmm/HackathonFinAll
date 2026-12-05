import json
from pathlib import Path

import pytest

from app.llm_client import Interpretation, InterpretationChoice
from app.main import app, configured_interpreter

FIXTURE = Path(__file__).parents[1] / "fixtures" / "fictional_monitor_request.json"


class FakeInterpreter:
    def __init__(self, use_provider=False):
        self.packages = []
        self.use_provider = use_provider

    async def interpret(self, package):
        self.packages.append(package)
        if self.use_provider:
            choices = []
            for item in package["items"]:
                option, refs = next(iter(item["options"].items()))
                choices.append(InterpretationChoice(item=item["item"], option=option, evidence_refs=refs))
            return Interpretation(choices=choices)
        return None


@pytest.fixture
def example():
    return json.loads(FIXTURE.read_text())


@pytest.fixture
def fake_provider(monkeypatch):
    fake = FakeInterpreter()
    monkeypatch.setenv("MIZAN_INTERNAL_API_KEY", "fictional-test-key-not-for-deployment")
    monkeypatch.setenv("MIZAN_PATTERN_THRESHOLDS", "{}")
    app.dependency_overrides[configured_interpreter] = lambda: fake
    yield fake
    app.dependency_overrides.pop(configured_interpreter, None)
