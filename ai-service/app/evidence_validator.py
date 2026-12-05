from .llm_client import Interpretation, InterpretationChoice, Interpreter, provider_diagnostic
from .schemas import Evidence


def index_evidence(evidence: list[Evidence]) -> dict[str, Evidence]:
    index = {item.evidence_id: item for item in evidence}
    if len(index) != len(evidence):
        raise ValueError("Duplicate deterministic evidence references")
    return index


def validate_choices(
    output: Interpretation | None, supported: dict[str, dict[str, set[str]]],
) -> dict[str, str]:
    """Accept only exact, pre-approved option and evidence combinations."""
    if output is None:
        return {}
    result = {}
    for choice in output.choices:
        required = supported.get(choice.item, {}).get(choice.option)
        if choice.item in result or required is None:
            return {}
        if set(choice.evidence_refs) != required or len(choice.evidence_refs) != len(required):
            return {}
        result[choice.item] = choice.option
    return result if result.keys() == supported.keys() else {}


async def verified_choices(interpreter: Interpreter, package: dict, supported: dict) -> dict[str, InterpretationChoice]:
    stage = package["mode"]
    provider_diagnostic("PROVIDER_SELECTED", stage, interpreter)
    output = await interpreter.interpret(package)
    selected = validate_choices(output, supported)
    if selected:
        provider_diagnostic("SUCCESS", stage, interpreter)
        return {choice.item: choice for choice in output.choices}
    if output is not None:
        provider_diagnostic("EVIDENCE_VALIDATION_FAILED", stage, interpreter)
    provider_diagnostic("FALLBACK_USED", stage, interpreter)
    return {}
