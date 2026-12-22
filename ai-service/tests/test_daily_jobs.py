"""Daily income + recurring payments job tests — stdlib unittest, fake gateway, no
network. Run from ai-service/:  python -m unittest discover -s tests -t .
"""

import unittest
from datetime import date

from app.date_utils import budget_period
from app.monthly_income import process_monthly_income
from app.recurring_payments import process_recurring_payments


def _page(rows, after, limit):
    """Keyset paging like SupabaseGateway: sorted by id, strictly after the cursor."""
    rows = sorted(rows, key=lambda r: r["id"])
    if after:
        rows = [r for r in rows if r["id"] > after]
    return rows[:limit]


class FakeGateway:
    """In-memory stand-in for SupabaseGateway: records every write, and enforces the
    same id-based idempotency the real ensure_* methods do."""

    def __init__(self, profiles=None, expenses=None, recurring=None):
        self.profiles = profiles or []
        self.expenses = expenses or []  # (user_id, occurred_at, amount)
        self.recurring = recurring or []
        self.transactions: dict[str, dict] = {}
        self.piggy: dict[str, dict] = {}
        self.last_income_month: dict[str, date] = {}
        self.last_processed_month: dict[str, date] = {}

    # income job
    def fetch_profiles_page(self, after, limit):
        return _page(self.profiles, after, limit)

    def fetch_total_expense(self, user_id, from_date, to_date):
        return sum(a for u, d, a in self.expenses if u == user_id and from_date <= d <= to_date)

    def ensure_auto_income_transaction(self, transaction_id, user_id, category_id, amount, occurred_at):
        if transaction_id in self.transactions:
            return False
        self.transactions[transaction_id] = {"user_id": user_id, "type": "income", "amount": amount, "occurred_at": occurred_at}
        return True

    def ensure_piggy_bank_entry(self, entry_id, user_id, amount, reason):
        if entry_id in self.piggy:
            return False
        self.piggy[entry_id] = {"user_id": user_id, "amount": amount, "reason": reason}
        return True

    def update_last_auto_income_month(self, user_id, month):
        self.last_income_month[user_id] = month

    # recurring job
    def fetch_active_recurring_payments_page(self, after, limit):
        return _page(self.recurring, after, limit)

    def ensure_recurring_payment_transaction(self, transaction_id, user_id, category_id, amount, occurred_at, transaction_type="expense"):
        if transaction_id in self.transactions:
            return False
        self.transactions[transaction_id] = {"user_id": user_id, "type": transaction_type, "amount": amount, "occurred_at": occurred_at}
        return True

    def update_recurring_payment_last_processed_month(self, payment_id, month):
        self.last_processed_month[payment_id] = month

    # helpers
    def piggy_by_reason(self, reason):
        return sorted(e["amount"] for e in self.piggy.values() if e["reason"] == reason)

    def salary_dates(self):
        return sorted(t["occurred_at"] for t in self.transactions.values() if t["type"] == "income")


def profile(last_month, payday=1, income=30_000.0, limit=20_000.0, user_id="u1"):
    return {
        "id": user_id,
        "regular_monthly_income": income,
        "reference_type": "limit",
        "reference_amount": limit,
        "income_day_of_month": payday,
        "last_auto_income_month": last_month,
    }


class IncomeJobTest(unittest.TestCase):
    def test_payday_1_settles_last_month_and_pays_this_month(self):
        gw = FakeGateway([profile("2026-11-01")], expenses=[("u1", date(2026, 11, 10), 15_000)])
        process_monthly_income(gw, today=date(2026, 12, 1))
        self.assertEqual(gw.salary_dates(), [date(2026, 12, 1)])
        # Regression: under the old job a normal month's leftover was never swept.
        self.assertEqual(gw.piggy_by_reason("monthly_leftover"), [5_000])
        self.assertEqual(gw.piggy_by_reason("salary_limit_diff"), [10_000])
        self.assertEqual(gw.last_income_month["u1"], date(2026, 12, 1))

    def test_rerun_on_the_same_day_writes_nothing_new(self):
        gw = FakeGateway([profile("2026-11-01")], expenses=[("u1", date(2026, 11, 10), 15_000)])
        process_monthly_income(gw, today=date(2026, 12, 1))
        gw.profiles[0]["last_auto_income_month"] = "2026-12-01"
        before = (dict(gw.transactions), dict(gw.piggy))
        process_monthly_income(gw, today=date(2026, 12, 1))
        self.assertEqual((gw.transactions, gw.piggy), before)

    def test_rerun_without_bookkeeping_update_still_writes_nothing_new(self):
        # A run that wrote everything but died before update_last_auto_income_month.
        gw = FakeGateway([profile("2026-11-01")], expenses=[("u1", date(2026, 11, 10), 15_000)])
        process_monthly_income(gw, today=date(2026, 12, 1))
        before = (dict(gw.transactions), dict(gw.piggy))
        process_monthly_income(gw, today=date(2026, 12, 1))
        self.assertEqual((gw.transactions, gw.piggy), before)

    def test_nothing_happens_before_payday(self):
        gw = FakeGateway([profile("2026-11-01", payday=15)])
        result = process_monthly_income(gw, today=date(2026, 12, 3))
        self.assertEqual(gw.transactions, {})
        self.assertEqual(gw.piggy, {})
        self.assertEqual(result["processed"], 0)

    def test_payday_15_settles_the_payday_to_payday_period(self):
        gw = FakeGateway(
            [profile("2026-11-01", payday=15)],
            expenses=[
                ("u1", date(2026, 11, 14), 9_999),  # previous period — not counted
                ("u1", date(2026, 11, 20), 12_000),
                ("u1", date(2026, 12, 14), 3_000),
                ("u1", date(2026, 12, 15), 9_999),  # new period — not counted
            ],
        )
        process_monthly_income(gw, today=date(2026, 12, 15))
        self.assertEqual(gw.salary_dates(), [date(2026, 12, 15)])
        self.assertEqual(gw.piggy_by_reason("monthly_leftover"), [5_000])

    def test_missed_months_are_caught_up_in_order(self):
        # Every earlier run failed: an October user is still at October.
        gw = FakeGateway([profile("2026-10-01")], expenses=[("u1", date(2026, 10, 5), 25_000)])
        process_monthly_income(gw, today=date(2026, 12, 1))
        self.assertEqual(gw.salary_dates(), [date(2026, 11, 1), date(2026, 12, 1)])
        # October was over the limit (nothing left), November had no spending.
        self.assertEqual(gw.piggy_by_reason("monthly_leftover"), [20_000])
        self.assertEqual(gw.last_income_month["u1"], date(2026, 12, 1))

    def test_limit_above_salary_never_sweeps_more_than_was_left(self):
        # Salary 10k, limit 12k, spent 3k: only 7k is really left, not 9k.
        gw = FakeGateway([profile("2026-11-01", income=10_000.0, limit=12_000.0)], expenses=[("u1", date(2026, 11, 10), 3_000)])
        process_monthly_income(gw, today=date(2026, 12, 1))
        self.assertEqual(gw.piggy_by_reason("monthly_leftover"), [7_000])
        self.assertEqual(gw.piggy_by_reason("salary_limit_diff"), [])

    def test_payday_31_lands_on_the_last_day_of_short_months(self):
        gw = FakeGateway([profile("2027-01-01", payday=31)])
        process_monthly_income(gw, today=date(2027, 2, 28))
        self.assertEqual(gw.salary_dates(), [date(2027, 2, 28)])

    def test_one_user_failing_does_not_stop_the_others(self):
        gw = FakeGateway([profile("2026-11-01", user_id="bad"), profile("2026-11-01", user_id="ok")])
        real = gw.fetch_total_expense

        def flaky(user_id, *args):
            if user_id == "bad":
                raise RuntimeError("boom")
            return real(user_id, *args)

        gw.fetch_total_expense = flaky
        result = process_monthly_income(gw, today=date(2026, 12, 1))
        self.assertEqual([f["user_id"] for f in result["failed"]], ["bad"])
        self.assertIn("ok", gw.last_income_month)


class RecurringJobTest(unittest.TestCase):
    def payment(self, **overrides):
        p = {
            "id": "p1",
            "user_id": "u1",
            "category_id": "abonelik",
            "amount": 150.0,
            "day_of_month": 20,
            "type": "expense",
            "destination": "budget",
            "last_processed_month": None,
            "created_at": "2026-11-10T09:00:00.123456+00:00",
        }
        p.update(overrides)
        return p

    def test_creation_month_is_not_duplicated(self):
        # Created (and logged by hand) on 10 Nov: a daily run on 21 Nov must not add a second November one.
        gw = FakeGateway(recurring=[self.payment()])
        process_recurring_payments(gw, today=date(2026, 11, 21))
        self.assertEqual(gw.transactions, {})

    def test_created_just_after_midnight_on_the_1st_is_this_months(self):
        # 1 Dec 00:30 in Istanbul is still 30 Nov in UTC; the hand-logged December
        # occurrence must not be created again.
        gw = FakeGateway(recurring=[self.payment(day_of_month=1, created_at="2026-11-30T21:30:00+00:00")])
        process_recurring_payments(gw, today=date(2026, 12, 2))
        self.assertEqual(gw.transactions, {})

    def test_not_created_before_its_day(self):
        gw = FakeGateway(recurring=[self.payment()])
        process_recurring_payments(gw, today=date(2026, 12, 19))
        self.assertEqual(gw.transactions, {})

    def test_created_on_its_day_once(self):
        gw = FakeGateway(recurring=[self.payment()])
        process_recurring_payments(gw, today=date(2026, 12, 20))
        process_recurring_payments(gw, today=date(2026, 12, 20))
        self.assertEqual([t["occurred_at"] for t in gw.transactions.values()], [date(2026, 12, 20)])
        self.assertEqual(gw.last_processed_month["p1"], date(2026, 12, 1))

    def test_kumbara_income_becomes_a_deposit(self):
        gw = FakeGateway(recurring=[self.payment(type="income", destination="kumbara", last_processed_month="2026-11-01")])
        process_recurring_payments(gw, today=date(2026, 12, 20))
        self.assertEqual(gw.transactions, {})
        self.assertEqual(gw.piggy_by_reason("manual_deposit"), [150.0])


class BudgetPeriodTest(unittest.TestCase):
    """Same cases as the Android DateRangesTest — the two implementations must agree."""

    def test_payday_1_is_the_calendar_month(self):
        self.assertEqual(budget_period(date(2026, 12, 1), 1), (date(2026, 12, 1), date(2026, 12, 31)))

    def test_before_payday_the_period_started_last_month(self):
        self.assertEqual(budget_period(date(2026, 12, 3), 15), (date(2026, 11, 15), date(2026, 12, 14)))

    def test_on_payday_a_new_period_starts(self):
        self.assertEqual(budget_period(date(2026, 12, 15), 15), (date(2026, 12, 15), date(2027, 1, 14)))

    def test_payday_31_clamps_to_short_months(self):
        self.assertEqual(budget_period(date(2027, 3, 10), 31), (date(2027, 2, 28), date(2027, 3, 30)))
        self.assertEqual(budget_period(date(2027, 2, 27), 31), (date(2027, 1, 31), date(2027, 2, 27)))



class PagingTest(unittest.TestCase):
    def _profiles(self, n):
        return [
            {"id": f"u{i:03d}", "regular_monthly_income": 1_000.0, "income_day_of_month": 1,
             "reference_type": "goal", "reference_amount": 0.0, "last_auto_income_month": "2026-11-01"}
            for i in range(n)
        ]

    def test_following_next_cursor_visits_every_user_once(self):
        gw = FakeGateway(profiles=self._profiles(7))
        cursor, calls, processed = None, 0, 0
        while True:
            result = process_monthly_income(gw, today=date(2026, 12, 1), after=cursor, limit=3)
            calls += 1
            processed += result["processed"]
            cursor = result["next_cursor"]
            if cursor is None:
                break
        self.assertEqual(calls, 3)  # 3 + 3 + 1
        self.assertEqual(processed, 7)
        self.assertEqual(len(gw.transactions), 7)

    def test_exactly_full_last_page_ends_with_an_empty_page(self):
        gw = FakeGateway(profiles=self._profiles(3))
        first = process_monthly_income(gw, today=date(2026, 12, 1), limit=3)
        self.assertEqual(first["next_cursor"], "u002")
        second = process_monthly_income(gw, today=date(2026, 12, 1), after="u002", limit=3)
        self.assertEqual(second["processed"], 0)
        self.assertIsNone(second["next_cursor"])


if __name__ == "__main__":
    unittest.main()
