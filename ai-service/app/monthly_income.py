"""Daily job: on each user's payday, settle the budget period that just ended (sweep
what's left under the limit into the Kumbara), then create the new salary
transaction and set aside its salary/limit difference. One user's failure never
stops the batch.

Budget periods run payday to payday (see date_utils.budget_period); with the
default payday of 1 that's exactly the calendar month. Every write uses a
deterministic id, so re-running on the same day — or catching up months a failed
run missed — never duplicates anything.

Runs server-side (not client-side, unlike Goals' evaluateProgress) specifically so
two devices opening the app around the same time can never both create the same
month's salary transaction — there's exactly one process doing this, ever.

One call handles one page of users (keyset by id) so a request always finishes well
inside the cron's HTTP timeout; the caller follows next_cursor until it's null.
"""

import uuid
from datetime import date, timedelta

from app.date_utils import add_month, budget_period, clamp_day, sub_month, today_istanbul
from app.supabase_client import SupabaseGateway

DEFAULT_INCOME_CATEGORY_ID = "f7a0e280-296e-4b37-876a-89611afea4be"  # seeded "Maaş/Burs"
DEFAULT_PAGE_SIZE = 100


def _entry_id(user_id: str, kind: str, month: date) -> str:
    # The auto_income format predates this job's other writes and must not change:
    # existing salary rows were created with it.
    return str(uuid.uuid5(uuid.NAMESPACE_DNS, f"{user_id}:{kind}:{month.isoformat()}"))


def process_monthly_income(
    gateway: SupabaseGateway,
    today: date | None = None,
    after: str | None = None,
    limit: int = DEFAULT_PAGE_SIZE,
) -> dict:
    today = today or today_istanbul()
    processed: list[str] = []
    failed: list[dict] = []

    page = gateway.fetch_profiles_page(after, limit)
    for profile in page:
        user_id = profile["id"]
        try:
            income = profile.get("regular_monthly_income")
            if income is None or income <= 0:
                continue

            payday_dom = profile.get("income_day_of_month") or 1
            is_limit = profile.get("reference_type") == "limit"
            reference_amount = profile.get("reference_amount")

            # last_auto_income_month = the month whose payday salary was last created
            # (the profile-creation trigger sets it for the first one).
            last_income_month_str = profile.get("last_auto_income_month")
            if last_income_month_str:
                month = add_month(date.fromisoformat(last_income_month_str))
            else:
                month = budget_period(today, payday_dom)[0].replace(day=1)

            last_done: date | None = None
            while clamp_day(month, payday_dom) <= today:
                payday = clamp_day(month, payday_dom)

                # Settle the period ending the day before this payday — its expense
                # total is final now.
                if is_limit and reference_amount is not None:
                    period_start = clamp_day(sub_month(month), payday_dom)
                    spent = gateway.fetch_total_expense(user_id, period_start, payday - timedelta(days=1))
                    # Capped at the salary: a limit set above it (allowed, with only a
                    # warning) must never sweep money the user never had — the excess
                    # would push Harcanabilir below zero.
                    leftover = max(min(reference_amount, income) - spent, 0.0)
                    if leftover > 0:
                        gateway.ensure_piggy_bank_entry(
                            _entry_id(user_id, "monthly_leftover", month), user_id, leftover, "monthly_leftover"
                        )

                gateway.ensure_auto_income_transaction(
                    _entry_id(user_id, "auto_income", month), user_id, DEFAULT_INCOME_CATEGORY_ID, income, payday
                )
                # The "maaş geldi, limit belirlendi" sweep. Not gated on the salary
                # having been created by this run: its own deterministic id already
                # prevents doubles, and this way a run that died between the two writes
                # gets finished by the next one.
                if is_limit and reference_amount is not None:
                    delta = income - reference_amount
                    if delta > 0:
                        gateway.ensure_piggy_bank_entry(
                            _entry_id(user_id, "salary_limit_diff", month), user_id, delta, "salary_limit_diff"
                        )

                last_done = month
                month = add_month(month)

            if last_done is not None:
                gateway.update_last_auto_income_month(user_id, last_done)
                processed.append(user_id)
        except Exception as exc:  # noqa: BLE001 - one user's failure must not stop the batch
            failed.append({"user_id": user_id, "error": str(exc)})

    return {
        "date": today.isoformat(),
        "processed": len(processed),
        "failed": failed,
        "next_cursor": page[-1]["id"] if len(page) == limit else None,
    }
