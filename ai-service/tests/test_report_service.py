"""report_service tests: the narration retry/reject path, with narrate() patched out
(no LLM call). Run from ai-service/:  python -m unittest discover -s tests -t ."""

import unittest
from datetime import date
from unittest.mock import patch

from app import report_service


class FakeGateway:
    def __init__(self):
        self.narrations: dict[str, str] = {}
        self.upserted: list[dict] = []

    def fetch_profiles_page(self, after, limit):
        rows = [{"id": "u1", "coach_tone": "balanced", "reference_type": "limit", "reference_amount": 20_000.0}]
        return [r for r in rows if not after or r["id"] > after][:limit]

    def fetch_llm_consented_ids(self, user_ids):
        return set(user_ids)

    def fetch_pro_user_ids(self, user_ids):
        return {"u1"} & set(user_ids)

    def fetch_transactions(self, user_id, from_date, to_date):
        return [{"category_id": "c", "type": "expense", "amount": 1_000.0, "occurred_at": date(2026, 11, 25)}]

    def fetch_categories_by_ids(self, ids):
        return {"c": {"id": "c", "name": "Yemek", "kind": "expense"}}

    def fetch_total_expense(self, user_id, from_date, to_date):
        return 1_000.0

    def fetch_active_goals(self, user_id):
        return []

    def fetch_goal_balances(self, user_id):
        return {}

    def fetch_existing_report_id(self, user_id, week_start):
        return None

    def upsert_weekly_report(self, row):
        self.upserted.append(row)

    def update_narration(self, report_id, narration):
        self.narrations[report_id] = narration


def run(narrations: list[str]):
    gw = FakeGateway()
    with patch.object(report_service, "narrate", side_effect=narrations) as narrate, \
            patch.object(report_service, "date") as fake_date:
        fake_date.today.return_value = date(2026, 12, 1)
        result = report_service.generate_all_reports(gw, "key", "model")
    return gw, result, narrate.call_count


class NarrationRetryTest(unittest.TestCase):
    def test_valid_narration_is_saved_first_time(self):
        gw, result, calls = run(["Bu hafta 1.000 TL harcadın."])
        self.assertEqual(list(gw.narrations.values()), ["Bu hafta 1.000 TL harcadın."])
        self.assertEqual(calls, 1)
        self.assertEqual(result["rejected_narrations"], [])

    def test_invented_number_is_retried(self):
        gw, result, calls = run(["Bu hafta 1.700 TL harcadın.", "Bu hafta 1.000 TL harcadın."])
        self.assertEqual(list(gw.narrations.values()), ["Bu hafta 1.000 TL harcadın."])
        self.assertEqual(calls, 2)
        self.assertEqual(len(result["rejected_narrations"]), 1)

    def test_never_saves_an_invented_number(self):
        gw, result, calls = run(["1.700 TL harcadın.", "1.800 TL harcadın."])
        self.assertEqual(gw.narrations, {})
        self.assertEqual(len(gw.upserted), 1)  # facts still saved; narration stays null
        self.assertEqual(result["generated"], 0)
        self.assertEqual(calls, 2)


if __name__ == "__main__":
    unittest.main()
