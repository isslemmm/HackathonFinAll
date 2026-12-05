import re
from dataclasses import dataclass

from .anomaly_detection import detect_anomalies
from .evidence_validator import index_evidence, verified_choices
from .financial_analytics import (
    analyze_cashflow, analyze_expense_drivers, analyze_revenue_dynamics, assess_data_quality,
    comparable_series, recorded_period,
)
from .financial_patterns import PatternThresholds, detect_financial_patterns
from .financial_response import FinancialResponseComposer, Localized, localize
from .llm_client import InterpretationChoice, Interpreter, provider_diagnostic, provider_source
from .schemas import Evidence, FinancialContext, Insight, Language, Pattern, Statement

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
    "documents": Guidance(
        None, ("Justificatifs des opérations concernées.", "Supporting documents for the relevant transactions."),
        ("Quelles factures ou quels reçus pouvez-vous rattacher aux opérations non justifiées ?",
         "Which invoices or receipts can you attach to undocumented transactions?"),
        ("Rattachez les factures et reçus disponibles aux opérations correspondantes, puis notez les pièces manquantes.",
         "Attach available invoices and receipts to their transactions, then list the missing documents."),
    ),
    "stock_level": Guidance(
        None, ("Quantités achetées et stock restant.", "Purchase quantities and remaining inventory."),
        ("Quel stock vous reste-t-il après les derniers achats ?", "How much inventory remains after the recent purchases?"),
        ("Comparez les quantités achetées, les ventes et le stock restant avant d’ajuster le prochain réapprovisionnement.",
         "Compare purchase quantities, sales, and inventory on hand before adjusting the next order."),
    ),
    "concentration": Guidance(
        None, ("Détail du poste de dépenses et échéances.", "Category breakdown and payment dates."),
        ("Quelles dépenses composent ce poste ?", "Which expenses make up this category?"),
        ("Séparez les dépenses ponctuelles des engagements récurrents si le détail des paiements est disponible.",
         "Separate one-off spending from recurring commitments if payment details are available."),
    ),
    "categories": Guidance(
        None, ("Catégories des dépenses non ventilées.", "Categories for unallocated expenses."),
        ("Pouvez-vous ventiler les dépenses restantes par catégorie ?", "Can you categorize the remaining expenses?"),
        ("Rapprochez les montants non ventilés des écritures avant de comparer les postes.",
         "Reconcile unallocated amounts to the ledger before comparing categories."),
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
    if context.current.coverage == "unknown" and context.current.ledger_coverage == "complete":
        limitations.append(localize(language, (
            "L’analyse couvre les écritures disponibles. Leur exhaustivité par rapport à l’activité réelle reste inconnue.",
            "The analysis covers the available ledger. How fully it represents actual activity is unknown.",
        )))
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
    if code == "DOCUMENTATION_GAP":
        links = {"documented_share_pct": "documents", "longest_recording_gap": "recording",
                 "possible_duplicate_groups": "review", "uncategorized_expenses": "categories"}
        return {links[item.metric]: [item] for item in items if item.metric in links}
    if code == "EXPENSE_CONCENTRATION":
        if items[0].category in {"stock", "stock_purchases"}:
            return {"stock_level": items[:1]}
        return {"concentration": items[:1]}
    if code == "UNUSUAL_TRANSACTION":
        return {"review": items[:1]}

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
    composer = FinancialResponseComposer(language, item.period, [item])
    text = localize(language, label or ("Mesure issue des écritures fournies.", "Metric derived from supplied records."))
    return Statement(
        kind="OBSERVED_FACT",
        text=f"{text.rstrip('.')} — {composer.display(item)}.",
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
    "documented_share_pct": ("Part des opérations avec justificatif.", "Share of transactions with supporting documents."),
    "documented_count": ("Opérations avec justificatif.", "Transactions with supporting documents."),
    "transaction_count": ("Opérations enregistrées.", "Recorded transactions."),
    "expense_share_pct": ("Part du poste dans les dépenses enregistrées.", "Category share of recorded expenses."),
    "category_expenses": ("Montant enregistré pour le poste.", "Recorded category expenses."),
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
            "example_questions": {key: localize(language, GUIDANCE[key].question) for key in options},
            "example_hypotheses": {key: localize(language, GUIDANCE[key].hypothesis)
                                   for key in options if GUIDANCE[key].hypothesis},
            "evidence": [{
                "ref": aliases[item.evidence_id], "metric": item.metric, "value": str(item.value),
                "unit": item.unit, "category": item.category if item.category in SAFE_CATEGORIES else "other",
            } for item in items if any(item in refs for refs in options.values())],
        })
    selections = await verified_choices(interpreter, package, supported)
    return [
        _render_insight(pattern, index, options, selections.get(alias), analysis.limitations, language, interpreter)
        for pattern, (alias, options) in zip(patterns, item_options.items())
    ]


def _render_insight(
    pattern: Pattern, index: dict[str, Evidence], options: dict[str, list[Evidence]],
    selected: InterpretationChoice | None, limitations: list[str], language: Language, interpreter: Interpreter,
) -> Insight:
    items = [index[ref] for ref in pattern.evidence_refs]
    code = selected.option if selected else next(iter(options))
    guide = GUIDANCE[code]
    refs = [item.evidence_id for item in options[code]]
    title = localize(language, TITLES[pattern.pattern_code])
    composer = FinancialResponseComposer(language, items[0].period, list(index.values()))
    diagnosis = pattern_diagnosis(pattern.pattern_code, items, composer, title)
    if pattern.pattern_code == "EXPENSE_CONCENTRATION":
        title = composer.category(items[0].category)
    if pattern.pattern_code == "DOCUMENTATION_GAP" and any(item.metric == "documented_share_pct" for item in items):
        title = composer.phrase("Couverture des justificatifs", "Supporting-document coverage")
    items = list({item.evidence_id: item for item in [*items, *composer.used.values()]}.values())
    question = localize(language, guide.question)
    if selected and selected.question:
        if safe_rephrasing(selected.question, question, "?"):
            question = selected.question.strip()
        else:
            provider_diagnostic("EVIDENCE_VALIDATION_FAILED", "clarification_question", interpreter)
    hypotheses = []
    for option in dict.fromkeys((code, *options)):
        default = GUIDANCE[option].hypothesis
        phrase = localize(language, default) if default else None
        if selected and option == code and selected.hypothesis:
            if phrase and safe_rephrasing(selected.hypothesis, phrase, "."):
                phrase = selected.hypothesis.strip()
            else:
                provider_diagnostic("EVIDENCE_VALIDATION_FAILED", "hypothesis", interpreter)
        if phrase:
            hypotheses.append(Statement(
                kind="POSSIBLE_HYPOTHESIS", text=phrase,
                evidence_refs=[item.evidence_id for item in options[option]],
            ))
    return Insight(
        **{**pattern.model_dump(), "evidence_refs": [item.evidence_id for item in items]}, insight_id=insight_id(pattern, index), title=title, diagnosis=diagnosis,
        observed_facts=[observed(item, language) for item in highlighted(items, composer)], evidence=items, hypotheses=hypotheses[:2],
        missing_information=[Statement(kind="MISSING_INFORMATION", text=localize(language, guide.missing), evidence_refs=refs)],
        recommended_actions=[Statement(kind="RECOMMENDED_ACTION", text=localize(language, guide.action), evidence_refs=refs)],
        clarifying_question=question, data_limitations=limitations,
        generation_source=provider_source(interpreter) if selected else "DETERMINISTIC_FALLBACK",
    )


def highlighted(items: list[Evidence], composer: FinancialResponseComposer) -> list[Evidence]:
    displayed = [item for item in items if item.evidence_id in composer.used]
    return (displayed or items)[:5]


def safe_rephrasing(candidate: str, example: str, punctuation: str) -> bool:
    candidate = candidate.strip()
    if not candidate.endswith(punctuation) or candidate.count(punctuation) != 1:
        return False
    if any(not (character.isalpha() or character in f" {punctuation}’'-") for character in candidate):
        return False
    words = set(re.findall(r"[^\W\d_]+", candidate.casefold()))
    reference = set(re.findall(r"[^\W\d_]+", example.casefold()))
    anchors = {word for word in reference if len(word) >= 5}
    modal = {"could", "may", "pourrait", "pourraient"}
    return words <= reference and (anchors | (reference & modal)) <= words


def pattern_diagnosis(
    code: str, items: list[Evidence], composer: FinancialResponseComposer, title: str,
) -> str:
    first = items[0]
    label = composer.window(first)
    if code in COMPARISON_CODES:
        expense = composer.get("expenses_change")
        revenue = composer.get("revenue_change")
        flow = composer.get("net_flow_change")
        details = composer.expenses()
        if flow.value < 0 and expense.value > 0 and revenue.value >= 0:
            details += composer.phrase(
                " Les recettes supplémentaires n’ont pas compensé la hausse des dépenses.",
                " Higher recorded expenses reduced the flow despite higher or steady revenue.",
            )
        elif flow.value < 0 and expense.value > 0 and revenue.value < 0:
            details += composer.phrase(
                " Le recul des recettes et la hausse des dépenses ont tous deux réduit le flux net.",
                " Lower revenue and higher expenses both reduced recorded net cash flow.",
            )
        return details + composer.phrase(
            " La cause commerciale reste à vérifier.", " The business cause remains unverified.",
        )
    if code == "EXPENSE_CONCENTRATION":
        name = composer.category(first.category)
        total = composer.get("category_expenses", first.category)
        return composer.phrase(
            f"Sur {label}, {name.lower()} — {composer.display(total)}, soit {composer.display(first)} des dépenses enregistrées.",
            f"For {label}, {name.lower()} total {composer.display(total)}, or {composer.display(first)} of recorded expenses.",
        )
    if code == "DOCUMENTATION_GAP":
        parts = [composer.documents()] if any(e.metric == "documented_share_pct" for e in items) else []
        for item in items:
            value = composer.display(item)
            if item.metric == "longest_recording_gap":
                parts.append(composer.phrase(f"La plus longue période sans écriture dure {value} jours.",
                                              f"The longest gap without a recorded entry spans {value} days."))
            elif item.metric == "possible_duplicate_groups":
                parts.append(composer.phrase(f"{value} groupes d’écritures concordantes sont à vérifier.",
                                              f"{value} groups of matching entries need review."))
            elif item.metric == "uncategorized_expenses":
                parts.append(composer.phrase(f"{value} de dépenses restent sans catégorie.",
                                              f"{value} of expenses remain uncategorized."))
        return " ".join(parts)
    if first.reference_median_millimes is not None:
        return composer.phrase(
            f"{label} — {composer.display(first)}, contre une médiane de {composer.amount(first.reference_median_millimes)}. Cet écart statistique mérite une vérification.",
            f"{label} — {composer.display(first)} against a historical median of {composer.amount(first.reference_median_millimes)}. Review this statistical difference in context.",
        )
    if code == "PERSISTENT_NEGATIVE_CASHFLOW":
        return composer.phrase(
            f"Le flux net est négatif depuis {first.value} périodes comparables et atteint {composer.display(items[1])} sur la dernière.",
            f"Recorded net flow was negative for {first.value} consecutive comparable periods and reached {composer.display(items[1])} in the latest one.",
        )
    return f"{title} — {label} ({composer.display(first)})."
