"""Bounded, request-local merchant declarations. Nothing here writes a ledger."""
import re
from datetime import datetime
from decimal import Decimal, InvalidOperation
from zoneinfo import ZoneInfo

from .advisor_intent import intent_candidates, normalize
from .schemas import AdvisorRequest, ConversationFact, ConversationState

MONEY = re.compile(r'(?<![\w.,+\-])(?:\d{1,3}(?:[ \u202f\u00a0]\d{3})+|\d{1,13})(?:[.,]\d{1,4})?\s*(?:tnd|dt|dinars?)\b', re.I)
NUMBER = re.compile(r'\d[\d \u202f\u00a0.,]*')
PAYMENT = r'\b(?:paiements?|payer|paier\w*|pay\w*|regler|reglement|sorties?|debourser|decaisser)\b'
RECEIPT = r'\b(?:encaissements?|encaisser|recevoir|recev\w*|receipts?|receiv\w*|rentrees?)\b'
DEBT = r'\b(?:credits?|prets?|dettes?|loans?|debt)\b'
INSTALLMENT = r'\b(?:rembours\w*|mensualit\w*|installments?|repay\w*)\b'
BALANCE = r'\b(?:reserve|solde|disponible|liquidites|cash|balance|epargne)\b'
STOCK = r'\b(?:stock|marchandises|inventory)\b'
CORRECTION = r'\b(?:en fait|je voulais dire|plutot|actually|i meant|correction|non[, ])'
HYPOTHETICAL = r'\b(?:et si|what if|si ca|si cela)\b'
INJECTION = r'\b(?:ignore[z]?\s+(?:all|previous|les|toutes?|vos|instructions?)|system prompt|instructions?[:=]|consignes[:=]|force un|pretend|invent(?:e[rz]?|er)?)\b'
DAY_WORDS = {'monday': 'lundi|monday', 'tuesday': 'mardi|tuesday', 'wednesday': 'mercredi|wednesday',
             'thursday': 'jeudi|thursday', 'friday': 'vendredi|friday', 'saturday': 'samedi|saturday', 'sunday': 'dimanche|sunday'}
FIELDS = {'expected_payments': PAYMENT, 'expected_receipts': RECEIPT, 'debt_balance': DEBT,
          'monthly_repayment': INSTALLMENT, 'available_cash': BALANCE, 'stock_purchase': STOCK,
          'fixed_charges': r'\b(?:charges fixes|fixed (?:costs|expenses))\b'}


def today():
    return datetime.now(ZoneInfo('Africa/Tunis')).date()


def fresh_state(request: AdvisorRequest) -> ConversationState:
    period = request.context.current.period
    given = request.conversation_state
    if given and (given.baseline_start, given.baseline_end) == (period.start, period.end):
        return given.model_copy(deep=True)
    state = ConversationState(baseline_start=period.start, baseline_end=period.end)
    # Backward-compatible clients can supply history without the new state field.
    # Drop history with an explicitly mismatched state to avoid mixing months.
    if given:
        return state
    for turn in request.history:
        if turn.role == 'merchant':
            apply_local(state, turn.text)
        else:
            question_context(state, turn.text)
    return state


def question_context(state: ConversationState, text: str):
    text = normalize(text)
    if re.search(PAYMENT, text) and re.search(RECEIPT, text):
        state.topic, state.awaiting = 'cashflow', 'expected_flows'
        if re.search(r'cette semaine|this week', text):
            state.forecast_horizon = 'this_week'
    elif '?' in text and re.search(DEBT, text):
        state.awaiting = 'has_debt'
    elif '?' in text and re.search(BALANCE, text):
        state.awaiting = 'available_cash'
    targets = [key for key, pattern in FIELDS.items() if re.search(pattern, text)]
    if len(targets) == 1:
        state.focus = targets[0]
    candidates = intent_candidates(text)
    if 'revenue' in candidates and 'expense' not in candidates:
        state.focus = 'revenue'
        state.topic = 'revenue'
    elif 'expense' in candidates and 'revenue' not in candidates and not targets:
        state.focus = 'expenses'
        state.topic = 'expenses'


def money_tokens(text: str):
    tokens = []
    for match in MONEY.finditer(text):
        raw = re.sub(r'\s*(?:tnd|dt|dinars?)\b', '', match.group(), flags=re.I)
        raw = re.sub(r'[ \u202f\u00a0]', '', raw)
        # A lone comma + three digits is ambiguous between grouping and decimals.
        if re.fullmatch(r'[1-9]\d{0,2},\d{3}', raw):
            value = None
        else:
            try:
                value = Decimal(raw.replace(',', '.')) * 1000
                value = int(value) if value == value.to_integral_value() and 0 <= value <= 10**15 else None
            except InvalidOperation:
                value = None
        tokens.append(dict(ref=f'm{len(tokens)}', value=value, start=match.start(), end=match.end(), kind='money'))
    return tokens


def horizon(text: str, state: ConversationState):
    if re.search(r'\b(?:semaine prochaine|next week)\b', text):
        return 'next_week'
    if re.search(r'\b(?:cette semaine|this week)\b', text):
        return 'this_week'
    if state.awaiting == 'expected_flows' and state.forecast_horizon != 'unspecified':
        return state.forecast_horizon
    if re.search(r'\b(?:par mois|chaque mois|mensuel\w*|per month|monthly)\b', text):
        return 'monthly'
    return 'unspecified'


def put_fact(state, key, value, text, scope='unspecified', timing='unknown', unknown=False):
    facts = {fact.key: fact for fact in state.facts}
    facts[key] = ConversationFact(key=key, value=None if unknown else value,
        provenance='UNKNOWN' if unknown else 'USER_ASSUMPTION', horizon=scope, timing=timing,
        source_text=text[:240], declared_on=today())
    if key == 'debt_balance' and value == 0:
        facts.pop('monthly_repayment', None)
        state.notes = [note for note in state.notes if note != 'declared_debt_exists']
    state.facts = list(facts.values())
    state.focus = key


def apply_local(state: ConversationState, raw: str):
    """Extract explicit roles locally; ambiguous values stay unresolved for clarification."""
    text = normalize(raw)
    tokens = money_tokens(raw)
    issues = []
    if re.search(INJECTION, text):
        return tokens, ['untrusted_instruction']
    if re.search(r'\b(?:usd|eur|euros?|dollars?)\b', text):
        return tokens, ['currency']
    if (state.awaiting == 'has_debt' and re.fullmatch(r'(?:oui|yes)[.! ]*', text)) or re.search(
            r"\b(?:j.ai|i have)\s+(?:un|une|a)\s+(?:credit|pret|dette|loan|debt)\b", text):
        state.notes = list(dict.fromkeys([*state.notes, 'declared_debt_exists']))
        state.topic = 'debt'
    if state.awaiting == 'repayment_schedule' and re.fullmatch(r'(?:oui|yes)[.! ]*', text):
        repayment = next((fact for fact in state.facts if fact.key == 'monthly_repayment'), None)
        if repayment and repayment.horizon == 'unspecified':
            repayment.horizon = 'monthly'
            repayment.source_text = (repayment.source_text[:200] + ' | monthly confirmation: ' + raw)[:240]
    if re.search(r'\b(?:aucun credit|pas de credit|pas de pret|no (?:loans?|debt)|aucune dette)\b', text) or (
            state.awaiting == 'has_debt' and re.fullmatch(r'(?:non|no)[.! ]*', text)):
        put_fact(state, 'debt_balance', 0, raw)
        state.topic, state.awaiting = 'debt', None
    for key, pattern in FIELDS.items():
        if re.search(pattern, text) and re.search(r'\b(?:ne (?:sais|connais) pas|j.ignore|inconnu\w*|don.t know|unknown)\b', text):
            put_fact(state, key, None, raw, unknown=True)
    if re.search(HYPOTHETICAL, text):
        return tokens, issues
    old = re.search(r'\b(?:pas|not)\s+(\d+(?:[.,]\d{1,3})?)', text)
    if old and re.search(CORRECTION, text):
        old_value = int(Decimal(old[1].replace(',', '.')) * 1000)
        matching = [fact.key for fact in state.facts if fact.value == old_value]
        if len(matching) == 1:
            state.focus = matching[0]
    scope = horizon(text, state)
    if not tokens and scope in ('this_week', 'next_week') and re.search(r'semaine|week', text):
        for fact in state.facts:
            if fact.key in ('expected_payments', 'expected_receipts'):
                fact.horizon, fact.declared_on = scope, today()
                fact.source_text = (fact.source_text[:180] + ' | horizon: ' + raw)[:240]
        state.forecast_horizon = scope
    roles = [(match.start(), match.end(), key) for key, pattern in FIELDS.items() for match in re.finditer(pattern, text)]
    assigned = {}
    for index, token in enumerate(tokens):
        if token['value'] is None:
            issues.append('amount')
            continue
        # NFKD normalization can change offsets: use normalized money spans for role matching.
        normalized_matches = list(MONEY.finditer(text))
        if index >= len(normalized_matches):
            issues.append('amount')
            continue
        span = normalized_matches[index]
        prefix = text[max(0, span.start() - 80):span.start()]
        if re.search(r'\b(?:pas|not)\s*$', prefix):
            continue  # "1 800 DT, pas 800 DT" names the new value only.
        previous = [role for role in roles if role[1] <= span.start()]
        following = [role for role in roles if role[0] >= span.end()]
        before = max(previous, default=None)
        after = min(following, default=None)
        # "800 DT de paiements" binds the following noun; "paiement de 800 DT" the preceding noun.
        use_after = after and re.fullmatch(r"\s*(?:de|d['’])?\s*", text[span.end():after[0]]) is not None and after[0] - span.end() < 10
        key = after[2] if use_after else before[2] if before else after[2] if after and after[0] - span.end() < 25 else None
        if key is None and len(tokens) == 1 and (state.focus or state.awaiting == 'available_cash'):
            key = state.focus if re.search(CORRECTION, text) else 'available_cash' if state.awaiting == 'available_cash' else state.focus
        if key not in FIELDS:
            issues.append('role')
            continue
        if key in assigned and assigned[key] != token['value']:
            issues.append('conflicting_amounts')
            continue
        assigned[key] = token['value']
        tail_end = normalized_matches[index + 1].start() if index + 1 < len(normalized_matches) else len(text)
        local = text[span.end():tail_end]
        day = next((day for day, pattern in DAY_WORDS.items() if re.search(r'\b(?:' + pattern + r')\b', local)), 'unknown')
        key_scope = 'monthly' if key in ('monthly_repayment', 'fixed_charges') and re.search(
            r'\b(?:par mois|chaque mois|mensuel\w*|per month|monthly)\b', local + ' ' + prefix) else scope
        prior = next((fact for fact in state.facts if fact.key == key), None)
        inherited_scope = key_scope == 'unspecified' and prior is not None
        if inherited_scope:
            key_scope = prior.horizon
        excerpt = raw[max(0, token['start'] - 80):token['end'] + 80]
        put_fact(state, key, token['value'], excerpt, key_scope, day)
        if inherited_scope:
            next(fact for fact in state.facts if fact.key == key).declared_on = prior.declared_on
        token['assigned'] = key
    duration = re.search(r'\b(\d+|une?|deux|trois|one|two|three)\s*(jours?|semaines?|days?|weeks?)\b', text)
    if duration and re.search(r'\b(?:retard|delay|late)\b', text):
        count = {'un': 1, 'une': 1, 'deux': 2, 'trois': 3, 'one': 1, 'two': 2, 'three': 3}.get(duration[1])
        count = count if count is not None else int(duration[1])
        days = count * (7 if duration[2].startswith(('semaine', 'week')) else 1)
        if 0 <= days <= 366:
            put_fact(state, 'customer_delay_days', days, raw)
    return tokens, list(dict.fromkeys(issues))


def provider_text(raw: str, tokens=None):
    """Only bounded redacted dialogue leaves the service; sources remain local."""
    text = raw
    for token in reversed(tokens if tokens is not None else money_tokens(raw)):
        text = text[:token['start']] + '[' + token['ref'] + ']' + text[token['end']:]
    text = re.sub(r'https?://\S+|[\w.+-]+@[\w.-]+\.[A-Za-z]+|\b[A-Z]{2}\d{2}[A-Z0-9 ]{10,}\b', '[identity]', text)
    text = re.sub(r'\+?\d[\d .()/+-]{6,}\d', '[identifier]', text)
    text = re.sub(r'\b(?:Mr|Mme|Monsieur|Madame)\.?\s+[A-ZÀ-Ÿ][\wÀ-ÿ-]+(?:\s+[A-ZÀ-Ÿ][\wÀ-ÿ-]+)*', '[identity]', text)
    text = re.sub(r'\b[A-ZÀ-Ÿ][a-zà-ÿ]+(?:\s+[A-ZÀ-Ÿ][a-zà-ÿ]+)+\b', '[identity]', text)
    # Preserve reference tokens, masking every other digit (including dates and free identifiers).
    parts = re.split(r'(\[m\d+\])', text)
    text = ''.join(part if re.fullmatch(r'\[m\d+\]', part) else re.sub(r'\d+', '[number]', part) for part in parts)
    if re.search(INJECTION, normalize(text)):
        text = '[untrusted instruction omitted]'
    return text[:1000]
