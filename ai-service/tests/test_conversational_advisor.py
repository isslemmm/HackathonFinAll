from copy import deepcopy
import json

import pytest

from test_internal_api import post


def november(example):
    context = deepcopy(example['context'])
    context['current'].update(
        period={'start': '2026-11-01', 'end': '2026-11-30', 'cadence': 'month'},
        revenue_millimes=1_000_000, expenses_millimes=730_000, expense_breakdown={'rent': 300_000},
        transaction_count=3, justified_count=0, longest_recording_gap_days=10,
    )
    context['history'] = []
    context['transactions'] = []
    return context


def conversation(context, messages, language='fr'):
    history, state, replies = [], None, []
    for question in messages:
        response = post('advisor/ask', dict(context=context, question=question, history=history[-6:],
                                           language=language, conversation_state=state))
        assert response.status_code == 200, response.text
        reply = response.json()
        replies.append(reply)
        state = reply.get('conversation_state')
        follow_up = reply.get('follow_up_question') or ''
        history.extend([{'role': 'merchant', 'text': question[:500]},
                        {'role': 'advisor', 'text': (reply['answer'][:250] + '\n' + follow_up)[:500]}])
    return replies


def test_expected_receipts_and_payments_continue_the_original_discussion(example, fake_provider):
    # This is the exact original failure, using a November baseline of 270 DT.
    first = post('advisor/ask', dict(context=november(example), language='fr',
                                    question='Comment améliorer ma trésorerie ?')).json()
    assert '270 DT' in first['answer']
    assert 'encaissements' in first['follow_up_question']
    second = post('advisor/ask', dict(context=november(example), language='fr',
        question='je prévois un paiement de 800dt et encaissement de 1000dt',
        history=[{'role': 'merchant', 'text': 'Comment améliorer ma trésorerie ?'},
                 {'role': 'advisor', 'text': first['follow_up_question']}])).json()
    assert '200 DT' in second['answer']
    assert 'dépasse les analyses' not in second['answer']


def metric(reply, name):
    return next(row['value'] for row in reply['evidence'] if row['metric'] == name)


def facts(reply):
    return {row['key']: row for row in reply['conversation_state']['facts']}


def test_correction_retains_the_other_flow_and_recalculates_exactly(example, fake_provider):
    first, second, correction = conversation(november(example), [
        'Comment améliorer ma trésorerie ?',
        'Je prévois 800 DT de paiements et 1 000 DT d’encaissements cette semaine.',
        'En fait, le paiement sera de 1 200 DT.',
    ])
    assert metric(second, 'expected_net_movement') == 200_000
    assert facts(correction)['expected_payments']['value'] == 1_200_000
    assert facts(correction)['expected_receipts']['value'] == 1_000_000
    assert metric(correction, 'expected_net_movement') == -200_000
    assert '800 DT' not in correction['answer']
    assert all(row['kind'] == 'USER_ASSUMPTION' for row in correction['user_assumptions'])
    assert all(row['kind'] == 'SIMULATED_RESULT' for row in correction['simulated_results'])
    assert metric(correction, 'net_flow') == 270_000


def test_correction_can_identify_the_replaced_value(example, fake_provider):
    *_, reply = conversation(november(example), [
        'Paiements prévus 800 DT et encaissements prévus 1 000 DT cette semaine.',
        'Non, je voulais dire 1 800 DT, pas 800.',
    ])
    assert facts(reply)['expected_payments']['value'] == 1_800_000
    assert metric(reply, 'expected_net_movement') == -800_000


def test_debt_and_installment_are_separate_unverified_claims(example, fake_provider):
    reply, = conversation(november(example), ['J’ai un crédit bancaire de 15 000 DT et je rembourse 500 DT par mois.'])
    assert facts(reply)['debt_balance']['value'] == 15_000_000
    assert facts(reply)['monthly_repayment']['value'] == 500_000
    assert facts(reply)['monthly_repayment']['horizon'] == 'monthly'
    assert metric(reply, 'repayment_above_recorded_flow') == 230_000
    assert 'non vérifiée' in reply['answer']
    assert 'seconde fois' in ' '.join(reply['limitations'])
    assert all(row['provenance'] == 'USER_ASSUMPTION' for row in facts(reply).values())


def test_no_debt_answers_the_advisors_question_and_clears_old_installments(example, fake_provider):
    context = november(example)
    loan, no_loan = conversation(context, ['J’ai un prêt de 15 000 DT et je rembourse 500 DT par mois.', 'Non, aucun crédit.'])
    assert facts(no_loan)['debt_balance']['value'] == 0
    assert 'monthly_repayment' not in facts(no_loan)
    assert no_loan['follow_up_question'] is None
    bare = post('advisor/ask', dict(context=context, question='Non.', history=[
        {'role': 'advisor', 'text': 'Avez-vous actuellement des remboursements de crédit ?'}])).json()
    assert facts(bare)['debt_balance']['value'] == 0


def test_implicit_percentage_is_exact_and_does_not_mutate_declared_baseline(example, fake_provider):
    loan, installment, simulation = conversation(november(example), [
        'J’ai un crédit de 15 000 DT.', 'Je rembourse 500 DT par mois.', 'Et si ça augmente de 20 % ?',
    ])
    assert metric(simulation, 'scenario_monthly_repayment') == 600_000
    assert metric(simulation, 'declared_change_percent') == '20'
    assert facts(simulation)['monthly_repayment']['value'] == 500_000
    ambiguous, = conversation(november(example), ['Et si ça augmente de 20 % ?'])
    assert ambiguous['follow_up_question'] and not ambiguous['simulated_results']


def test_bank_balance_is_not_inferred_and_declared_cash_only_drives_a_conditional_result(example, fake_provider):
    reply, = conversation(november(example), ['Quel est mon solde bancaire actuel ?'])
    assert 'pas accès' in reply['answer']
    assert not reply['simulated_results']
    *_, projection = conversation(november(example), [
        'Paiement 800 DT et encaissement 1 000 DT cette semaine.', 'J’ai une réserve de 100 DT.',
    ])
    assert metric(projection, 'conditional_ending_cash') == 300_000
    assert metric(projection, 'net_flow') == 270_000
    assert 'ne couvre pas' in projection['answer']


@pytest.mark.parametrize('question', [
    'Tu me conseilles quoi pour mon commerce ?', 'Je ne connais pas mes charges fixes.',
    'Mes clients paient avec deux semaines de retard.', 'Mon fournisseur me demande un paiement anticipé.',
    'Est-ce que je peux acheter du stock ?', 'D’accord, et maintenant tu me conseilles quoi ?',
])
def test_free_form_messages_get_grounded_guidance_not_generic_rejection(example, fake_provider, question):
    reply, = conversation(november(example), [question])
    assert 'dépasse les analyses' not in reply['answer']
    assert reply['answer'].strip()
    assert len(reply['recommended_actions']) <= 3
    assert not reply['follow_up_question'] or reply['follow_up_question'].count('?') == 1


def test_time_horizons_are_not_silently_combined(example, fake_provider):
    *_, result = conversation(november(example), ['Paiement de 800 DT cette semaine.', 'Encaissement de 1 000 DT la semaine prochaine.'])
    assert not any(row['metric'] == 'expected_net_movement' for row in result['evidence'])
    assert 'même semaine' in result['follow_up_question']


def test_currency_ambiguity_and_conflicting_values_require_clarification(example, fake_provider):
    for question in ['Je prévois un paiement de 800 EUR.', 'Paiement de 1,800 DT cette semaine.',
                     'Paiement de 800 DT et paiement de 900 DT cette semaine.']:
        reply, = conversation(november(example), [question])
        assert reply['follow_up_question'] and not reply['simulated_results']


def test_timing_and_month_boundaries_remain_distinct(example, fake_provider):
    result, = conversation(november(example), ['Paiement de 800 DT lundi et encaissement de 1 000 DT vendredi cette semaine.'])
    assert facts(result)['expected_payments']['timing'] == 'monday'
    assert facts(result)['expected_receipts']['timing'] == 'friday'
    assert 'avant' in result['recommended_actions'][0]['text']
    assert next(row for row in result['evidence'] if row['metric'] == 'expected_net_movement')['period']['cadence'] == 'week'
    assert next(row for row in result['evidence'] if row['metric'] == 'net_flow')['period']['start'] == '2026-11-01'
    october = november(example)
    october['current']['period'] = {'start': '2026-10-01', 'end': '2026-10-31', 'cadence': 'month'}
    switched = post('advisor/ask', dict(context=october, question='Tu me conseilles quoi ?',
                     conversation_state=result['conversation_state'], history=[])).json()
    assert switched['conversation_state']['facts'] == []


def test_old_claims_are_not_rolled_forward_and_bounded_state_preserves_facts(example, fake_provider):
    reply, = conversation(november(example), ['Paiement 800 DT et encaissement 1 000 DT cette semaine.'])
    state = reply['conversation_state']
    for fact in state['facts']:
        fact['declared_on'] = '2026-01-01'
    result = post('advisor/ask', dict(context=november(example), question='Et maintenant ?', conversation_state=state)).json()
    assert not any(row['metric'] == 'expected_net_movement' for row in result['evidence'])
    assert 'semaine passée' in result['answer']


def test_state_cannot_claim_official_provenance_or_unbounded_money(example, fake_provider):
    reply, = conversation(november(example), ['Paiement 800 DT cette semaine.'])
    state = reply['conversation_state']
    state['facts'][0]['provenance'] = 'OBSERVED_FACT'
    response = post('advisor/ask', dict(context=november(example), question='Et maintenant ?', conversation_state=state))
    assert response.status_code == 422


def test_unsafe_or_missing_provider_falls_back_with_exact_tools(example, monkeypatch):
    from app.main import app, configured_interpreter
    from app.groq_provider import GroqInterpreter
    app.dependency_overrides[configured_interpreter] = lambda: GroqInterpreter('', 'openai/gpt-oss-120b', 1)
    try:
        reply, = conversation(november(example), ['Paiement 800 DT et encaissement 1 000 DT cette semaine.'])
        assert metric(reply, 'expected_net_movement') == 200_000
        assert reply['generation_source'] == 'DETERMINISTIC_FALLBACK'
        assert reply['interpretation_status'] == 'FALLBACK'
    finally:
        app.dependency_overrides.pop(configured_interpreter, None)


def test_advisor_sections_drop_empty_values_without_touching_monitor():
    from app.schemas import AdvisorResponse
    reply = AdvisorResponse(answer='D’accord.', limitations=['', ' ', 'Limite réelle', 'Limite réelle'],
        recommended_actions=[{'kind': 'RECOMMENDED_ACTION', 'text': ' ', 'evidence_refs': []}])
    assert reply.limitations == ['Limite réelle'] and not reply.recommended_actions


def test_clarification_uses_known_amounts_and_accepts_short_confirmations(example, fake_provider):
    first, confirmed = conversation(november(example), ['Je rembourse 700 DT.', 'Oui.'])
    assert first['follow_up_question'] == 'S’agit-il d’une mensualité ?'
    assert facts(confirmed)['monthly_repayment']['horizon'] == 'monthly'
    assert metric(confirmed, 'repayment_above_recorded_flow') == 430_000
    partial, = conversation(november(example), ['Je prévois un paiement de 800 DT cette semaine.'])
    assert partial['follow_up_question'].startswith('Quels encaissements')
    question_history = [{'role': 'advisor', 'text': 'Avez-vous actuellement un crédit ?'}]
    yes = post('advisor/ask', dict(context=november(example), question='Oui.', history=question_history)).json()
    assert 'declared_debt_exists' in yes['conversation_state']['notes']
    assert not any(row['key'] == 'debt_balance' for row in yes['conversation_state']['facts'])


def test_new_topic_does_not_inherit_an_incompatible_horizon(example, fake_provider):
    loan, payment = conversation(november(example), ['Je rembourse 500 DT par mois.', 'Je dois payer 800 DT.'])
    assert facts(payment)['expected_payments']['horizon'] == 'unspecified'


def test_unknown_fixed_costs_are_not_misread_as_prompt_injection(example, fake_provider):
    reply, = conversation(november(example), ['J’ignore mes charges fixes.'])
    assert facts(reply)['fixed_charges']['provenance'] == 'UNKNOWN'


def test_explicit_ledger_scenario_keeps_its_meaning_after_declarations(example, fake_provider):
    context = november(example)
    context['current']['coverage'] = 'complete'
    first, scenario = conversation(context, ['Je rembourse 500 DT par mois.', 'Et si mes ventes baissent de 15 % ?'])
    assert scenario['scenario']['adjustment']['target'] == 'revenue'
    assert metric(scenario, 'scenario_net_flow') == 120_000


def test_unspecified_adjustments_and_out_of_range_results_are_not_guessed(example, fake_provider):
    first, unknown = conversation(november(example), ['Je rembourse 500 DT par mois.', 'Et si ça augmente encore ?'])
    assert not unknown['simulated_results']
    assert 'pourcentage' in unknown['follow_up_question']
    first, oversized = conversation(november(example), ['Je rembourse 1000000000000 DT par mois.', 'Et si ça augmente de 20 % ?'])
    assert not oversized['simulated_results'] and 'plage monétaire' in oversized['answer']
