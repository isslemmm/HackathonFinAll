"""Hybrid dialogue: bounded claims -> validated plan -> exact tools -> grounded prose."""
import re
from calendar import monthrange
from datetime import timedelta
from decimal import Decimal, ROUND_HALF_UP

from .advisor_context import inventory_declarations, merchant_history
from .advisor_intent import DOWN, UP, intent_candidates, normalize, parse_scenario
from .conversation_state import (
    BALANCE, CORRECTION, DAY_WORDS, DEBT, FIELDS, HYPOTHETICAL, INSTALLMENT, PAYMENT, RECEIPT, STOCK,
    apply_local, fresh_state, horizon, money_tokens, provider_text, put_fact, question_context, today,
)
from .dialogue_contract import DialoguePlan, DialogueWording
from .financial_reasoning import observed
from .financial_response import FinancialResponseComposer
from .llm_client import provider_diagnostic, provider_source
from .schemas import AdvisorResponse, Evidence, Period, Statement

LABELS = {
    'expected_receipts': ('Encaissements attendus', 'Expected receipts'),
    'expected_payments': ('Paiements prévus', 'Expected payments'),
    'available_cash': ('Réserve disponible déclarée', 'Declared available reserve'),
    'debt_balance': ('Dette restante déclarée', 'Declared outstanding debt'),
    'monthly_repayment': ('Mensualité déclarée', 'Declared monthly installment'),
    'fixed_charges': ('Charges fixes déclarées', 'Declared fixed costs'),
    'stock_purchase': ('Achat de stock envisagé', 'Proposed stock purchase'),
    'customer_delay_days': ('Retard client déclaré', 'Declared customer delay'),
}
QUESTIONS = {
    'expected_flows': ('Quels encaissements et paiements prévoyez-vous, et sur quelle période ?',
                       'Which receipts and payments do you expect, and over which period?'),
    'available_cash': ('Avez-vous une réserve disponible pour couvrir les paiements avant les encaissements ?',
                       'Do you have a reserve to cover payments before receipts arrive?'),
    'repayment_schedule': ('Quel est le montant de votre mensualité et sa prochaine échéance ?',
                           'What is your monthly installment and its next due date?'),
    'stock_cost': ('Quel serait le coût de cet achat de stock et quand faudrait-il le payer ?',
                   'What would this stock purchase cost and when would payment be due?'),
    'horizon': ('Ces paiements et encaissements concernent-ils la même semaine ?',
                'Do these payments and receipts concern the same week?'),
    'clarify': ('Quel montant ou poste souhaitez-vous préciser ?', 'Which amount or item would you like to clarify?'),
}


def eligible(request, state):
    q = normalize(request.question)
    if request.scenario is not None:
        return False
    candidates = intent_candidates(q)
    if ('scenario' in candidates or 'equipment' in candidates) and not re.search(PAYMENT + '|' + RECEIPT + '|' + INSTALLMENT + '|' + BALANCE, q):
        if parse_scenario(q, set(request.context.current.expense_breakdown), equipment_purchase='equipment' in candidates):
            return False  # Explicit ledger scenarios keep the established deterministic tool.
    # Preserve the established exact ledger scenarios and inventory-declaration contracts.
    if inventory_declarations(q, merchant_history(request.history), set(request.context.current.expense_breakdown))[1]:
        return False
    if re.search(r'exchange rates|taux de change|next year.s exchange', q):
        return False
    new_topic = re.search(
        rf'{PAYMENT}|{RECEIPT}|{INSTALLMENT}|\b(?:credit bancaire|aucun credit|pas de credit|aucune dette|'
        r'je n.en ai pas|j.ai (?:un |une |des )?(?:pret|credit|dette)|i have (?:a )?(?:loan|debt)|'
        r'conseill\w* quoi|conseil\w* pour|recommend\w* for|solde bancaire|bank balance|'
        r'charges fixes|retard|anticip\w*|ca veut dire|cela signifie)\b', q)
    if re.search(STOCK, q) and re.search(r'\b(?:acheter|buy|purchase)\b', q) and 'scenario' not in intent_candidates(q):
        new_topic = True
    if state.facts and (re.search(HYPOTHETICAL + '|' + CORRECTION, q) or len(q.split()) < 8):
        return True
    if new_topic:
        # Ordinary supplier-price and historical ledger questions keep their richer existing analysis.
        return not (re.search(r'plus cher|unit prices', q) and not money_tokens(request.question))
    return not intent_candidates(q)


def topic_for(text, state):
    if re.search(r'solde bancaire|bank balance', text):
        return 'bank_balance'
    if re.search(DEBT + '|' + INSTALLMENT, text):
        return 'debt'
    if re.search(STOCK, text):
        return 'inventory'
    if re.search(PAYMENT + '|' + RECEIPT + r'|retard|anticip', text):
        return 'cashflow'
    if re.search(r'conseill\w*|recommend|maintenant|quoi faire', text):
        return 'overview'
    return state.topic if state.topic != 'general' else 'general'


def attach_ledger_state(request, response):
    state = fresh_state(request)
    question_context(state, request.question)
    question_context(state, response.follow_up_question or '')
    response.conversation_state = state
    return response


def _period(fact, baseline):
    if fact.horizon in ('this_week', 'next_week'):
        start = fact.declared_on - timedelta(days=fact.declared_on.weekday())
        if fact.horizon == 'next_week':
            start += timedelta(days=7)
        return Period(start=start, end=start + timedelta(days=6), cadence='week')
    return baseline


async def conversational_reply(request, analysis, interpreter):
    original = fresh_state(request)
    if not eligible(request, original):
        return None
    state = original.model_copy(deep=True)
    q = normalize(request.question)
    state.topic = topic_for(q, state)
    prior_focus = state.focus
    tokens, issues = apply_local(state, request.question)
    if re.search(r'\b(?:je ne sais pas|je ne connais pas|i don.t know)\b', q) and original.awaiting == 'available_cash':
        put_fact(state, 'available_cash', None, request.question, unknown=True)
    if re.search(r'\b(?:fournisseur|supplier)\b', q) and re.search(r'anticip|avance|upfront|advance', q):
        state.notes = list(dict.fromkeys([*state.notes, 'supplier_advance']))
    if re.search(r'\b(?:peut.etre|incertain|not sure|might receive)\b', q):
        state.notes = list(dict.fromkeys([*state.notes, 'uncertain_receipts']))
    plan_method = getattr(interpreter, 'understand_dialogue', None)
    requested_provider = plan_method is not None
    if plan_method and 'untrusted_instruction' not in issues:
        package = {
            'mode': 'advisor_dialogue_plan', 'language': request.language,
            'message': provider_text(request.question, tokens),
            'history': [{'role': turn.role, 'text': provider_text(turn.text)[:350]} for turn in request.history[-4:]],
            'state': {'topic': original.topic, 'focus': original.focus, 'awaiting': original.awaiting,
                      'declared_fields': [fact.key for fact in original.facts]},
            'value_spans': [{'ref': t['ref'], 'kind': t['kind']} for t in tokens if t['value'] is not None],
        }
        plan = await plan_method(package)
        if isinstance(plan, DialoguePlan) and not plan.ambiguous and not re.search(HYPOTHETICAL, q):
            by_ref = {token['ref']: token for token in tokens if token['value'] is not None}
            valid = all((u.unknown and u.value_ref is None and re.search(r'ne .*pas|j.ignore|unknown|don.t know', q)) or (
                u.value_ref in by_ref and by_ref[u.value_ref].get('assigned', u.field) == u.field
                and u.field != 'customer_delay_days'
                and (u.horizon in ('unspecified', horizon(q, original)) or any(f.key == u.field and f.horizon == u.horizon for f in original.facts))
                and (u.timing == 'unknown' or re.search(DAY_WORDS[u.timing], q))) for u in plan.updates)
            if plan.topic == 'debt' and not any(f.key in ('debt_balance', 'monthly_repayment') for f in state.facts) and not any(
                    u.field in ('debt_balance', 'monthly_repayment') for u in plan.updates) and not re.search(DEBT + '|' + INSTALLMENT, q):
                valid = False
            if valid:
                for update in plan.updates:
                    token = by_ref.get(update.value_ref)
                    local = next((fact for fact in state.facts if fact.key == update.field), None)
                    scope = local.horizon if local and local.horizon != 'unspecified' else update.horizon
                    timing = local.timing if local and local.timing != 'unknown' else update.timing
                    excerpt = request.question[max(0, token['start'] - 80):token['end'] + 80] if token else request.question
                    put_fact(state, update.field, token['value'] if token else None, excerpt,
                             scope, timing, update.unknown)
                state.topic = plan.topic
                if plan.updates and all(t.get('assigned') or any(u.value_ref == t['ref'] for u in plan.updates) for t in tokens):
                    issues = [issue for issue in issues if issue != 'role']
            else:
                provider_diagnostic('EVIDENCE_VALIDATION_FAILED', 'advisor_dialogue_plan', interpreter)
    if any(issue in issues for issue in ('amount', 'currency', 'conflicting_amounts')):
        state = original.model_copy(deep=True)
    changed = [fact.key for fact in state.facts if not any(fact == old for old in original.facts)]
    if len(changed) > 1:
        state.focus = None
    response = render(request, state, analysis, issues, prior_focus)
    if requested_provider and response.evidence:
        response.interpretation_status = 'FALLBACK'
        wording_method = getattr(interpreter, 'word_dialogue', None)
        if wording_method and 'untrusted_instruction' not in issues:
            aliases = {f'e{index}': item.evidence_id for index, item in enumerate(response.evidence)}
            allowed = list(aliases)
            package = {
                'mode': 'advisor_dialogue_wording', 'language': request.language,
                'topic': state.topic, 'message': provider_text(request.question, tokens),
                'findings': [{'ref': f'e{index}', 'metric': item.metric, 'provenance': (
                    'USER_ASSUMPTION' if item.method.startswith('merchant_declaration') else
                    'SIMULATED_RESULT' if item.method.startswith('deterministic_dialogue') else 'OBSERVED_FACT')}
                    for index, item in enumerate(response.evidence)],
                'direction': next(('positive' if e.value > 0 else 'negative' if e.value < 0 else 'zero'
                                   for e in response.evidence if e.metric == 'expected_net_movement'), 'unavailable'),
                'declared_fields': [fact.key for fact in state.facts if fact.value is not None],
                'next_question': state.awaiting,
                'limits': ['recorded_flow_is_not_cash_or_profit', 'claims_are_unverified', 'receipts_are_uncertain'],
            }
            wording = await wording_method(package)
            if valid_wording(wording, allowed, state):
                say = FinancialResponseComposer(request.language, request.context.current.period, []).phrase
                response.answer += '\n\n' + wording.interpretation.strip()
                if wording.action:
                    response.recommended_actions = [Statement(kind='RECOMMENDED_ACTION', text=wording.action.strip(),
                        evidence_refs=[aliases[ref] for ref in wording.evidence_refs])]
                if wording.follow_up_question and state.awaiting:
                    response.follow_up_question = wording.follow_up_question.strip()
                response.generation_source = provider_source(interpreter)
                response.interpretation_status = 'ACCEPTED'
                provider_diagnostic('SUCCESS', 'advisor_dialogue_wording', interpreter)
            elif wording is not None:
                provider_diagnostic('EVIDENCE_VALIDATION_FAILED', 'advisor_dialogue_wording', interpreter)
    return response


def valid_wording(wording, allowed, state):
    if not isinstance(wording, DialogueWording) or not wording.interpretation.strip():
        return False
    text = ' '.join(filter(None, [wording.interpretation, wording.action, wording.follow_up_question]))
    if re.search(r'\d|https?://|@|[{}<>]', text) or not set(wording.evidence_refs) <= set(allowed):
        return False
    if re.search(r'\b(?:dinars?|tnd|dt|euros?|dollars?|mille|million|thousand|hundred|percent)\b', normalize(text)):
        return False
    if not wording.evidence_refs or (not state.awaiting and wording.follow_up_question):
        return False
    unsafe = r'garanti\w*|guarantee\w*|approuv\w*|approved|credit score|certainement|definitely|vous pouvez (?:payer|acheter|rembourser|financer)|can afford|votre solde (?:est|atteint)|your (?:bank )?balance is'
    if re.search(unsafe, normalize(text)):
        return False
    if 'declared_debt_exists' not in state.notes and not any(fact.key in ('debt_balance', 'monthly_repayment') and fact.value for fact in state.facts) and re.search(
            r'\b(?:votre|vos|your|vous avez|you have)\b.{0,35}(?:' + DEBT + '|' + INSTALLMENT + ')', normalize(text)):
        return False
    if re.search(r'\b(?:votre stock|your inventory)\s+(?:est|is|reste)\b', normalize(text)):
        return False
    # A follow-up cannot introduce a new premise or repeat a value already established.
    if wording.follow_up_question:
        question = normalize(wording.follow_up_question)
        if state.awaiting == 'available_cash' and not re.search(BALANCE, question):
            return False
        if state.awaiting == 'repayment_schedule' and not re.search(INSTALLMENT + r'|echeance|due', question):
            return False
        if state.awaiting == 'expected_flows' and not re.search(PAYMENT + '|' + RECEIPT, question):
            return False
        if state.awaiting == 'horizon' and not re.search(r'semaine|periode|date|week|period', question):
            return False
        if state.awaiting == 'stock_cost' and not re.search(STOCK + r'|cout|montant|cost|amount', question):
            return False
        if state.awaiting == 'clarify' and not re.search(r'poste|montant|devise|variable|amount|currency|item', question):
            return False
    return True


def render(request, state, analysis, issues, prior_focus):
    current = request.context.current
    composer = FinancialResponseComposer(request.language, current.period, analysis.evidence)
    say, money = composer.phrase, composer.amount
    baseline = [e for e in analysis.evidence if e.period == current.period and e.metric in ('revenue', 'expenses', 'net_flow')]
    evidence = list(baseline)
    assumptions, results, parts, actions, limits = [], [], [], [], []
    facts = {fact.key: fact for fact in state.facts}
    state.awaiting = None
    question_override = None
    for fact in state.facts:
        if fact.value is None:
            continue
        row = Evidence(evidence_id='decl_' + fact.key, metric='declared_' + fact.key,
            period=_period(fact, current.period), value=fact.value,
            unit='days' if fact.key == 'customer_delay_days' else 'millimes', method='merchant_declaration_unverified')
        evidence.append(row)
        label = say('Remboursement déclaré', 'Declared repayment') if fact.key == 'monthly_repayment' and fact.horizon != 'monthly' else say(*LABELS[fact.key])
        value = str(fact.value) + say(' jours', ' days') if row.unit == 'days' else money(fact.value)
        assumptions.append(Statement(kind='USER_ASSUMPTION', text=f'{label} : {value}.', evidence_refs=[row.evidence_id]))

    def derived(metric, value, fr, en, period=None, unit='millimes'):
        row = Evidence(evidence_id='calc_' + metric, metric=metric, period=period or current.period,
                       value=value, unit=unit, method='deterministic_dialogue_from_declared_assumptions')
        evidence.append(row)
        text = say(fr, en) + ' : ' + (money(value) if unit == 'millimes' else str(value) + ' %') + '.'
        results.append(Statement(kind='SIMULATED_RESULT', text=text, evidence_refs=[row.evidence_id]))
        return text

    payments, receipts = facts.get('expected_payments'), facts.get('expected_receipts')
    known_flows = payments and receipts and payments.value is not None and receipts.value is not None
    if issues and any(issue != 'untrusted_instruction' for issue in issues):
        parts.append(say('Je préfère préciser la devise, le montant ou le poste avant de calculer.',
                         'I need to clarify the currency, amount or item before calculating.'))
        state.awaiting = 'clarify'
    elif known_flows:
        same_window = payments.horizon == receipts.horizon and payments.horizon in ('this_week', 'next_week', 'monthly')
        if same_window and _period(payments, current.period) == _period(receipts, current.period):
            state.forecast_horizon = payments.horizon
            forecast = _period(payments, current.period)
            if forecast.end < today() and payments.horizon in ('this_week', 'next_week'):
                parts.append(say('Ces attentes concernent une semaine passée ; elles ne sont pas reportées automatiquement à la semaine courante.',
                                 'Those expectations concern a past week and are not rolled into the current week.'))
                state.awaiting = 'expected_flows'
            else:
                movement = receipts.value - payments.value
                parts.append(say(f'À partir de vos déclarations, encaissements attendus de {money(receipts.value)} et paiements prévus de {money(payments.value)}.',
                                 f'Using your declarations: expected receipts of {money(receipts.value)} and planned payments of {money(payments.value)}.'))
                parts.append(derived('expected_net_movement', movement, 'Mouvement net prévisionnel de ces flux', 'Projected net movement of these flows', forecast))
                if movement < 0:
                    parts.append(say('Ces attentes laissent un écart à couvrir ; cela ne suffit pas à connaître votre solde actuel.',
                                     'These expectations leave a gap to cover; they do not establish your current balance.'))
                parts.append(say('Ce calcul conditionnel est distinct du mois historique sélectionné ; ce n’est ni votre solde bancaire ni une rentrée garantie.',
                                 'This conditional calculation is separate from the selected historical month; it is neither your bank balance nor a guaranteed receipt.'))
                actions.append(say('Vérifiez les dates précises : un paiement avant un encaissement peut créer une tension temporaire, même si le mouvement total est positif.',
                                   'Check exact due dates: a payment before a receipt can create a temporary shortfall even when total net movement is positive.') if movement >= 0 else say(
                                   'Priorisez les échéances proches et vérifiez les encaissements confirmés avant un nouvel engagement ; un paiement plus précoce peut accentuer la tension.',
                                   'Prioritize near-term due dates and check confirmed receipts before new commitments; earlier payments can increase the shortfall.'))
                cash = facts.get('available_cash')
                if cash is None:
                    state.awaiting, state.focus = 'available_cash', 'available_cash'
                elif cash.value is not None:
                    parts.append(derived('conditional_ending_cash', cash.value + movement,
                        'Réserve finale simulée si tous ces flux se réalisent', 'Simulated closing reserve if all these flows occur', forecast))
                    if payments.value > cash.value:
                        parts.append(say('La réserve déclarée seule ne couvre pas tous les paiements avant les encaissements.',
                                         'The declared reserve alone does not cover all payments before receipts arrive.'))
                if not same_window:
                    state.awaiting = 'horizon'
        else:
            parts.append(say('Les deux montants sont déclarés, mais leur période commune n’est pas établie ; je ne les additionne pas à votre flux historique.',
                             'Both amounts are declared, but a common period is not established; I will not add them to your historical flow.'))
            state.awaiting = 'horizon'
    if state.topic == 'bank_balance':
        cash = facts.get('available_cash')
        parts.append(say('Je n’ai pas accès à votre solde bancaire actuel. Le flux net enregistré ne permet pas de le déduire.',
                         'I do not have your current bank balance. Recorded net flow cannot establish it.'))
        if cash and cash.value is not None:
            parts.append(say(f'Vous avez déclaré une réserve de {money(cash.value)} ; elle n’est pas vérifiée par une banque.',
                             f'You declared a reserve of {money(cash.value)}; it is not bank-verified.'))
        else:
            state.awaiting, state.focus = 'available_cash', 'available_cash'
        actions.append(say('Consultez le solde de votre compte et rapprochez-le des paiements et encaissements à venir.',
                           'Check your account balance and reconcile it with upcoming payments and receipts.'))
    if state.topic == 'debt' or (state.topic == 'overview' and any(key in facts for key in ('debt_balance', 'monthly_repayment'))):
        debt, repayment = facts.get('debt_balance'), facts.get('monthly_repayment')
        if debt and debt.value == 0:
            parts.append(say('Vous déclarez ne pas avoir de crédit. Je conserve cette précision sans inventer de remboursement.',
                             'You report having no loan. I retain that clarification without inventing an installment.'))
        elif debt and debt.value is not None:
            parts.append(say(f'Vous déclarez une dette restante de {money(debt.value)}, non vérifiée indépendamment.',
                             f'You declare outstanding debt of {money(debt.value)}, not independently verified.'))
        elif 'declared_debt_exists' in state.notes:
            parts.append(say('Vous signalez un crédit, dont le montant et les échéances restent à préciser.',
                             'You report a loan, whose amount and schedule are still unknown.'))
        if repayment and repayment.value is not None:
            parts.append(say(f'Votre remboursement déclaré est de {money(repayment.value)} par mois.' if repayment.horizon == 'monthly'
                             else f'Vous mentionnez un remboursement de {money(repayment.value)}, dont la cadence reste à préciser.',
                             f'Your declared repayment is {money(repayment.value)} per month.' if repayment.horizon == 'monthly'
                             else f'You mention a repayment of {money(repayment.value)}, with its schedule still unknown.'))
            full_month = current.period.cadence == 'month' and current.period.start.day == 1 and current.period.days == monthrange(current.period.start.year, current.period.start.month)[1] and current.coverage != 'partial'
            if repayment.horizon == 'monthly' and full_month:
                flow = current.revenue_millimes - current.expenses_millimes
                gap = repayment.value - flow
                if gap > 0:
                    parts.append(derived('repayment_above_recorded_flow', gap,
                        'Écart entre mensualité déclarée et flux net enregistré du mois', 'Gap between declared installment and recorded monthly net flow'))
                limits.append(say('Le remboursement peut déjà figurer dans les dépenses enregistrées ; il n’est pas soustrait une seconde fois. Cette comparaison ne prouve pas une capacité de remboursement.',
                                  'The repayment may already be included in recorded expenses; it is not deducted again. This comparison does not establish repayment capacity.'))
            else:
                state.awaiting, state.focus = 'repayment_schedule', 'monthly_repayment'
                question_override = say('S’agit-il d’une mensualité ?', 'Is that a monthly installment?')
        elif not (debt and debt.value == 0):
            state.awaiting, state.focus = 'repayment_schedule', 'monthly_repayment'
        actions.append(say('Rapprochez les échéances déclarées des dates d’encaissement et des autres engagements avant de décider.',
                           'Compare declared due dates with receipt dates and other commitments before deciding.'))
    if state.topic == 'inventory':
        stock = facts.get('stock_purchase')
        parts.append(say('Un flux enregistré positif ne suffit pas à décider d’un achat de stock.',
                         'Positive recorded net flow is not enough to decide on a stock purchase.'))
        if stock and stock.value is not None:
            parts.append(say(f'L’achat envisagé est de {money(stock.value)} selon votre déclaration.',
                             f'The proposed purchase is {money(stock.value)} according to your declaration.'))
            actions.append(say('Comparez le stock restant et les ventes attendues ; vérifiez les conditions fournisseur et si cet achat est déjà inclus dans vos paiements prévus.',
                               'Compare inventory on hand and expected sales; check supplier terms and whether the purchase is already included in planned payments.'))
        else:
            state.awaiting, state.focus = 'stock_cost', 'stock_purchase'
    if 'supplier_advance' in state.notes:
        parts.append(say('Vous signalez un paiement fournisseur anticipé ; son calendrier peut avancer la sortie avant les ventes.',
                         'You report an upfront supplier payment; it can bring the outflow forward before sales.'))
        actions.append(say('Vérifiez une livraison ou un paiement échelonné avec le fournisseur sans compter sur des recettes non encore encaissées.',
                           'Review staged delivery or payment with the supplier without relying on receipts not yet collected.'))
    delay = facts.get('customer_delay_days')
    if delay and delay.value is not None:
        parts.append(say(f'Vous déclarez un retard client de {delay.value} jours ; les ventes et les encaissements doivent rester distincts.',
                         f'You report a customer delay of {delay.value} days; sales and cash receipts remain distinct.'))
        actions.append(say('Relancez les échéances clients et décalez les encaissements attendus dans votre calendrier.',
                           'Follow up customer due dates and shift expected receipts in your schedule.'))
    if facts.get('fixed_charges') and facts['fixed_charges'].provenance == 'UNKNOWN':
        parts.append(say('Vos charges fixes restent inconnues. Le registre ne distingue pas automatiquement les charges récurrentes des achats ponctuels ; je n’invente pas leur montant.',
                         'Your fixed costs remain unknown. The ledger does not automatically distinguish recurring costs from one-off purchases; I will not invent their amount.'))
        actions.append(say('Reprenez les loyers, abonnements et autres engagements dans vos pièces et vérifiez leur fréquence avant de les classer comme charges fixes.',
                           'Review rent, subscriptions and other commitments in your documents and verify their frequency before classifying them as fixed costs.'))
    if re.search(r'ca veut dire|cela signifie|what does (?:it|that) mean', normalize(request.question)):
        parts = [say('Le flux net enregistré est la différence entre les revenus et les dépenses du registre. Il ne donne ni le bénéfice comptable ni le solde bancaire. Une projection décrit uniquement ce qui se passerait si les hypothèses déclarées se réalisent.',
                     'Recorded net flow is the difference between recorded revenue and expenses. It establishes neither accounting profit nor a bank balance. A projection describes only what would happen if the declared assumptions occur.')]
        state.awaiting = None
        question_override = None
    if not parts:
        parts.append(composer.cashflow())
        parts.append(say('Je peux relier cette situation à vos prochaines décisions ; les déclarations de la conversation restent distinctes du registre.',
                         'I can connect this situation to upcoming decisions; conversational declarations remain separate from the ledger.'))
        if state.topic in ('cashflow', 'general') and not known_flows:
            if payments and payments.value is not None:
                parts.append(say(f'Vous prévoyez un paiement de {money(payments.value)}.', f'You expect a payment of {money(payments.value)}.'))
                question_override = say('Quels encaissements attendez-vous sur la même période ?', 'Which receipts do you expect over the same period?')
            if receipts and receipts.value is not None:
                parts.append(say(f'Vous attendez un encaissement de {money(receipts.value)}.', f'You expect a receipt of {money(receipts.value)}.'))
                question_override = say('Quels paiements sont prévus sur cette période ?', 'Which payments are planned over that period?')
            state.awaiting = 'expected_flows'
        actions.append(say('Priorisez les échéances proches, rapprochez les dépenses récurrentes du registre et vérifiez les encaissements attendus avant un nouvel engagement.',
                           'Prioritize near-term due dates, review recurring recorded costs and check expected receipts before new commitments.'))
        if state.topic == 'overview':
            parts.append(composer.expenses())
        if current.expenses_millimes > current.revenue_millimes:
            parts.append(say('Les dépenses enregistrées dépassent les revenus ; examinez d’abord les principaux postes sans en déduire une insolvabilité.',
                             'Recorded expenses exceed revenue; review the main categories without inferring insolvency.'))
            parts.append(composer.expenses())
        if current.transaction_count and current.justified_count is not None and current.justified_count < current.transaction_count:
            actions.append(say('Rassemblez les factures et reçus manquants ; leur absence ne prouve pas une fraude.',
                               'Collect missing invoices and receipts; their absence does not prove fraud.'))
    # Exact percentage tools apply to one unambiguous declared target without changing its baseline.
    percent = re.search(r'(?<!\d)(\d+(?:[.,]\d{1,4})?)\s*%', normalize(request.question))
    if re.search(HYPOTHETICAL, normalize(request.question)) and percent:
        focus = prior_focus
        if focus and focus in facts and facts[focus].value is not None and bool(re.search(UP, normalize(request.question))) != bool(re.search(DOWN, normalize(request.question))):
            adjustment = Decimal(percent[1].replace(',', '.'))
            if re.search(r'baiss|diminu|decreas|drop|reduc', normalize(request.question)):
                adjustment = -adjustment
            if -100 <= adjustment <= 1000:
                value = int((Decimal(facts[focus].value) * (1 + adjustment / 100)).quantize(Decimal('1'), rounding=ROUND_HALF_UP))
                if value <= 10**15:
                    change = Evidence(evidence_id='decl_change_percent', metric='declared_change_percent', period=current.period,
                        value=adjustment, unit='percent', method='merchant_declaration_hypothetical_change')
                    evidence.append(change)
                    assumptions.append(Statement(kind='USER_ASSUMPTION', text=say('Variation hypothétique déclarée', 'Declared hypothetical change')
                        + ' : ' + composer.number(adjustment) + ' %.', evidence_refs=[change.evidence_id]))
                    parts.append(derived('scenario_' + focus, value, 'Montant hypothétique du poste déclaré', 'Hypothetical value of the declared item'))
                    if focus == 'expected_payments' and receipts and receipts.value is not None:
                        parts.append(derived('scenario_expected_net_movement', receipts.value - value,
                                             'Mouvement net sous cette hypothèse', 'Net movement under this assumption', _period(receipts, current.period)))
                    state.awaiting = None
                else:
                    parts = [say('Le montant simulé dépasse la plage monétaire prise en charge.', 'The simulated amount exceeds the supported monetary range.')]
                    results = []
                    evidence = [row for row in evidence if not row.method.startswith('deterministic_dialogue')]
                    state.awaiting = 'clarify'
            else:
                parts = [say('Le pourcentage dépasse la plage de simulation prise en charge.', 'The percentage exceeds the supported simulation range.')]
                results = []
                evidence = [row for row in evidence if not row.method.startswith('deterministic_dialogue')]
                state.awaiting = 'clarify'
        else:
            parts = [say('Le poste auquel « ça » se rapporte reste ambigu ; je ne choisis pas une variable à votre place.',
                         'The item referred to by that remains ambiguous; I will not choose a variable for you.')]
            results = []
            evidence = [row for row in evidence if not row.method.startswith('deterministic_dialogue')]
            state.awaiting = 'clarify'
    elif re.search(HYPOTHETICAL, normalize(request.question)):
        parts = [say('Il manque un changement chiffré pour cette hypothèse ; je ne le choisis pas à votre place.',
                     'This hypothesis needs a numerical adjustment; I will not choose it for you.')]
        results = []
        evidence = [row for row in evidence if not row.method.startswith('deterministic_dialogue')]
        state.awaiting = 'clarify'
        question_override = say('Quel montant ou pourcentage souhaitez-vous tester, et pour quel poste ?',
                                'Which amount or percentage would you like to test, and for which item?')
    if any(fact.value for fact in state.facts):
        limits.append(say('Les déclarations de la conversation ne sont pas des transactions vérifiées du registre.',
                          'Conversation declarations are not verified ledger transactions.'))
    if receipts and receipts.value is not None:
        limits.append(say('Les encaissements attendus restent incertains.', 'Expected receipts remain uncertain.'))
    follow_up = question_override or (say(*QUESTIONS[state.awaiting]) if state.awaiting in QUESTIONS else None)
    evidence = list({row.evidence_id: row for row in [*evidence, *composer.used.values()]}.values())
    recorded_ids = {row.evidence_id for row in analysis.evidence}
    return AdvisorResponse(answer='\n\n'.join(filter(None, parts)), conversation_state=state,
        evidence=evidence, used_evidence_refs=[row.evidence_id for row in evidence],
        observed_facts=[observed(row, request.language) for row in evidence if row.evidence_id in recorded_ids],
        user_assumptions=assumptions, simulated_results=results, limitations=limits,
        recommended_actions=[Statement(kind='RECOMMENDED_ACTION', text=action,
                             evidence_refs=[row.evidence_id for row in evidence]) for action in dict.fromkeys(actions)],
        follow_up_question=follow_up)
