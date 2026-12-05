from dataclasses import dataclass

from .anomaly_detection import detect_anomalies
from .evidence_validator import index_evidence, validate_choices
from .financial_analytics import (
    analyze_cashflow, analyze_expense_drivers, analyze_revenue_dynamics, assess_data_quality,
    comparable_series, recorded_period,
)
from .financial_patterns import PatternThresholds, detect_financial_patterns
from .llm_client import Interpreter
from .schemas import Evidence, FinancialContext, Insight, Language, Pattern, Statement

Localized = tuple[str, str]


def localize(language: Language, text: Localized) -> str:
    return text[0 if language == "fr" else 1]


@dataclass(frozen=True)
class Guidance:
    hypothesis: Localized | None
    missing: Localized
    question: Localized
    action: Localized


GUIDANCE = {
    "price": Guidance(
        ("Une hausse des prix fournisseurs pourrait expliquer une partie de la variation.",
         "Higher supplier prices could explain part of the change."),
        ("Prix unitaires et quantités des achats comparables.", "Unit prices and quantities for comparable purchases."),
        ("Les prix unitaires de vos fournisseurs ont-ils changé ?", "Did your suppliers' unit prices change?"),
        ("Si les quantités sont similaires, comparez les prix unitaires sur les factures.",
         "If quantities are similar, compare unit prices on the invoices."),
    ),
    "inventory": Guidance(
        ("Un réapprovisionnement ponctuel pourrait expliquer une partie de la variation.",
         "A one-off restock could explain part of the change."),
        ("Quantités achetées et stock restant.", "Purchase quantities and remaining inventory."),
        ("Avez-vous acheté plus d’unités que pendant la période précédente ?",
         "Did you purchase more units than in the previous period?"),
        ("Si les volumes achetés ont augmenté, rapprochez les achats des ventes et du stock restant.",
         "If purchase volumes rose, compare purchases with sales and remaining inventory."),
    ),
    "purchase_timing": Guidance(
        ("Le calendrier des achats ou un paiement ponctuel pourrait avoir contribué à la variation.",
         "Purchase timing or a one-off payment could have contributed to the change."),
        ("Dates des paiements et caractère récurrent des achats.", "Payment dates and whether purchases recur."),
        ("Une dépense importante était-elle ponctuelle ?", "Was any material expense a one-off?"),
        ("Si un paiement était exceptionnel, séparez-le des charges récurrentes lors de la comparaison.",
         "If a payment was exceptional, separate it from recurring expenses when reviewing the periods."),
    ),
    "timing": Guidance(
        ("Le calendrier des encaissements ou paiements pourrait avoir contribué à la variation.",
         "The timing of receipts or payments could have contributed to the change."),
        ("Dates d’encaissement, paiements attendus et échéances.", "Receipt dates, expected payments, and obligations."),
        ("Des encaissements attendus ont-ils été reportés ?", "Were any expected receipts delayed?"),
        ("Si des paiements ont été reportés, confrontez les dates prévues aux dates enregistrées.",
         "If payments were delayed, compare expected and recorded dates."),
    ),
    "recording": Guidance(
        ("Une saisie irrégulière pourrait modifier la comparaison des périodes.",
         "Uneven recording could affect the period comparison."),
        ("Jours couverts par la saisie et pièces justificatives.", "Recorded days and supporting documents."),
        ("La saisie couvre-t-elle toute la période de référence ?", "Do the records cover the full reference period?"),
        ("Si des dates sont incomplètes, rapprochez le registre des pièces disponibles avant de conclure.",
         "If records are incomplete, reconcile the ledger with available documents before drawing conclusions."),
    ),
    "review": Guidance(
        None, ("Pièces et motifs des opérations à rapprocher.", "Documents and reasons for the entries under review."),
        ("Ces écritures correspondent-elles à des opérations distinctes et documentées ?",
         "Do these entries represent separate, documented transactions?"),
        ("Si une écriture se démarque, rapprochez-la du justificatif et de la date du paiement.",
         "If an entry stands out, check it against its supporting document and payment date."),
    ),
    "obligations": Guidance(
        None, ("Solde disponible et échéances à venir.", "Available balance and upcoming obligations."),
        ("Quelles sont les prochaines échéances déjà engagées ?", "Which upcoming payments are already committed?"),
        ("Si ces échéances sont connues, confrontez-les au solde disponible et aux encaissements attendus.",
         "If these obligations are known, compare them with available cash and expected receipts."),
    ),
}

TITLES: dict[str, Localized] = {
    "CASHFLOW_COMPRESSION": ("Recul du flux net enregistré", "Recorded net cash flow declined"),
    "REVENUE_EXPENSE_DIVERGENCE": ("Recettes et dépenses en sens opposés", "Revenue and expenses moved in opposite directions"),
    "EXPENSE_GROWTH_PRESSURE": ("Dépenses en hausse relative", "Expenses rose faster than revenue"),
    "REVENUE_VOLATILITY": ("Variation des recettes enregistrées", "Variation in recorded revenue"),
    "PERSISTENT_NEGATIVE_CASHFLOW": ("Flux net négatif sur des périodes consécutives", "Negative net flow over consecutive periods"),
    "EXPENSE_SPIKE": ("Dépenses atypiques sur la période", "Unusually high period expenses"),
    "UNUSUAL_TRANSACTION": ("Opérations atypiques", "Unusual transactions"),
    "EXPENSE_CONCENTRATION": ("Dépenses concentrées dans une catégorie", "Expenses concentrated in one category"),
    "DOCUMENTATION_GAP": ("Éléments de saisie à rapprocher", "Records that need reconciliation"),
    "INCOMPLETE_FINANCIAL_HISTORY": ("Historique comparable insuffisant", "Insufficient comparable history"),
    "RECURRING_COST_PRESSURE": ("Poste de dépenses récurrent à examiner", "Recurring expense category to review"),
}

BASE_LIMIT: Localized = (
    "Le flux net enregistré correspond aux recettes moins les dépenses saisies. Le bénéfice et le solde disponible nécessitent d’autres données.",
    "Recorded net flow is recorded revenue minus recorded expenses. Profit and available cash require separate data.",
)
COMPARISON_CODES = {"CASHFLOW_COMPRESSION", "REVENUE_EXPENSE_DIVERGENCE", "EXPENSE_GROWTH_PRESSURE"}
DRIVER_CODES = COMPARISON_CODES | {"EXPENSE_SPIKE"}
ACTIVITY_LABELS = {
    "grocery store": "grocery", "grocery": "grocery", "épicerie": "grocery",
    "tailor": "tailoring", "couturier": "tailoring", "couture": "tailoring",
}
SAFE_CATEGORIES = {"stock", "stock_purchases", "rent", "materials", "equipment", "utilities", "transport"}


@dataclass
class Analysis:
    evidence: list[Evidence]
    patterns: list[Pattern]
    limitations: list[str]


def analyze(context: FinancialContext, language: Language, thresholds: PatternThresholds) -> Analysis:
    series = comparable_series(context)
    items = [
        *analyze_cashflow(series), *analyze_revenue_dynamics(series),
        *analyze_expense_drivers(series), *assess_data_quality(context),
        *detect_anomalies(context, series, thresholds.anomaly_periods, thresholds.anomaly_transactions,
                          thresholds.mad_cutoff, thresholds.relative_cutoff),
    ]
    limitations = [localize(language, BASE_LIMIT)]
    if not recorded_period(context.current):
        limitations.append(localize(language, (
            "La couverture ou l’activité enregistrée de la période est insuffisante pour les comparaisons.",
            "Period coverage or recorded activity is insufficient for comparisons.",
        )))
    if len(series) < 2:
        limitations.append(localize(language, (
            "Une période antérieure adjacente et comparable est nécessaire pour mesurer une évolution.",
            "An adjacent, comparable prior period is needed to measure change.",
        )))
    if len(series) - 1 < thresholds.anomaly_periods:
        limitations.append(localize(language, (
            "L’historique comparable est insuffisant pour tester les anomalies de période.",
            "Comparable history is too short for period-level anomaly testing.",
        )))
    limitations.append(localize(language, (
        "Une journée sans écriture ne renseigne pas sur l’activité réelle. La présence d’un justificatif décrit la documentation disponible.",
        "A day without an entry leaves actual activity unknown. Supporting documents describe available documentation.",
    )))
    return Analysis(items, detect_financial_patterns(context.current, items, thresholds), limitations)


def insight_id(pattern: Pattern, index: dict[str, Evidence]) -> str:
    period = index[pattern.evidence_refs[0]].period
    return f"{period.start}:{period.end}:{pattern.pattern_code}"


def guidance_options(
    pattern: Pattern, items: list[Evidence], activity: str,
) -> dict[str, list[Evidence]]:
    code = pattern.pattern_code
    if code in DRIVER_CODES:
        drivers = [item for item in items if item.metric == "category_expense_change"]
        if drivers and drivers[0].category in {"stock", "stock_purchases", "materials", "equipment"}:
            lead = drivers[0]
            options = {"price": [lead], "purchase_timing": [lead]}
            if lead.category in {"stock", "stock_purchases"}:
                options["inventory"] = [lead]
                if activity == "grocery":
                    options = {"inventory": [lead], **options}
            return options
        return {"purchase_timing": items[:1], "timing": items[:1]}
    if code in ("UNUSUAL_TRANSACTION", "DOCUMENTATION_GAP"):
        return {"review": items[:1], "recording": items[:1]}
    if code in ("PERSISTENT_NEGATIVE_CASHFLOW", "RECURRING_COST_PRESSURE"):
        return {"obligations": items[:1], "timing": items[:1]}
    if code in ("REVENUE_VOLATILITY", "INCOMPLETE_FINANCIAL_HISTORY"):
        return {"recording": items[:1]}
    return {"review": items[:1]}


def observed(item: Evidence, language: Language) -> Statement:
    label = FACT_LABELS.get(item.metric)
    if label is None and item.metric.startswith("unusual_"):
        label = ("Montant atypique dans l’échantillon historique.", "Unusual amount relative to the historical sample.")
    elif label is None and item.metric.endswith("_change_pct"):
        label = ("Variation relative à la période précédente.", "Relative change from the previous period.")
    return Statement(
        kind="OBSERVED_FACT",
        text=localize(language, label or ("Mesure issue des écritures fournies.", "Metric derived from supplied records.")),
        evidence_refs=[item.evidence_id],
    )


FACT_LABELS: dict[str, Localized] = {
    "revenue": ("Recettes enregistrées.", "Recorded revenue."),
    "expenses": ("Dépenses enregistrées.", "Recorded expenses."),
    "net_flow": ("Flux net enregistré.", "Recorded net cash flow."),
    "revenue_change": ("Variation des recettes enregistrées.", "Change in recorded revenue."),
    "expenses_change": ("Variation des dépenses enregistrées.", "Change in recorded expenses."),
    "net_flow_change": ("Variation du flux net enregistré.", "Change in recorded net cash flow."),
    "category_expense_change": ("Variation du poste de dépenses indiqué.", "Change in the indicated expense category."),
    "expense_increase_contribution_pct": (
        "Contribution arithmétique du poste à la hausse totale des dépenses.",
        "Arithmetic contribution of the category to the total recorded expense increase.",
    ),
    "unallocated_expense_change": ("Variation non attribuable aux postes comparables.",
                                  "Change unallocated to comparable categories."),
    "comparable_period_count": ("Nombre de périodes comparables consécutives.",
                                "Number of consecutive comparable periods."),
    "scenario_net_flow": ("Flux net simulé sur la période de référence.", "Simulated net cash flow for the reference period."),
    "scenario_net_flow_change": ("Variation simulée du flux net.", "Simulated change in net cash flow."),
}


async def build_insights(
    analysis: Analysis, patterns: list[Pattern], context: FinancialContext,
    language: Language, interpreter: Interpreter,
) -> list[Insight]:
    if not patterns:
        return []
    index = index_evidence(analysis.evidence)
    activity = ACTIVITY_LABELS.get(context.business.activity_type.casefold(), "other")
    item_options = {}
    package = {"mode": "financial_diagnosis", "activity": activity, "language": language, "items": []}
    supported = {}
    for number, pattern in enumerate(patterns):
        alias = f"i{number}"
        items = [index[ref] for ref in pattern.evidence_refs]
        options = guidance_options(pattern, items, activity)
        item_options[alias] = options
        aliases = {item.evidence_id: f"e{position}" for position, item in enumerate(items)}
        supported[alias] = {option: {aliases[item.evidence_id] for item in refs} for option, refs in options.items()}
        package["items"].append({
            "item": alias, "pattern": pattern.pattern_code,
            "options": {key: sorted(refs) for key, refs in supported[alias].items()},
            "evidence": [{
                "ref": aliases[item.evidence_id], "metric": item.metric, "value": str(item.value),
                "unit": item.unit, "category": item.category if item.category in SAFE_CATEGORIES else "other",
            } for item in items],
        })
    # A fixed response vocabulary prevents provider-generated prose or amounts from crossing the API.
    selections = validate_choices(await interpreter.interpret(package), supported)
    return [
        _render_insight(pattern, index, options, selections.get(alias), analysis.limitations, language)
        for pattern, (alias, options) in zip(patterns, item_options.items())
    ]


def _render_insight(
    pattern: Pattern, index: dict[str, Evidence], options: dict[str, list[Evidence]],
    selected: str | None, limitations: list[str], language: Language,
) -> Insight:
    items = [index[ref] for ref in pattern.evidence_refs]
    code = selected or next(iter(options))
    guide = GUIDANCE[code]
    refs = [item.evidence_id for item in options[code]]
    title = localize(language, TITLES[pattern.pattern_code])
    diagnosis = title + "."
    if pattern.pattern_code in DRIVER_CODES and any(item.metric == "category_expense_change" for item in items):
        diagnosis += " " + localize(language, (
            "Les postes comparables expliquent arithmétiquement une partie de la variation. La cause reste à vérifier.",
            "Comparable categories account for part of the change arithmetically. The business cause remains unverified.",
        ))
    if pattern.pattern_code == "CASHFLOW_COMPRESSION":
        diagnosis += " " + localize(language, (
            "La hausse des dépenses a pesé sur le flux net enregistré.",
            "Higher recorded expenses reduced the recorded net flow.",
        ))
    hypotheses = [
        Statement(kind="POSSIBLE_HYPOTHESIS", text=localize(language, GUIDANCE[option].hypothesis),
                  evidence_refs=[item.evidence_id for item in options[option]])
        for option in dict.fromkeys((code, *options)) if GUIDANCE[option].hypothesis
    ][:2]
    return Insight(
        **pattern.model_dump(), insight_id=insight_id(pattern, index), title=title, diagnosis=diagnosis,
        observed_facts=[observed(item, language) for item in items], evidence=items, hypotheses=hypotheses,
        missing_information=[Statement(kind="MISSING_INFORMATION", text=localize(language, guide.missing), evidence_refs=refs)],
        recommended_actions=[Statement(kind="RECOMMENDED_ACTION", text=localize(language, guide.action), evidence_refs=refs)],
        clarifying_question=localize(language, guide.question), data_limitations=limitations,
        generation_source="GEMINI" if selected else "DETERMINISTIC_FALLBACK",
    )
