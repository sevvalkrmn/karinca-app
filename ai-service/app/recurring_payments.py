"""Daily job: create each active recurring row's (Aboneliklerim) occurrence once its
day of the month arrives — an expense (or a 'budget' income) becomes a transaction of
that type; a 'kumbara' income becomes a manual_deposit Kumbara entry instead,
matching what "Kumbaraya At" does in the app. Deterministic ids make re-runs and
catch-up of missed months safe. One row's failure never stops the batch.

Nothing is created ahead of its day: a payment due on the 20th doesn't show up (and
lower the balance) on the 1st.

Runs server-side for the same reason the income job does: a client-side "check on
app open" would risk two devices both creating the same month's payment.

One call handles one page of rows (keyset by id); the caller follows next_cursor.
"""

import uuid
from datetime import date, datetime
from zoneinfo import ZoneInfo

from app.date_utils import add_month, clamp_day, today_istanbul
from app.supabase_client import SupabaseGateway

DEFAULT_PAGE_SIZE = 200
ISTANBUL = ZoneInfo("Europe/Istanbul")


def process_recurring_payments(
    gateway: SupabaseGateway,
    today: date | None = None,
    after: str | None = None,
    limit: int = DEFAULT_PAGE_SIZE,
) -> dict:
    today = today or today_istanbul()
    processed: list[str] = []
    failed: list[dict] = []

    page = gateway.fetch_active_recurring_payments_page(after, limit)
    for payment in page:
        payment_id = payment["id"]
        try:
            last_processed_month_str = payment.get("last_processed_month")
            if last_processed_month_str:
                month = add_month(date.fromisoformat(last_processed_month_str))
            else:
                # The user logged the creation month's occurrence themselves, together
                # with ticking "tekrar eden" — auto-creation starts the month after.
                # In Istanbul time, like `today`: created_at is UTC, so a row added
                # just after midnight on the 1st would otherwise read as last month's
                # and get this month's occurrence created a second time.
                created_on = datetime.fromisoformat(payment["created_at"]).astimezone(ISTANBUL).date()
                month = add_month(created_on)

            # The `or "expense"` fallback keeps this working against a database where the
            # type/destination migration hasn't been applied yet.
            transaction_type = payment.get("type") or "expense"
            to_kumbara = transaction_type == "income" and payment.get("destination") == "kumbara"

            last_done: date | None = None
            while clamp_day(month, payment["day_of_month"]) <= today:
                occurred_at = clamp_day(month, payment["day_of_month"])
                # Same deterministic id for either target: it's per row and month, and
                # transactions / piggy_bank_entries never share ids.
                entry_id = str(uuid.uuid5(uuid.NAMESPACE_DNS, f"{payment_id}:{month.isoformat()}"))
                if to_kumbara:
                    gateway.ensure_piggy_bank_entry(entry_id, payment["user_id"], payment["amount"], "manual_deposit")
                else:
                    gateway.ensure_recurring_payment_transaction(
                        entry_id,
                        payment["user_id"],
                        payment.get("category_id"),
                        payment["amount"],
                        occurred_at,
                        transaction_type,
                    )
                last_done = month
                month = add_month(month)

            if last_done is not None:
                gateway.update_recurring_payment_last_processed_month(payment_id, last_done)
                processed.append(payment_id)
        except Exception as exc:  # noqa: BLE001 - one payment's failure must not stop the batch
            failed.append({"payment_id": payment_id, "error": str(exc)})

    return {
        "date": today.isoformat(),
        "processed": len(processed),
        "failed": failed,
        "next_cursor": page[-1]["id"] if len(page) == limit else None,
    }
