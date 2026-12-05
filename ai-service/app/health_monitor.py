from .financial_analytics import current_evidence
from .financial_patterns import PatternThresholds
from .financial_reasoning import COMPARISON_CODES, analyze, build_insights, localize
from .llm_client import Interpreter
from .schemas import MonitorRequest, MonitorResponse


async def monitor(
    request: MonitorRequest, thresholds: PatternThresholds, interpreter: Interpreter,
) -> MonitorResponse:
    context, language = request.context, request.language
    analysis = analyze(context, language, thresholds)
    selected = []
    comparison_selected = False
    for pattern in analysis.patterns:
        if pattern.pattern_code in COMPARISON_CODES:
            if comparison_selected:
                continue
            comparison_selected = True
        selected.append(pattern)
        if len(selected) >= request.max_insights:
            break
    insights = await build_insights(analysis, selected, context, language, interpreter)
    flow = current_evidence(analysis.evidence, context.current, "net_flow_change")
    if flow:
        summary = localize(language, (
            ("Le flux net enregistré recule.", "Recorded net cash flow declined.") if flow[0].value < 0 else
            ("Le flux net enregistré s’améliore.", "Recorded net cash flow improved.") if flow[0].value > 0 else
            ("Le flux net enregistré est stable sur la comparaison.", "Recorded net cash flow was unchanged in the comparison.")
        ))
    else:
        summary = localize(language, (
            "Le diagnostic porte sur les écritures disponibles pour la période.",
            "The diagnosis covers the records available for this period.",
        ))
    top = insights[0] if insights else None
    if top and not summary.startswith(top.title):
        summary += f" {top.diagnosis}"
    return MonitorResponse(
        summary=summary, insights=insights, detected_patterns=analysis.patterns,
        evidence=analysis.evidence, limitations=analysis.limitations,
        clarifying_question=top.clarifying_question if top else None,
        suggested_next_action=top.recommended_actions[0].text if top else None,
    )
