from .financial_patterns import PatternThresholds
from .financial_reasoning import DRIVER_CODES, analyze, build_insights
from .financial_response import FinancialResponseComposer
from .llm_client import Interpreter, diagnostic
from .schemas import MonitorRequest, MonitorResponse


async def monitor(
    request: MonitorRequest, thresholds: PatternThresholds, interpreter: Interpreter,
) -> MonitorResponse:
    context, language = request.context, request.language
    analysis = analyze(context, language, thresholds)
    selected = []
    expense_movement_selected = False
    for pattern in analysis.patterns:
        if pattern.pattern_code in DRIVER_CODES:
            if expense_movement_selected:
                continue
            expense_movement_selected = True
        selected.append(pattern)
        if len(selected) >= request.max_insights:
            break
    insights = await build_insights(analysis, selected, context, language, interpreter)
    composer = FinancialResponseComposer(language, context.current.period, analysis.evidence)
    summary = composer.cashflow()
    summary += composer.phrase(
        " Le résultat décrit les mouvements enregistrés. Le bénéfice et les liquidités disponibles restent à établir.",
        " This describes recorded movements. Profit and available cash still need separate evidence.",
    )
    top = insights[0] if insights else None
    if not insights:
        diagnostic("FALLBACK_USED", stage="monitor_no_patterns")
    return MonitorResponse(
        summary=summary, insights=insights, detected_patterns=analysis.patterns,
        evidence=analysis.evidence, limitations=analysis.limitations,
        clarifying_question=top.clarifying_question if top else None,
        suggested_next_action=top.recommended_actions[0].text if top else None,
    )
