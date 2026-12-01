"""FinancialEngine tests — stdlib unittest, no network: the Supabase gateway is faked.

Run from ai-service/:  python -m unittest discover -s tests -t .
"""

import unittest
from datetime import date, timedelta

from app.financial_engine import FinancialEngine

WEEK_START = date(2026, 11, 23)  # a Monday
WEEK_END = WEEK_START + timedelta(days=6)

CATEGORIES = {
    "yemek": {"id": "yemek", "name": "Yemek", "kind": "expense"},
    "kira": {"id": "kira", "name": "Kira", "kind": "expense"},
    "fatura": {"id": "fatura", "name": "Faturalar", "kind": "expense"},
    "eglence": {"id": "eglence", "name": "Eğlence", "kind": "expense"},
    "maas": {"id": "maas", "name": "Maaş/Burs", "kind": "income"},
}


def expense(category_id: str, amount: float, occurred_at: date) -> dict:
    return {"category_id": category_id, "type": "expense", "amount": amount, "occurred_at": occurred_at}


def weeks_before(n: int) -> date:
    """A Wednesday n weeks before the report week."""
    return WEEK_START - timedelta(days=7 * n) + timedelta(days=2)


class FakeGateway:
    def __init__(self, transactions: list[dict], goals=None, goal_balances=None) -> None:
        self._transactions = transactions
        self._goals = goals or []
        self._goal_balances = goal_balances or {}

    def fetch_transactions(self, user_id, from_date, to_date):
        return [t for t in self._transactions if from_date <= t["occurred_at"] <= to_date]

    def fetch_categories_by_ids(self, category_ids):
        return {cid: CATEGORIES[cid] for cid in category_ids if cid in CATEGORIES}

    def fetch_total_expense(self, user_id, from_date, to_date):
        return 0.0

    def fetch_active_goals(self, user_id):
        return self._goals

    def fetch_goal_balances(self, user_id):
        return self._goal_balances


PROFILE = {"reference_type": "limit", "reference_amount": 20_000.0}


def facts_for(transactions: list[dict]):
    return FinancialEngine(FakeGateway(transactions)).compute_facts("u1", PROFILE, WEEK_START, WEEK_END)


class AnomalyTest(unittest.TestCase):
    def test_new_user_average_uses_only_active_weeks(self):
        # Two prior weeks of 1.000 Yemek, this week 1.200: +20%, not an anomaly.
        # Dividing by a fixed 4 weeks made the average 500 and this a +140% "anomaly".
        facts = facts_for([
            expense("yemek", 1_000, weeks_before(1)),
            expense("yemek", 1_000, weeks_before(2)),
            expense("yemek", 1_200, WEEK_START),
        ])
        self.assertIsNone(facts.anomaly)

    def test_real_spike_is_flagged_with_correct_average(self):
        facts = facts_for([
            expense("yemek", 1_000, weeks_before(1)),
            expense("yemek", 1_000, weeks_before(2)),
            expense("yemek", 2_000, WEEK_START),
        ])
        self.assertIsNotNone(facts.anomaly)
        self.assertEqual(facts.anomaly.category_name, "Yemek")
        self.assertAlmostEqual(facts.anomaly.trailing_avg, 1_000)
        self.assertAlmostEqual(facts.anomaly.pct_above_avg, 100)

    def test_active_week_without_the_category_counts_as_zero(self):
        # Active for 4 weeks, Yemek only in two of them: average 2.000 / 4 = 500.
        facts = facts_for([
            expense("yemek", 1_000, weeks_before(1)),
            expense("yemek", 1_000, weeks_before(2)),
            expense("eglence", 100, weeks_before(3)),
            expense("eglence", 100, weeks_before(4)),
            expense("yemek", 1_000, WEEK_START),
        ])
        self.assertIsNotNone(facts.anomaly)
        self.assertAlmostEqual(facts.anomaly.trailing_avg, 500)

    def test_single_prior_week_is_not_enough_history(self):
        facts = facts_for([
            expense("yemek", 100, weeks_before(1)),
            expense("yemek", 5_000, WEEK_START),
        ])
        self.assertIsNone(facts.anomaly)


class SavingsSuggestionTest(unittest.TestCase):
    def test_never_suggests_cutting_rent_or_bills(self):
        facts = facts_for([
            expense("kira", 8_000, WEEK_START),
            expense("fatura", 1_500, WEEK_START),
            expense("yemek", 900, WEEK_START),
        ])
        self.assertEqual(facts.savings_suggestion.category_name, "Yemek")
        self.assertAlmostEqual(facts.savings_suggestion.suggested_savings_try, 90)

    def test_no_suggestion_when_only_fixed_costs(self):
        facts = facts_for([expense("kira", 8_000, WEEK_START)])
        self.assertIsNone(facts.savings_suggestion)

    def test_no_suggestion_for_an_empty_week(self):
        self.assertIsNone(facts_for([]).savings_suggestion)



class BudgetStatusTest(unittest.TestCase):
    def test_budget_status_counts_the_payday_to_payday_period(self):
        calls = []

        class RecordingGateway(FakeGateway):
            def fetch_total_expense(self, user_id, from_date, to_date):
                calls.append((from_date, to_date))
                return 5_000.0

        profile = dict(PROFILE, income_day_of_month=15)
        facts = FinancialEngine(RecordingGateway([])).compute_facts("u1", profile, WEEK_START, WEEK_END)
        # Week ends 29 Nov; with a payday on the 15th the period started 15 Nov.
        self.assertEqual(calls, [(date(2026, 11, 15), WEEK_END)])
        self.assertAlmostEqual(facts.budget_status.pct_used, 25)


class GoalSnapshotTest(unittest.TestCase):
    GOALS = [
        {"id": "g1", "name": "Tatil", "target_amount": 10_000.0, "current_amount": 2_000.0, "target_date": "2027-06-01"},
        {"id": "g2", "name": "Laptop", "target_amount": 40_000.0, "current_amount": 5_000.0, "target_date": "2027-09-01"},
    ]

    def test_saved_amount_comes_from_the_goal_compartment(self):
        gw = FakeGateway([], goals=self.GOALS, goal_balances={"g1": 3_500.0, "g2": 5_000.0})
        snaps = FinancialEngine(gw).compute_facts("u1", PROFILE, WEEK_START, WEEK_END).goals_snapshot
        self.assertEqual(snaps[0].current_amount, 3_500.0)
        self.assertAlmostEqual(snaps[0].pct_complete, 35.0)

    def test_unmigrated_goal_falls_back_to_legacy_amount(self):
        gw = FakeGateway([], goals=self.GOALS, goal_balances={"g1": 3_500.0})
        snaps = FinancialEngine(gw).compute_facts("u1", PROFILE, WEEK_START, WEEK_END).goals_snapshot
        self.assertEqual(snaps[1].current_amount, 5_000.0)


if __name__ == "__main__":
    unittest.main()
