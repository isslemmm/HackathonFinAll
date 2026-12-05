import re

from .advisor_intent import CATEGORY_WORDS, EXPENSE, REVENUE, known_category, matched, normalize
from .schemas import ConversationTurn

STOCK = {"stock", "stock_purchases"}
CORRECTION = r"^\s*(?:non\b|en fait\b|je voulais dire\b|je parlais\b|no\b|actually\b|i meant\b)"
PRONOUN = r"\b(?:si|if)\s+(?:elles?|ils?|they|it)\b"
INSTALLMENTS = r"\b(?:en (?:deux|trois|plusieurs|\d+) fois|echelonner|installments?|split (?:the )?payment|pay (?:it )?in (?:two|three|\d+) payments)\b"
BROUGHT_MORE = r"\b(?:j.ai achete plus|j.ai achete davantage|j.en ai achete plus|i bought more)\b"
EXPECT_DEMAND = r"\b(?:j.attends (?:beaucoup|plus) de clients|je m.attends a (?:plus|davantage) de clients|i expect more customers)\b"
STOCK_LEFT = r"\b(?:il me reste (?:beaucoup|encore|du stock)|j.ai encore du stock|i (?:still )?have (?:a lot of )?(?:stock|inventory) left)\b"
STOCK_SOLD = r"\b(?:j.ai vendu tout mon stock|i sold all (?:my|the) (?:stock|inventory))\b"


def merchant_history(history: list[ConversationTurn]) -> list[str]:
    return [normalize(turn.text) for turn in reversed(history) if turn.role == "merchant"]


def corrected_subject(text: str) -> str:
    if matched(CORRECTION, text):
        return re.split(r"[,;]\s*(?:pas|not)\b|\b(?:et pas|not the)\b", text, maxsplit=1)[0]
    return text


def referenced_target(history: list[str]) -> str | None:
    """Only recover an explicit topic, never a value or instruction, from history."""
    for turn in history:
        subject = corrected_subject(turn)
        categories = [key for key, pattern in CATEGORY_WORDS.items() if matched(pattern, subject)]
        revenue, expenses = matched(REVENUE, subject), matched(EXPENSE, subject)
        if len(categories) + revenue > 1 or (revenue and expenses):
            return None
        if categories:
            return {
                "stock_purchases": "stock purchases", "materials": "materials", "utilities": "utilities",
            }.get(categories[0], categories[0])
        if revenue or expenses:
            return "sales" if revenue else "expenses"
    return None


def inventory_declarations(question: str, history: list[str], categories: set[str]) -> tuple[str | None, list[str]]:
    flags = [name for name, pattern in (
        ("more", BROUGHT_MORE), ("demand", EXPECT_DEMAND), ("left", STOCK_LEFT), ("sold", STOCK_SOLD),
    ) if matched(pattern, question)]
    if not flags:
        return None, []
    category = known_category(corrected_subject(question), categories)
    explicit_stock = matched(r"\b(?:stock|marchandises|inventory)\b", question)
    previous = referenced_target(history)
    if category not in STOCK and not explicit_stock and previous != "stock purchases":
        return None, []
    # Current explicit declarations supersede earlier conversational claims.
    if "left" in flags and "sold" in flags:
        if re.search(STOCK_LEFT, question).start() > re.search(STOCK_SOLD, question).start():
            flags.remove("sold")
        else:
            flags.remove("left")
    return category if category in STOCK else ("stock" if "stock" in categories else "stock_purchases"), flags
