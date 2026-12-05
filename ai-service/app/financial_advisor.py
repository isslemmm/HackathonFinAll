import re
import unicodedata
from decimal import Decimal
from typing import Literal

from pydantic import ValidationError

from .evidence_validator import index_evidence, validate_choices
from .financial_analytics import current_evidence
from .financial_patterns import PatternThresholds
from .financial_reasoning import (
    GUIDANCE, analyze, build_insights, insight_id, localize, observed,
)
from .llm_client import Interpreter
from .scenario_simulator import ScenarioUnavailable, simulate_scenario
from .schemas import AdvisorRequest, AdvisorResponse, Language, ScenarioRequest, Statement

Intent = Literal["scenario", "liquidity", "documentation", "anomaly", "stability", "expense", "revenue", "flow"]
INTENTS: dict[Intent, str] = {
    "scenario": r"\b(?:what if|what would happen|scenario|hypothe[sth]\w*|et si|que se passerait|simul\w*)\b",
    "liquidity": r"\b(?:afford|available cash|cash balance|profit\w*|solven\w*|creditworthy|eligible|eligib\w*|liquidit\w*|solde|benefice|puis-je acheter|puis-je financer)\b",
    "documentation": r"\b(?:document\w*|records?|receipt\w*|justific\w*|facture\w*|financing|financement)\b",
    "anomaly": r"\b(?:anomal\w*|unusual|outlier\w*|atypiqu\w*|duplicate\w*|doublon\w*|exceptional\w*|exceptionnel\w*)\b",
    "stability": r"\b(?:stabl\w*|stabil\w*|volatil\w*|irregular\w*|irreguli\w*|varia(?:ble|bilite)|trend\w*|tendance\w*)\b",
    "flow": r"\b(?:cash\s*flow|net flow|flux|tresorerie)\b",
    "expense": r"\b(?:expense\w*|cost\w*|spend\w*|stock\w*|rent|depen[ds]\w*|loyer|achats?)\b",
    "revenue": r"\b(?:revenu\w*|sales|turnover|recette\w*|ventes?|chiffre d.affaires)\b",
}
# Match documented, single-variable scenarios. Explicit structured input supports other categories.
CATEGORY_WORDS = {
    "rent": r"\b(?:rent|loyer)\b",
    "stock_purchases": r"\b(?:stock purchases|inventory purchases|achats? de stock|reapprovisionnement)\b",
    "equipment": r"\b(?:equipment|equipement|machine)\b",
}
AMOUNT = re.compile(r"(?<![\d.,+\-])(\d{1,12}(?:[.,]\d{1,4})?)\s*(%|tnd\b|dt\b|dinars?\b)")
UP = r"\b(?:increas\w*|ris\w*|rose|grew|grows?|augment\w*|hausse|add\w*|ajout\w*)\b"
DOWN = r"\b(?:decreas\w*|fell|fall\w*|drop\w*|reduc\w*|declin\w*|baiss\w*|diminu\w*|recul\w*)\b"


def normalize(text: str) -> str:
    return "".join(char for char in unicodedata.normalize("NFKD", text.casefold()) if not unicodedata.combining(char))


def classify(question: str) -> Intent | None:
    return next((intent for intent, pattern in INTENTS.items() if re.search(pattern, question)), None)


def parse_scenario(question: str, categories: set[str]) -> ScenarioRequest | None:
    amounts = list(AMOUNT.finditer(question))
    if len(amounts) != 1:
        return None
    match = amounts[0]
    number, unit = match.groups()
    # Group separators in natural-language amounts are ambiguous. Request structured input instead.
    if re.search(r"\d[ \u00a0\u202f]+$", question[:match.start()]) or (
        unit != "%" and re.fullmatch(r"[1-9]\d{0,2},\d{3}", number)
    ):
        return None
    up, down = bool(re.search(UP, question)), bool(re.search(DOWN, question))
    categories_mentioned = [category for category, pattern in CATEGORY_WORDS.items() if re.search(pattern, question)]
    revenue = bool(re.search(INTENTS["revenue"], question))
    if revenue + len(categories_mentioned) != 1:
        return None
    category = categories_mentioned[0] if categories_mentioned else None
    value = Decimal(number.replace(",", "."))
    one_time = category == "equipment" and bool(re.search(r"\b(?:one-time|one off|ponctuel\w*|planned|prevu\w*)\b", question))
    if one_time and unit != "%" and not down:
        target, category = "one_time_expense", None
    elif up == down:
        return None
    elif revenue:
        target = "revenue"
    else:
        target = "expense_category"
        if category == "stock_purchases" and "stock" in categories and category not in categories:
            category = "stock"
    if down:
        value = -value
    if unit != "%" and value * 1000 != (value * 1000).to_integral_value():
        return None
    try:
        return ScenarioRequest(target=target, category=category, change_percent=value if unit == "%" else None,
                               change_millimes=int(value * 1000) if unit != "%" else None)
    except ValidationError:
        return None


COVERED: dict[str, tuple[tuple[str, ...], tuple[str, ...], tuple[str, str]]] = {
    "flow": (
        ("CASHFLOW_COMPRESSION", "PERSISTENT_NEGATIVE_CASHFLOW", "REVENUE_EXPENSE_DIVERGENCE", "EXPENSE_GROWTH_PRESSURE"),
        ("revenue", "expenses", "net_flow", "net_flow_change", "revenue_change", "expenses_change",
         "expense_to_revenue_pct", "negative_flow_streak"),
        ("Voici le flux net enregistré et ses composantes.", "Here is the recorded net flow and its components."),
    ),
    "revenue": (
        ("REVENUE_VOLATILITY", "REVENUE_EXPENSE_DIVERGENCE"),
        ("revenue", "revenue_change", "revenue_change_pct", "revenue_decline_streak", "revenue_variability_pct"),
        ("Voici les recettes enregistrées et les comparaisons disponibles.", "Here are recorded revenues and available comparisons."),
    ),
    "stability": (
        ("REVENUE_VOLATILITY", "PERSISTENT_NEGATIVE_CASHFLOW"),
        ("revenue", "net_flow", "comparable_period_count", "net_flow_stddev", "revenue_variability_pct", "revenue_decline_streak"),
        ("La variabilité décrit les écritures sur les périodes comparables.",
         "Variability describes the records across comparable periods."),
    ),
    "expense": (
        ("EXPENSE_GROWTH_PRESSURE", "EXPENSE_SPIKE", "RECURRING_COST_PRESSURE", "EXPENSE_CONCENTRATION"),
        ("expenses", "expenses_change", "category_expenses", "category_expense_change",
         "expense_increase_contribution_pct", "expense_share_pct", "unallocated_expense_change"),
        ("Voici les dépenses enregistrées et les contributions calculables.", "Here are recorded expenses and their calculable contributions."),
    ),
    "documentation": (
        ("DOCUMENTATION_GAP", "INCOMPLETE_FINANCIAL_HISTORY"),
        ("transaction_count", "documented_count", "documented_share_pct", "longest_recording_gap",
         "days_without_records", "uncategorized_expenses", "possible_duplicate_groups"),
        ("Rapprochez les écritures, les justificatifs disponibles et les échéances. Les exigences dépendent de l’organisme de financement.",
         "Reconcile entries, available supporting documents, and upcoming obligations. Requirements depend on the financing provider."),
    ),
    "anomaly": (
        ("UNUSUAL_TRANSACTION", "EXPENSE_SPIKE", "REVENUE_VOLATILITY"),
        ("expense_period_outlier", "revenue_period_outlier", "unusual_expense_transaction", "unusual_revenue_transaction",
         "possible_duplicate_groups", "transaction_anomaly_screened_count"),
        ("Les tests signalent des écarts descriptifs à examiner lorsque l’échantillon le permet.",
         "These tests flag descriptive deviations for review when the sample supports a comparison."),
    ),
}


def missing_answer(language: Language, limitations: list[str], kind: str) -> AdvisorResponse:
    messages = {
        "liquidity": (("Les écritures disponibles ne suffisent pas à évaluer cet achat, la liquidité ou la solvabilité.",
                       "The available records are insufficient to assess this purchase, liquidity, or solvency."),
                      ("Quel est le solde disponible et quelles échéances sont déjà engagées ?",
                       "What available balance and committed payments should be included?")),
        "scenario": (("Précisez un seul changement hypothétique en pourcentage ou en TND.",
                      "Specify one hypothetical change as a percentage or a TND amount."),
                     ("Quel montant ou pourcentage voulez-vous appliquer, et à quel poste ?",
                      "What amount or percentage should change, and which item should it affect?")),
        "category": (("Le poste demandé manque dans la ventilation.", "The requested category is missing from the breakdown."),
                     ("Quel est le montant enregistré pour ce poste ?", "What is the recorded amount for this category?")),
        "coverage": (("Les écritures de référence ne suffisent pas pour cette simulation.",
                      "The reference records are insufficient for this scenario."),
                     ("Pouvez-vous fournir une période saisie et comparable ?", "Can you supply a recorded reference period?")),
        "baseline": (("Le pourcentage demandé nécessite une base positive.", "The requested percentage adjustment requires a positive baseline."),
                     ("Quel montant enregistré ou quel changement absolu souhaitez-vous utiliser ?",
                      "Which recorded baseline or absolute change would you like to use?")),
        "negative": (("Le changement rendrait le poste simulé négatif.", "The adjustment would make the simulated item negative."),
                     ("Quel changement souhaitez-vous tester à la place ?", "Which change would you like to test instead?")),
        "unknown": (("Cette demande dépasse les analyses prises en charge à partir des données disponibles.",
                     "This request is outside the supported analyses for the available records."),
                    ("Souhaitez-vous examiner les recettes, les dépenses, les justificatifs ou un scénario ?",
                     "Would you like to review revenue, expenses, documentation, or a scenario?")),
    }
    answer, question = messages[kind]
    text = localize(language, answer)
    return AdvisorResponse(answer=text, limitations=limitations,
                           missing_information=[Statement(kind="MISSING_INFORMATION", text=text)],
                           follow_up_question=localize(language, question))


async def scenario_answer(request, scenario, limitations, interpreter):
    language = request.language
    try:
        result = simulate_scenario(request.context.current, scenario, language)
    except ScenarioUnavailable as exc:
        return missing_answer(language, limitations, str(exc))
    net = next(item for item in result.evidence if item.metric == "scenario_net_flow")
    change = next(item for item in result.evidence if item.metric == "scenario_net_flow_change")
    package = {
        "mode": "scenario", "language": language,
        "items": [{"item": "i0", "pattern": "SIMULATED_NET_FLOW",
                   "options": {"obligations": ["e0"], "timing": ["e1"]},
                   "evidence": [
                       {"ref": "e0", "metric": net.metric, "value": str(net.value), "unit": net.unit},
                       {"ref": "e1", "metric": change.metric, "value": str(change.value), "unit": change.unit},
                   ]}],
    }
    selected = validate_choices(await interpreter.interpret(package), {
        "i0": {"obligations": {"e0"}, "timing": {"e1"}},
    }).get("i0")
    guide = GUIDANCE[selected or "obligations"]
    return AdvisorResponse(
        answer=localize(language, ("Le scénario applique le changement demandé à la période de référence.",
                                   "The scenario applies the requested adjustment to the reference period.")),
        observed_facts=[observed(net, language), observed(change, language)],
        used_evidence_refs=[item.evidence_id for item in result.evidence], evidence=result.evidence,
        limitations=limitations, scenario=result,
        missing_information=[Statement(kind="MISSING_INFORMATION", text=localize(language, guide.missing))],
        recommended_actions=[Statement(kind="RECOMMENDED_ACTION", text=localize(language, guide.action),
                                       evidence_refs=[change.evidence_id if selected == "timing" else net.evidence_id])],
        generation_source="GEMINI" if selected else "DETERMINISTIC_FALLBACK",
    )


async def advise(
    request: AdvisorRequest, thresholds: PatternThresholds, interpreter: Interpreter,
) -> AdvisorResponse:
    context, language = request.context, request.language
    analysis = analyze(context, language, thresholds)
    question = normalize(request.question)
    intent = classify(question)
    if request.scenario is not None or intent == "scenario":
        scenario = request.scenario or parse_scenario(question, set(context.current.expense_breakdown))
        if scenario is None:
            return missing_answer(language, analysis.limitations, "scenario")
        return await scenario_answer(request, scenario, analysis.limitations, interpreter)
    if intent == "liquidity":
        return missing_answer(language, analysis.limitations, "liquidity")

    index = index_evidence(analysis.evidence)
    referenced = next((pattern for pattern in analysis.patterns
                       if insight_id(pattern, index) == request.previous_insight_id), None)
    if not intent and re.fullmatch(r"(?:why|pourquoi|tell me more|expliquez|and now|et maintenant)[?.! ]*", question.strip()):
        if referenced is None:
            previous = next((turn for turn in reversed(request.history) if turn.role == "merchant"), None)
            if previous:
                intent = classify(normalize(previous.text))
                if intent == "liquidity":
                    return missing_answer(language, analysis.limitations, "liquidity")
    if intent not in COVERED and referenced is None:
        return missing_answer(language, analysis.limitations, "unknown")

    codes, metrics, answer = COVERED.get(intent, ((), (), ("Voici le constat référencé.", "Here is the referenced finding.")))
    relevant = [pattern for pattern in analysis.patterns if pattern.pattern_code in codes]
    if referenced is not None and (not intent or referenced.pattern_code in codes):
        relevant = [referenced, *(pattern for pattern in relevant if pattern != referenced)]
    base = current_evidence(analysis.evidence, context.current, *metrics)
    if intent == "expense":
        category = next((name for name, pattern in CATEGORY_WORDS.items() if re.search(pattern, question)), None)
        if category == "stock_purchases" and "stock" in context.current.expense_breakdown and category not in context.current.expense_breakdown:
            category = "stock"
        if category and category not in context.current.expense_breakdown:
            return missing_answer(language, analysis.limitations, "category")
        if category:
            base = [item for item in base if item.category in (None, category)]
            relevant = [pattern for pattern in relevant
                        if any(index[ref].category == category for ref in pattern.evidence_refs)]

    rendered = await build_insights(analysis, relevant[:1], context, language, interpreter)
    insight = rendered[0] if rendered else None
    items = list({item.evidence_id: item for item in [*(insight.evidence if insight else []), *base]}.values())
    limitations = list(analysis.limitations)
    follow_up = insight.clarifying_question if insight else None
    if intent == "stability" and not any(item.metric == "net_flow_stddev" for item in base):
        limitations.append(localize(language, ("Il manque des périodes comparables pour évaluer la variabilité.",
                                               "More comparable periods are needed to assess variability.")))
        follow_up = follow_up or localize(language, ("Pouvez-vous fournir des périodes antérieures comparables ?",
                                                   "Can you provide earlier comparable periods?"))
    if intent == "anomaly":
        screened = next((item.value for item in base if item.metric == "transaction_anomaly_screened_count"), 0)
        if screened == 0:
            limitations.append(localize(language, (
                "Aucune opération courante ne dispose d’un échantillon historique exploitable fourni.",
                "No current transaction has a usable historical sample in the supplied data.",
            )))
        if insight is None and screened:
            limitations.append(localize(language, (
                "Les opérations testées ne déclenchent pas les critères d’anomalie.",
                "The screened transactions did not meet the anomaly criteria.",
            )))
    if intent == "documentation" and not any(item.metric == "documented_share_pct" for item in base):
        limitations.append(localize(language, (
            "La part des écritures justifiées est indisponible.",
            "The proportion of entries with supporting documents is unavailable.",
        )))
        follow_up = follow_up or localize(language, (
            "Combien d’écritures disposent d’un justificatif ?",
            "How many entries have supporting documents?",
        ))
    text = localize(language, answer)
    if insight:
        text += f" {insight.diagnosis}"
    return AdvisorResponse(
        answer=text, observed_facts=[observed(item, language) for item in items],
        used_evidence_refs=[item.evidence_id for item in items], evidence=items, limitations=limitations,
        hypotheses=insight.hypotheses if insight else [],
        missing_information=insight.missing_information if insight else [],
        recommended_actions=insight.recommended_actions if insight else [],
        follow_up_question=follow_up,
        generation_source=insight.generation_source if insight else "DETERMINISTIC_FALLBACK",
    )
