from calendar import monthrange
from decimal import Decimal

from .schemas import Evidence, Language, Period

Localized = tuple[str, str]


def localize(language: Language, text: Localized) -> str:
    return text[0 if language == "fr" else 1]


CATEGORIES: dict[str, Localized] = {
    "stock": ("Achats de marchandises", "Stock purchases"),
    "stock_purchases": ("Achats de marchandises", "Stock purchases"),
    "rent": ("Loyer", "Rent"),
    "materials": ("Matières premières", "Materials"),
    "equipment": ("Équipement", "Equipment"),
    "utilities": ("Eau, énergie et services", "Utilities"),
    "transport": ("Transport", "Transport"),
    "insurance": ("Assurance", "Insurance"),
    "payroll": ("Salaires", "Payroll"),
}
MONTHS = (
    ("janvier", "février", "mars", "avril", "mai", "juin", "juillet", "août", "septembre", "octobre", "novembre", "décembre"),
    ("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"),
)


class FinancialResponseComposer:
    """Render trader-facing comparisons from deterministic evidence."""

    def __init__(self, language: Language, period: Period, evidence: list[Evidence]):
        self.language = language
        self.period = period
        self.used: dict[str, Evidence] = {}
        self.items = [item for item in evidence if item.period == period]

    def phrase(self, fr: str, en: str) -> str:
        return localize(self.language, (fr, en))

    def get(self, metric: str, category: str | None = None) -> Evidence | None:
        item = next((item for item in self.items if item.metric == metric and item.category == category), None)
        if item:
            self.used[item.evidence_id] = item
        return item

    def number(self, value: int | Decimal) -> str:
        text = f"{value:,f}" if isinstance(value, Decimal) else f"{value:,d}"
        return text.translate(str.maketrans({",": "\u202f", ".": ","})) if self.language == "fr" else text

    def amount(self, millimes: int | Decimal) -> str:
        value = (Decimal(millimes) / 1000).normalize()
        return self.number(value) + " DT"

    def display(self, item: Evidence, signed: bool = False) -> str:
        self.used[item.evidence_id] = item
        if item.unit == "millimes":
            result = self.amount(item.value)
        else:
            suffix = self.phrase(" %", "%") if item.unit == "percent" else ""
            result = self.number(item.value) + suffix
        return "+" + result if signed and item.value > 0 else result

    def category(self, code: str) -> str:
        return localize(self.language, CATEGORIES.get(code, (code.replace("_", " ").capitalize(),) * 2))

    def period_label(self, period: Period) -> str:
        if period.cadence == "month" and period.start.day == 1 and period.days == monthrange(period.start.year, period.start.month)[1]:
            return f"{MONTHS[self.language == 'en'][period.start.month - 1]} {period.start.year}"
        return f"{period.start.isoformat()} – {period.end.isoformat()}"

    def window(self, item: Evidence) -> str:
        current = self.period_label(item.period)
        return f"{self.period_label(item.reference_period)} → {current}" if item.reference_period else current

    def growing_costs(self) -> list[Evidence]:
        return sorted(
            (item for item in self.items if item.metric == "category_expense_change" and item.value > 0),
            key=lambda item: (-item.value, item.category),
        )

    def movement(self, item: Evidence, subject: Localized, *, singular: bool = False) -> str:
        self.used[item.evidence_id] = item
        label = localize(self.language, subject)
        if item.value == 0:
            return label + self.phrase(" est resté stable" if singular else " sont restées stables", " stayed the same")
        verb = self.phrase("augmenté" if item.value > 0 else "diminué", "rose" if item.value > 0 else "fell")
        amount = self.amount(abs(item.value))
        return self.phrase(f"{label} {'a' if singular else 'ont'} {verb} de {amount}", f"{label} {verb} by {amount}")

    def cashflow(self, *, drivers: bool = True) -> str:
        net = self.get("net_flow")
        change = self.get("net_flow_change")
        if net is None:
            return ""
        if change is None:
            return self.phrase(
                f"Pour {self.period_label(net.period)}, le flux net enregistré est de {self.display(net)}.",
                f"For {self.period_label(net.period)}, recorded net cash flow was {self.display(net)}.",
            )
        before = self.amount(net.value - change.value)
        after = self.display(net)
        pct = self.get("net_flow_change_pct")
        variation = self.display(change, signed=True)
        if pct:
            variation += " / " + self.display(pct, signed=True)
        if change.value == 0:
            stable = self.movement(change, ("le flux net enregistré", "recorded net cash flow"), singular=True)
            text = f"{self.window(change)}, {stable} " + self.phrase(f"à {after}.", f"at {after}.")
        else:
            text = self.phrase(
                f"{self.window(change)}, le flux net enregistré est passé de {before} à {after} ({variation}).",
                f"{self.window(change)}, recorded net cash flow moved from {before} to {after} ({variation}).",
            )
        revenue, expenses = self.get("revenue_change"), self.get("expenses_change")
        if drivers and revenue and expenses:
            r = self.movement(revenue, ("Les recettes", "Revenue"))
            e = self.movement(expenses, ("les dépenses", "expenses"))
            text += f" {r} " + self.phrase("et", "and") + f" {e}."
            growing = self.growing_costs()
            if growing:
                lead = growing[0]
                contribution = self.get("expense_increase_contribution_pct", lead.category)
                if contribution:
                    category, share = self.category(lead.category), self.display(contribution)
                    text += self.phrase(
                        f" {category} — {self.display(lead, signed=True)}, soit {share} de la hausse des dépenses.",
                        f" {category} rose by {self.display(lead)}, accounting for {share} of the expense increase.",
                    )
        return text

    def expenses(self, category: str | None = None) -> str:
        total = self.get("expenses" if category is None else "category_expenses", category)
        if total is None:
            return ""
        if category:
            label = self.category(category)
            change = self.get("category_expense_change", category)
            movement = f" ({self.display(change, signed=True)})" if change else ""
            return f"{self.window(change or total)} • {label} — {self.display(total)}{movement}."
        change = self.get("expenses_change")
        text = self.phrase(
            f"Les dépenses enregistrées atteignent {self.display(total)} sur {self.period_label(total.period)}.",
            f"Recorded expenses total {self.display(total)} for {self.period_label(total.period)}.",
        )
        if change:
            movement = self.movement(change, ("les dépenses", "expenses"))
            text = f"{self.window(change)}, {movement} " + self.phrase(
                f"pour atteindre {self.display(total)}." if change.value else f"à {self.display(total)}.",
                f"to {self.display(total)}." if change.value else f"at {self.display(total)}.",
            )
        drivers = []
        for item in self.growing_costs()[:3]:
            contribution = self.get("expense_increase_contribution_pct", item.category)
            share = f" ({self.display(contribution)})" if contribution else ""
            drivers.append(f"{self.category(item.category)} {self.display(item, signed=True)}{share}")
        if drivers:
            label = self.phrase("Principaux postes en hausse", "Largest increases by category")
            text += f" {label} — {', '.join(drivers)}."
        elif change:
            text += self.phrase(
                " Aucun poste comparable fourni ne montre de hausse.",
                " No supplied comparable expense category shows an increase.",
            )
        return text

    def documents(self) -> str:
        share, count, total = (self.get(metric) for metric in ("documented_share_pct", "documented_count", "transaction_count"))
        if share is None or count is None or total is None:
            return ""
        return self.phrase(
            f"Sur {self.period_label(share.period)}, {count.value} opérations sur {total.value} ont un justificatif ({self.display(share)}).",
            f"For {self.period_label(share.period)}, {count.value} of {total.value} transactions have supporting documents ({self.display(share)}).",
        )

    def revenue(self) -> str:
        total, change = self.get("revenue"), self.get("revenue_change")
        if total is None:
            return ""
        if change:
            before = self.amount(total.value - change.value)
            after = self.display(total)
            delta = self.display(change, signed=True)
            return self.phrase(
                f"{self.window(change)}, les recettes sont passées de {before} à {after} ({delta}).",
                f"{self.window(change)}, revenue moved from {before} to {after} ({delta}).",
            )
        return self.phrase(
            f"Les recettes enregistrées atteignent {self.display(total)} sur {self.period_label(total.period)}.",
            f"Recorded revenue totals {self.display(total)} for {self.period_label(total.period)}.",
        )
