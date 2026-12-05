from .financial_response import FinancialResponseComposer
from .financial_reasoning import observed
from .scenario_simulator import simulate_scenario
from .schemas import AdvisorRequest, AdvisorResponse, Evidence, ScenarioRequest, Statement


def scenario_response(
    request: AdvisorRequest, scenario: ScenarioRequest, recorded: list[Evidence], limitations: list[str],
) -> AdvisorResponse:
    current = request.context.current
    result = simulate_scenario(current, scenario, request.language)
    baseline = [row for row in recorded if row.period == current.period and (
        row.metric in {"revenue", "expenses", "net_flow"}
        or (row.metric == "category_expenses" and row.category == scenario.category)
    )]
    evidence = [*baseline, *result.evidence]
    composer = FinancialResponseComposer(request.language, current.period, evidence)
    say = composer.phrase
    rows = {row.metric: row for row in result.evidence}

    def amount(metric: str) -> str:
        return composer.display(rows[metric])

    def simulated(metric: str, fr: str, en: str) -> Statement:
        return Statement(kind="SIMULATED_RESULT", text=f"{say(fr, en)} — {amount(metric)}.",
                         evidence_refs=[rows[metric].evidence_id])

    assumption_row = rows.get("scenario_adjustment_pct", rows["scenario_adjustment"])
    delta = assumption_row.value
    adjustment = composer.display(assumption_row).lstrip("+-")
    direction = say("hausse", "increase") if delta > 0 else say("baisse", "decrease")
    adjustment_text = (say(f"{direction} de {adjustment}", f"{direction} of {adjustment}")
                       if delta else say("montant inchangé", "unchanged amount"))
    recorded_flow = composer.display(next(row for row in baseline if row.metric == "net_flow"))
    missing = []
    target = scenario.target
    category = scenario.category
    label = composer.category(category) if category else say("Dépenses", "Expenses")
    if target == "revenue":
        assumption = say(f"Recettes — {adjustment_text}.", f"Revenue — {adjustment_text}.")
        before = amount("scenario_baseline")
        condition = (say(f"Avec une {direction} des ventes de {adjustment},", f"With a sales {direction} of {adjustment},")
                     if delta else say("Avec des ventes stables,", "With sales unchanged,"))
        answer = say(
            f"{condition} vos recettes passeraient de {before} à {amount('scenario_revenue')}. Les dépenses restent à {amount('scenario_expenses')}.",
            f"{condition} revenue would move from {before} to {amount('scenario_revenue')}. Expenses stay at {amount('scenario_expenses')}.",
        )
        action = say(
            "Testez aussi l’effet d’un ajustement des dépenses que vous pouvez maîtriser, comme les achats de marchandises.",
            "Also test how adjusting controllable expenses, such as stock purchases, would affect the result.",
        )
        question = say(
            "Souhaitez-vous simuler une réduction des achats de marchandises ?",
            "Would you like to simulate a reduction in stock purchases?",
        )
    elif target == "one_time_expense":
        assumption = say(f"Paiement unique envisagé de {adjustment}.", f"Proposed one-time payment of {adjustment}.")
        answer = say(
            f"Un paiement unique de {adjustment} porterait les dépenses simulées à {amount('scenario_expenses')} sur la période.",
            f"A one-time payment of {adjustment} would bring simulated expenses to {amount('scenario_expenses')} for the period.",
        )
        missing.append(Statement(kind="MISSING_INFORMATION", text=say(
            "Solde disponible, encaissements attendus et dates des paiements déjà engagés.",
            "Available balance, expected receipts, and dates of committed payments.",
        )))
        action = say(
            "Vérifiez l’effet de la date de paiement sur les liquidités. Pour évaluer la rentabilité à long terme, examinez séparément les coûts et les gains attendus de l’achat.",
            "Check how the payment date affects cash on hand. Assess long-term profitability separately using the purchase's expected benefits and costs.",
        )
        question = say(
            "Quel est votre solde disponible et quelles échéances sont déjà engagées ?",
            "What is your available balance and which payments are already committed?",
        )
    else:
        assumption = f"{label} — {adjustment_text}."
        answer = say(
            f"Dans ce scénario, l’ajustement du poste « {label} » porterait les dépenses totales à {amount('scenario_expenses')}. Les recettes restent à {amount('scenario_revenue')}.",
            f"In this scenario, adjusting {label.lower()} would bring total expenses to {amount('scenario_expenses')}. Revenue stays at {amount('scenario_revenue')}.",
        )
        if category in {"stock", "stock_purchases"}:
            missing.append(Statement(kind="MISSING_INFORMATION", text=say(
                "Quantités achetées, volume des ventes et stock restant.",
                "Purchase quantities, sales volume, and stock on hand.",
            )))
            action = say("Comparez les quantités achetées avec les ventes et le stock restant.",
                         "Compare purchase quantities with sales and stock on hand.")
            question = say("Combien d’articles avez-vous vendus et combien en reste-t-il ?",
                           "How many items have sold and how many are still in stock?")
        else:
            action = say(f"Vérifiez ce qui ferait évoluer le poste « {label} » et si la variation serait ponctuelle ou récurrente.",
                         f"Check what would change {label.lower()} and whether the adjustment would be one-off or recurring.")
            question = say(f"Qu’est-ce qui explique le changement envisagé pour « {label} » ?",
                           f"What would drive the proposed change in {label.lower()}?")

    change = rows["scenario_net_flow_change"]
    flow = amount("scenario_net_flow")
    if change.value:
        difference = composer.display(change).lstrip("+-")
        movement = say("une baisse", "a decrease") if change.value < 0 else say("une hausse", "an increase")
        answer += say(
            f" Le flux net passerait de {recorded_flow} à {flow}, soit {movement} de {difference}.",
            f" Net cash flow would move from {recorded_flow} to {flow}, {movement} of {difference}.",
        )
    else:
        answer += say(f" Le flux net resterait à {flow}.", f" Net cash flow would stay at {flow}.")
    answer += say(" Il s’agit d’une simulation sans valeur de prévision.",
                  " This simulation does not predict future results.")
    if target == "one_time_expense":
        answer += say(" Le flux net simulé ne donne pas le solde disponible.",
                      " Simulated net flow does not tell you the available balance.")
    results = [
        simulated("scenario_revenue", "Recettes simulées", "Simulated revenue"),
        simulated("scenario_expenses", "Dépenses simulées", "Simulated expenses"),
        simulated("scenario_net_flow", "Flux net simulé", "Simulated net cash flow"),
        simulated("scenario_net_flow_change", "Variation simulée du flux net", "Simulated net flow change"),
    ]
    if scenario.change_percent is not None:
        results.append(simulated("scenario_adjustment", "Effet chiffré de l’hypothèse", "Calculated effect of the assumption"))
    return AdvisorResponse(
        answer=answer, observed_facts=[observed(row, request.language) for row in baseline],
        user_assumptions=[Statement(kind="USER_ASSUMPTION", text=assumption, evidence_refs=[assumption_row.evidence_id])],
        simulated_results=results, evidence=evidence, used_evidence_refs=[row.evidence_id for row in evidence],
        limitations=[*limitations, *result.assumptions], scenario=result, missing_information=missing,
        recommended_actions=[Statement(kind="RECOMMENDED_ACTION", text=action,
                                       evidence_refs=[assumption_row.evidence_id, rows["scenario_net_flow"].evidence_id])],
        follow_up_question=question,
    )
