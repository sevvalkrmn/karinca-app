"""narration_check tests — run from ai-service/:  python -m unittest discover -s tests -t ."""

import unittest

from app.models import (
    BudgetStatus,
    CategoryBreakdownItem,
    ProfileSnapshot,
    ReportFacts,
    SavingsSuggestion,
    WeekComparison,
)
from app.narration_check import parse_turkish_number, unsupported_numbers

FACTS = ReportFacts(
    week_start="2026-11-23",
    week_end="2026-11-29",
    income_total=0.0,
    expense_total=3_456.78,
    net=-3_456.78,
    category_breakdown=[
        CategoryBreakdownItem(category_name="Yemek", total=1_234.56, transaction_count=9, pct_of_expense=35.71),
    ],
    vs_last_week=WeekComparison(expense_delta=-300.0, expense_delta_pct=-7.98, income_delta=0.0),
    budget_status=BudgetStatus(reference_type="limit", reference_amount=20_000.0, month_expense_so_far=12_500.0, pct_used=62.5),
    savings_suggestion=SavingsSuggestion(
        category_name="Yemek", current_weekly_spend=1_234.56, suggested_cut_pct=10.0, suggested_savings_try=123.46
    ),
)
PROFILE = ProfileSnapshot(coach_tone="balanced", reference_type="limit", reference_amount=20_000.0)


def check(text: str) -> list[str]:
    return unsupported_numbers(text, FACTS, PROFILE)


class ParseTest(unittest.TestCase):
    def test_turkish_and_english_formats(self):
        self.assertEqual(parse_turkish_number("1.234"), 1234)
        self.assertEqual(parse_turkish_number("1.234,56"), 1234.56)
        self.assertEqual(parse_turkish_number("12,5"), 12.5)
        self.assertEqual(parse_turkish_number("12.5"), 12.5)
        self.assertEqual(parse_turkish_number("20.000"), 20000)


class NarrationCheckTest(unittest.TestCase):
    def test_faithful_narration_passes(self):
        text = (
            "Bu hafta 3.456,78 TL harcadın, geçen haftadan 300 TL az (%7,98 düşüş). "
            "Yemek'e 9 işlemde 1.234,56 TL gitti, harcamanın %35,7'si. "
            "Limitinin %62,5'ini kullandın: 20.000 TL'nin 12.500 TL'si. "
            "Yemek'i %10 kısarsan haftada 123,46 TL biriktirirsin. 23 Kasım haftası iyiydi."
        )
        self.assertEqual(check(text), [])

    def test_rounded_numbers_pass(self):
        self.assertEqual(check("Yaklaşık 1.235 TL yemeğe gitti, harcamanın %36'sı."), [])

    def test_invented_amount_is_caught(self):
        self.assertEqual(check("Bu hafta 4.100 TL harcadın."), ["4.100"])

    def test_invented_percentage_is_caught(self):
        self.assertEqual(check("Harcaman %45 arttı."), ["45"])

    def test_small_counting_words_are_fine(self):
        self.assertEqual(check("Son 2 haftadır 3 kategoride dikkatlisin."), [])


if __name__ == "__main__":
    unittest.main()
