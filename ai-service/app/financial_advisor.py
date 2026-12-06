from .advisor_context import (
    CORRECTION, INSTALLMENTS, PRONOUN, corrected_subject, inventory_declarations, merchant_history, referenced_target,
)
from .advisor_intent import choose_intent, intent_candidates, known_category, matched, normalize, parse_scenario
from .evidence_validator import index_evidence
from .financial_analytics import current_evidence
from .financial_patterns import PatternThresholds
from .financial_reasoning import Analysis, GUIDANCE, analyze, build_insights, highlighted, insight_id, observed
from .financial_response import FinancialResponseComposer, localize
from .llm_client import Interpreter, provider_source
from .scenario_simulator import ScenarioUnavailable
from .scenario_response import scenario_response
from .schemas import AdvisorRequest, AdvisorResponse, Language, ScenarioRequest, Statement
from .conversational_advisor import attach_ledger_state, conversational_reply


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


TOPIC = {
    "overview": "flow", "health": "flow", "liquidity_improve": "flow",
    "supplier": "expense", "expense_decision": "expense",
    "financing": "documentation", "data_gaps": "documentation",
}


def missing_answer(language: Language, limitations: list[str], kind: str) -> AdvisorResponse:
    messages = {
        "liquidity": (("Les écritures disponibles ne suffisent pas à évaluer cet achat, la liquidité ou la solvabilité.",
                       "The available records are insufficient to assess this purchase, liquidity, or solvency."),
                      ("Quel est le solde disponible et quelles échéances sont déjà engagées ?",
                       "What available balance and committed payments should be included?")),
        "scenario_subject": (
            ("Le poste visé par cette baisse reste ambigu.", "The item you want to adjust is ambiguous."),
            ("Parlez-vous des recettes, des dépenses totales ou d’un poste précis ?",
             "Do you mean revenue, total expenses, or a specific expense category?"),
        ),
        "installments": (
            ("Le montant et la date de chaque versement déterminent son effet sur le flux de la période.",
             "The amount and date of each installment determine its effect on that period’s flow."),
            ("Quels montants paierez-vous à quelles dates ?",
             "How much will you pay on each date?"),
        ),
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


def decision_text(
    intent: str | None, composer: FinancialResponseComposer, category: str | None,
) -> tuple[str, str | None, str | None]:
    """Return the answer and, where relevant, its targeted next step."""
    say = composer.phrase
    if intent == "expense_decision":
        stock = category in {"stock", "stock_purchases"}
        condition = say(
            "Si certains articles se vendent lentement et restent en stock, ajustez leurs prochaines commandes selon les ventes. Vérifiez les articles qui partent vite pour éviter les ruptures.",
            "If some items are slow-moving and still in stock, adjust their next orders to sales. Check fast-moving items to avoid stockouts.",
        ) if stock else say(
            "Distinguez les dépenses ponctuelles des charges récurrentes. Si un poste peut être ajusté, estimez l’effet sur les ventes et les engagements avant de le réduire.",
            "Separate one-off expenses from recurring costs. If a cost can be adjusted, check its effect on sales and commitments before reducing it.",
        )
        question = say("Quels articles restent en stock plus longtemps que prévu ?",
                       "Which items are staying in stock longer than expected?") if stock else say(
            "Quel poste pouvez-vous ajuster sans perturber les ventes ?", "Which cost could you adjust without disrupting sales?",
        )
        return composer.expenses(category) + " " + condition, condition, question
    if intent == "supplier":
        detail = composer.expenses(category) if category else composer.expenses()
        reason = say(
            "Les montants seuls ne permettent pas de distinguer une hausse des prix unitaires, des quantités ou un changement dans les produits achetés.",
            "Totals alone cannot distinguish higher unit prices, larger quantities, or a change in what was purchased.",
        )
        action = say("Comparez les prix unitaires et les quantités sur des factures pour les mêmes articles.",
                     "Compare unit prices and quantities on invoices for the same products.")
        return f"{detail} {reason} {action}", action, say(
            "Avez-vous les factures des mêmes articles sur les deux périodes ?",
            "Do you have invoices for the same products from both periods?",
        )
    if intent == "liquidity_improve":
        action = say(
            "Faites un échéancier des encaissements et paiements à venir, puis repérez les semaines où les paiements précèdent les entrées d’argent. Si les achats de stock pèsent sur une semaine, vérifiez les ventes et le stock restant avant de décaler une commande.",
            "List expected receipts and payments by week, then identify where bills fall before the cash comes in. If stock orders drive a tight week, check sales and inventory before rescheduling a purchase.",
        )
        return f"{composer.cashflow()} {action}", action, say(
            "Quels paiements et encaissements attendez-vous cette semaine ?",
            "Which payments and receipts do you expect this week?",
        )
    if intent == "financing":
        docs = composer.documents()
        action = say(
            "Rattachez d’abord les factures et reçus disponibles aux achats importants, rapprochez les recettes du registre et préparez la liste des dettes et échéances. Demandez à l’organisme sa liste de pièces.",
            "Start by attaching invoices and receipts to major purchases, reconciling recorded revenue, and listing debts and due dates. Ask the provider for its document checklist.",
        )
        return f"{docs} {action}".strip(), action, say(
            "Avez-vous les factures correspondant à vos plus gros achats ?", "Do you have invoices for your largest purchases?",
        )
    if intent == "data_gaps":
        parts = [say("Le solde disponible, les encaissements attendus et les échéances sont nécessaires pour parler de liquidités.",
                     "Available balance, expected receipts, and due dates are needed to assess liquidity.")]
        if any(row.category in {"stock", "stock_purchases"} for row in composer.growing_costs()):
            parts.append(say("Les prix unitaires, les quantités achetées et le stock restant aideraient à expliquer la hausse des achats.",
                             "Unit prices, quantities bought, and remaining stock would help explain higher purchases."))
        if not composer.get("net_flow_change"):
            parts.append(say("Une période antérieure comparable aiderait à mesurer les variations.",
                             "A comparable prior period would help measure changes."))
        if docs := composer.documents():
            parts.append(docs)
        return " ".join(parts), None, say("Quel est votre solde disponible et quels paiements arrivent à échéance ?",
                                          "What cash is available and which payments are due soon?")
    if intent in ("overview", "health"):
        parts = [composer.cashflow(), composer.documents()]
        if intent == "health":
            parts.append(say(
                "Pour évaluer la santé du commerce, il faut aussi connaître la marge, les liquidités disponibles et les dettes à échéance.",
                "Assessing business health also requires margins, available cash, and debts coming due.",
            ))
        return " ".join(part for part in parts if part), None, say(
            "Connaissez-vous votre solde disponible et vos prochaines échéances ?",
            "Do you know your available balance and upcoming obligations?",
        )
    return "", None, None


async def advise(
    request: AdvisorRequest, thresholds: PatternThresholds, interpreter: Interpreter,
) -> AdvisorResponse:
    analysis = analyze(request.context, request.language, thresholds)
    conversational = await conversational_reply(request, analysis, interpreter)
    if conversational is not None:
        return conversational
    return attach_ledger_state(request, await ledger_reply(request, analysis, interpreter))


async def ledger_reply(request: AdvisorRequest, analysis: Analysis, interpreter: Interpreter) -> AdvisorResponse:
    context, language = request.context, request.language
    question = normalize(request.question)
    if request.scenario is not None:
        return render_scenario(request, request.scenario, analysis)
    history = merchant_history(request.history)
    categories = set(context.current.expense_breakdown)
    if matched(INSTALLMENTS, question):
        return missing_answer(language, analysis.limitations, "installments")
    if matched(PRONOUN, question) and not referenced_target([question]):
        target = referenced_target(history)
        if target is None:
            return missing_answer(language, analysis.limitations, "scenario_subject")
        question = f"{question} {target}"
    declarations_category, declaration_flags = (
        (None, []) if "scenario" in intent_candidates(question)
        else inventory_declarations(question, history, categories)
    )
    corrected = corrected_subject(question)
    corrected_category = known_category(corrected, categories) if matched(CORRECTION, question) else None
    intent = "expense" if declarations_category or corrected_category else await choose_intent(question, language, interpreter)
    index = index_evidence(analysis.evidence)
    referenced = next((pattern for pattern in analysis.patterns
                       if insight_id(pattern, index) == request.previous_insight_id), None)
    if intent == "follow_up":
        previous = next((turn for turn in reversed(request.history) if turn.role == "merchant"), None)
        if referenced is None and previous:
            question = normalize(previous.text)
            if matched(CORRECTION, question):
                corrected_category = known_category(corrected_subject(question), categories)
            intent = "expense" if corrected_category else await choose_intent(question, language, interpreter)
            if intent in ("scenario", "equipment"):
                return missing_answer(language, analysis.limitations, "scenario")
    if intent in ("scenario", "equipment"):
        scenario = parse_scenario(question, categories, equipment_purchase=intent == "equipment")
        if scenario is None:
            return missing_answer(language, analysis.limitations, "scenario" if intent == "scenario" else "liquidity")
        return render_scenario(request, scenario, analysis)
    if intent == "liquidity":
        return missing_answer(language, analysis.limitations, "liquidity")

    topic = TOPIC.get(intent, intent)
    if topic not in COVERED and referenced is None:
        return missing_answer(language, analysis.limitations, "unknown")
    codes, metrics, label = COVERED.get(topic, ((), (), ("Voici le constat référencé.", "Here is the referenced finding.")))
    relevant = [pattern for pattern in analysis.patterns if pattern.pattern_code in codes]
    if referenced is not None and (topic not in COVERED or referenced.pattern_code in codes):
        relevant = [referenced, *(pattern for pattern in relevant if pattern != referenced)]

    category = (declarations_category or corrected_category or known_category(question, categories)
                if topic == "expense" else None)
    if intent == "supplier" and not category:
        category = next((name for name in ("stock_purchases", "stock", "materials") if name in categories), None)
    if category and category not in categories:
        return missing_answer(language, analysis.limitations, "category")
    if category:
        relevant = [pattern for pattern in relevant if any(index[ref].category == category for ref in pattern.evidence_refs)]

    composer = FinancialResponseComposer(language, context.current.period, analysis.evidence)
    text, action, follow_up = decision_text(intent, composer, category)
    if not text:
        if topic == "flow":
            text = composer.cashflow()
        elif topic == "revenue":
            text = composer.revenue()
        elif topic == "expense":
            text = composer.expenses(category)
        elif topic == "documentation":
            text = composer.documents()
        elif topic == "stability":
            text = composer.revenue()
            if variability := composer.get("revenue_variability_pct"):
                value = composer.display(variability)
                text += composer.phrase(f" La variabilité des recettes atteint {value}.",
                                        f" Recorded revenue variability is {value}.")
    # A category correction must not render a broader insight about another cost driver.
    if corrected_category:
        relevant = [pattern for pattern in relevant if all(
            index[ref].category in (None, corrected_category) for ref in pattern.evidence_refs
        )]
    rendered = await build_insights(analysis, relevant[:1], context, language, interpreter)
    insight = rendered[0] if rendered else None
    if not text:
        text = insight.diagnosis if insight else localize(language, label)
    elif intent == "flow" and insight and "CASHFLOW_COMPRESSION" == insight.pattern_code:
        text += composer.phrase(" La cause commerciale reste à vérifier.", " The business cause remains unverified.")
    base = current_evidence(analysis.evidence, context.current, *metrics)
    if category:
        base = [item for item in base if item.category in (None, category)]
    items = list({item.evidence_id: item for item in [*composer.used.values(), *(insight.evidence if insight else []), *base]}.values())
    limitations = list(analysis.limitations)
    follow_up = follow_up or (insight.clarifying_question if insight else None)
    if topic == "stability" and not any(item.metric == "net_flow_stddev" for item in base):
        limitations.append(composer.phrase("Il manque des périodes comparables pour évaluer la variabilité.",
                                           "More comparable periods are needed to assess variability."))
        follow_up = follow_up or composer.phrase("Pouvez-vous fournir des périodes antérieures comparables ?",
                                                "Can you provide earlier comparable periods?")
    if topic == "anomaly" and not any(item.metric.startswith("unusual_") for item in base):
        limitations.append(composer.phrase(
            "Les données fournies ne montrent pas d’opération atypique selon le test appliqué.",
            "The supplied data show no individual transaction flagged by the applied screen.",
        ))
    if topic == "documentation" and composer.get("documented_share_pct") is None:
        limitations.append(composer.phrase("La part des écritures justifiées est indisponible.",
                                           "The proportion of entries with supporting documents is unavailable."))
    missing = insight.missing_information if insight else []
    if intent in ("health", "liquidity_improve", "data_gaps", "overview"):
        missing = [Statement(kind="MISSING_INFORMATION", text=localize(language, GUIDANCE["obligations"].missing))]
    elif intent == "supplier":
        missing = [Statement(kind="MISSING_INFORMATION", text=localize(language, GUIDANCE["price"].missing))]
    recommendations = insight.recommended_actions if insight else []
    refs = [item.evidence_id for item in highlighted(items, composer)]
    if action:
        recommendations = [Statement(kind="RECOMMENDED_ACTION", text=action, evidence_refs=refs)]
    declarations = []
    if category in {"stock", "stock_purchases"} and declaration_flags:
        text, declarations, action, follow_up = inventory_reply(text, declaration_flags, composer)
        recommendations = [Statement(kind="RECOMMENDED_ACTION", text=action, evidence_refs=refs)]
    elif category in {"stock", "stock_purchases"} and intent == "expense" and follow_up is None:
        follow_up = composer.phrase("Les quantités achetées ou les prix unitaires ont-ils changé ?",
                                    "Did purchase quantities or unit prices change?")
    return AdvisorResponse(
        answer=text, user_declarations=declarations,
        observed_facts=[observed(item, language) for item in highlighted(items, composer)],
        used_evidence_refs=[item.evidence_id for item in items], evidence=items, limitations=limitations,
        hypotheses=insight.hypotheses if insight else [],
        missing_information=missing, recommended_actions=recommendations, follow_up_question=follow_up,
        generation_source=insight.generation_source if insight else "DETERMINISTIC_FALLBACK",
        interpretation_status=(
            ("FALLBACK" if insight.generation_source == "DETERMINISTIC_FALLBACK" else "ACCEPTED")
            if insight and provider_source(interpreter) != "DETERMINISTIC_FALLBACK" else "NOT_REQUESTED"
        ),
    )


def render_scenario(request: AdvisorRequest, scenario: ScenarioRequest, analysis: Analysis) -> AdvisorResponse:
    try:
        return scenario_response(request, scenario, analysis.evidence, analysis.limitations)
    except ScenarioUnavailable as exc:
        return missing_answer(request.language, analysis.limitations, str(exc))


def inventory_reply(
    text: str, flags: list[str], composer: FinancialResponseComposer,
) -> tuple[str, list[Statement], str, str]:
    say = composer.phrase
    descriptions = {
        "more": ("Vous indiquez avoir acheté davantage de marchandises.",
                 "You report purchasing larger quantities."),
        "demand": ("Vous attendez davantage de clients. Cette attente ne confirme aucune hausse des ventes.",
                   "You expect more customers. That expectation does not confirm an increase in sales."),
        "left": ("Vous précisez qu’il vous reste du stock.",
                 "Your latest update says you still have stock on hand."),
        "sold": ("Vous indiquez avoir vendu tout votre stock.",
                 "You report having sold all your stock."),
    }
    declarations = [Statement(kind="USER_DECLARATION", text=say(*descriptions[flag])) for flag in flags]
    next_step = say(
        "Comparez les quantités achetées et vendues ainsi que le stock restant avant de passer une nouvelle commande.",
        "Compare quantities bought and sold and inventory on hand before placing another order.",
    )
    if "more" in flags and "demand" in flags:
        next_step = say(
            "Des achats supplémentaires peuvent aider à répondre à la demande si elle se confirme. Comparez les quantités vendues au stock restant avant de recommander.",
            "Extra purchases may help meet demand if it materializes. Compare actual sales with stock on hand before reordering.",
        )
    question = say("Souhaitez-vous simuler une baisse des ventes ?",
                   "Would you like to simulate a drop in sales?")
    return " ".join([text, *(statement.text for statement in declarations), next_step]), declarations, next_step, question
