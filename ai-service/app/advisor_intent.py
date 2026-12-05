import re
import unicodedata
from decimal import Decimal

from pydantic import ValidationError

from .evidence_validator import verified_choices
from .llm_client import Interpreter
from .schemas import Language, ScenarioRequest

CATEGORY_WORDS = {
    "rent": r"\b(?:rent|loyer)\b",
    "stock_purchases": r"\b(?:stock purchases|inventory purchases|achats? (?:de stock|de marchandises)|reapprovisionnement)\b",
    "equipment": r"\b(?:equipment|equipement|machine)\b",
    "utilities": r"\b(?:utilities|electricite|energie)\b",
    "materials": r"\b(?:materials|matieres premieres)\b",
    "transport": r"\b(?:transport|livraisons?)\b",
    "insurance": r"\b(?:insurance|assurance)\b",
    "payroll": r"\b(?:payroll|salaires?)\b",
}
AMOUNT = re.compile(r"(?<![\d.,+\-])((?:\d{1,3}(?: \d{3})+|\d{1,12})(?:[.,]\d{1,4})?)\s*(%|tnd\b|dt\b|dinars?\b)")
UP = r"\b(?:increas\w*|ris\w*|rose|grew|grows?|augment\w*|hausse|add\w*|ajout\w*)\b"
DOWN = r"\b(?:decreas\w*|fell|fall\w*|drop\w*|reduc\w*|declin\w*|baiss\w*|diminu\w*|recul\w*)\b"
REVENUE = r"\b(?:revenu\w*|sales|turnover|recette\w*|ventes?|chiffre d.affaires)\b"
EXPENSE = r"\b(?:expenses?|depenses?|charges?|costs?|couts?|spending)\b"
FLOW = r"\b(?:cash\s*flow|net flow|flux|tresorerie)\b"
DECISION = r"\b(?:should|dois-je|devrais-je|faut-il|est-il utile|vaut-il mieux|est-ce une bonne idee|worth)\b"
IMPROVE = r"\b(?:amelior\w*|optimis\w*|renforc\w*|improv\w*|boost\w*|free up|liber\w*|redress\w*)\b"
BUY = r"\b(?:buy|purchas\w*|acquer\w*|achet\w*|afford|invest\w*)\b"
FOLLOW_UP = r"(?:why|pourquoi|tell me more|expliquez|and now|et maintenant|peux-tu preciser|plus de details)[?.! ]*"


def normalize(text: str) -> str:
    return "".join(char for char in unicodedata.normalize("NFKD", text.casefold()) if not unicodedata.combining(char))


def matched(pattern: str, text: str) -> bool:
    return bool(re.search(pattern, text))


def known_category(question: str, available: set[str]) -> str | None:
    category = next((name for name, pattern in CATEGORY_WORDS.items() if matched(pattern, question)), None)
    if category == "stock_purchases" and "stock" in available and category not in available:
        return "stock"
    return category


def intent_candidates(question: str) -> list[str]:
    has_flow, expense, revenue = (matched(pattern, question) for pattern in (FLOW, EXPENSE, REVENUE))
    has_category = any(matched(pattern, question) for pattern in CATEGORY_WORDS.values())
    decision = matched(DECISION, question)
    hypothetical = matched(r"\b(?:what if|what would happen|scenario|hypothe[sth]\w*|et si|que se passerait|simul\w*)\b", question)
    conditional = matched(r"\b(?:if|si)\b", question) and bool(AMOUNT.search(question))
    if hypothetical or (conditional and matched(f"{UP}|{DOWN}|{BUY}", question)):
        return ["scenario"]
    if re.fullmatch(FOLLOW_UP, question.strip()):
        return ["follow_up"]
    # Multi-part goals outrank a mention of a single accounting topic.
    contextual = (
        ("equipment", matched(CATEGORY_WORDS["equipment"], question) and matched(BUY, question)),
        ("data_gaps", matched(r"\b(?:manqu\w*|missing|need)\b", question)
         and matched(r"\b(?:inform\w*|data|donnee\w*|conseil\w*|conseill\w*|advise|know|evidence)\b", question)),
        ("health", matched(r"\b(?:sante|healthy|financial health|performance financiere|se porte|se passe pour mon commerce|doing financially|how (?:is|well is) (?:my|the) business doing)\b", question)),
        ("financing", matched(r"\b(?:financing|financement|emprunt|pret|loan)\b", question)
         and not matched(r"\b(?:qualify|eligib\w*|garant\w*|guarantee|certain\w*)\b", question)),
        ("supplier", matched(r"\b(?:fournisseurs?|suppliers?|wholesalers?|grossistes?)\b", question)),
        ("expense_decision", decision and (expense or has_category or matched(r"\b(?:achats?|spend\w*|depens\w*)\b", question))),
        ("liquidity_improve", has_flow and matched(IMPROVE, question)),
        ("overview", matched(r"\b(?:overview|resume|resumer|bilan|synthese|vue d.ensemble|situation financiere|point sur)\b", question)),
    )
    goals = [name for name, match in contextual if match]
    if goals:
        return goals
    general = (
        ("liquidity", matched(r"\b(?:afford|available cash|cash balance|profit\w*|solven\w*|creditworthy|eligible|eligib\w*|liquidit\w*|solde|benefice|puis-je acheter|puis-je financer)\b", question)),
        ("documentation", matched(r"\b(?:document\w*|records?|receipt\w*|justific\w*|facture\w*)\b", question)),
        ("anomaly", matched(r"\b(?:anomal\w*|unusual|outlier\w*|atypiqu\w*|duplicate\w*|doublon\w*|exceptional\w*|exceptionnel\w*)\b", question)),
        ("stability", matched(r"\b(?:stabl\w*|stabil\w*|volatil\w*|irregular\w*|irreguli\w*|varia(?:ble|bilite)|trend\w*|tendance\w*)\b", question)),
        ("flow", has_flow),
        ("expense", expense or has_category or matched(r"\b(?:spend\w*|stock\w*|achats?)\b", question)),
        ("revenue", revenue),
    )
    return [name for name, match in general if match]


async def choose_intent(question: str, language: Language, interpreter: Interpreter) -> str | None:
    candidates = intent_candidates(question)
    if len(candidates) < 2:
        return next(iter(candidates), None)
    if candidates[0] in ("liquidity", "stability", "anomaly", "documentation"):
        return candidates[0]
    # Only fixed vocabulary goes to the provider. The raw question and amounts stay local.
    options = {name: [f"s{index}"] for index, name in enumerate(candidates)}
    package = {
        "mode": "advisor_intent", "language": language,
        "items": [{"item": "i0", "pattern": "MERCHANT_GOAL", "options": options,
                   "signals": {"candidate_order": candidates, "asks_cause": matched(r"\b(?:why|pourquoi)\b", question),
                               "asks_decision": matched(DECISION, question),
                               "asks_improvement": matched(IMPROVE, question)}}],
    }
    selected = await verified_choices(interpreter, package, {"i0": {key: set(refs) for key, refs in options.items()}})
    return selected["i0"].option if "i0" in selected else candidates[0]


def adjustment(question: str) -> tuple[Decimal, str] | None:
    amounts = list(AMOUNT.finditer(question))
    if len(amounts) != 1:
        return None
    match = amounts[0]
    number, unit = match.groups()
    digits = number.replace(" ", "")
    # A comma followed by three digits can mean a thousands separator or millimes.
    if len(digits) > 17:
        return None
    if unit != "%" and re.fullmatch(r"[1-9]\d{0,2},\d{3}", digits):
        if not matched(r"\b(?:buy|afford|purchase|rent|expenses?|increase|decrease|sales|one-time)\b", question):
            return None
        digits = digits.replace(",", "")
    value = Decimal(digits.replace(",", "."))
    if unit != "%" and value * 1000 != (value * 1000).to_integral_value():
        return None
    if re.search(r"\d +$", question[:match.start()]):
        return None
    return value, unit


def parse_scenario(question: str, categories: set[str], *, equipment_purchase: bool = False) -> ScenarioRequest | None:
    entry = adjustment(question)
    if entry is None:
        return None
    value, unit = entry
    up, down = matched(UP, question), matched(DOWN, question)
    targets = [name for name, pattern in CATEGORY_WORDS.items() if matched(pattern, question)]
    revenue = matched(REVENUE, question)
    expenses = matched(EXPENSE, question)
    category = known_category(question, categories)
    exceptional = matched(r"\b(?:one-time|one off|ponctuel\w*|exceptionnel\w*|planned|prevu\w*)\b", question)
    one_time = (equipment_purchase or exceptional) and not revenue and len(targets) <= 1 and unit != "%" and not down
    if one_time:
        target, category = "one_time_expense", None
    elif len(targets) + revenue > 1 or (revenue and expenses) or up == down:
        return None
    elif revenue:
        target = "revenue"
    elif category:
        target = "expense_category"
    elif expenses:
        target = "expenses"
    else:
        return None
    if down:
        value = -value
    try:
        return ScenarioRequest(
            target=target, category=category, change_percent=value if unit == "%" else None,
            change_millimes=int(value * 1000) if unit != "%" else None,
        )
    except ValidationError:
        return None
