"""All raw Supabase reads/writes for the coach service, via the service-role key
(bypasses RLS entirely — the client app never has this key). Aggregation itself
happens in FinancialEngine on the plain rows returned here, not in SQL, since a
single user's weekly transaction volume is tiny and this keeps every query a plain
PostgREST select/filter with no stored procedures to maintain.
"""

from collections.abc import Callable
from datetime import date, datetime, timezone

from supabase import Client, create_client

# PostgREST caps a response at 1000 rows by default — anything past that is silently
# cut off, never an error. Every read that can grow with a user's history goes through
# _select_all, and every multi-user job walks users in keyset pages (after id).
PAGE_SIZE = 1000


def _select_all(build: Callable[[], object]) -> list[dict]:
    """Runs build() (a fresh, id-ordered query) page by page until a short page."""
    rows: list[dict] = []
    offset = 0
    while True:
        page = build().range(offset, offset + PAGE_SIZE - 1).execute().data
        rows.extend(page)
        if len(page) < PAGE_SIZE:
            return rows
        offset += PAGE_SIZE


def _keyset_page(query, after: str | None, limit: int) -> list[dict]:
    if after:
        query = query.gt("id", after)
    return query.order("id").limit(limit).execute().data


class SupabaseGateway:
    def __init__(self, url: str, service_role_key: str) -> None:
        self._client: Client = create_client(url, service_role_key)

    def fetch_profiles_page(self, after: str | None, limit: int) -> list[dict]:
        """One keyset page of profiles, ordered by id. A page shorter than limit is
        the last one."""
        return _keyset_page(self._client.table("profiles").select("*"), after, limit)

    def fetch_llm_consented_ids(self, user_ids: list[str]) -> set[str]:
        """Which of these users gave the optional AI-processing consent
        (consents.llm_consent_at set) — a report sends their aggregated summary to the
        LLM provider, so a user who declined it is never processed."""
        if not user_ids:
            return set()
        rows = (
            self._client.table("consents").select("id")
            .in_("id", user_ids).not_.is_("llm_consent_at", "null")
            .execute().data
        )
        return {row["id"] for row in rows}

    def fetch_transactions(self, user_id: str, from_date: date, to_date: date) -> list[dict]:
        rows = _select_all(
            lambda: self._client.table("transactions")
            .select("id, category_id, type, amount, occurred_at")
            .eq("user_id", user_id)
            .is_("deleted_at", "null")
            .gte("occurred_at", from_date.isoformat())
            .lte("occurred_at", to_date.isoformat())
            .order("id")
        )
        for row in rows:
            row["occurred_at"] = date.fromisoformat(row["occurred_at"])
        return rows

    def fetch_categories_by_ids(self, category_ids: list[str]) -> dict[str, dict]:
        if not category_ids:
            return {}
        rows = self._client.table("categories").select("id, name, kind").in_("id", category_ids).execute().data
        return {row["id"]: row for row in rows}

    def fetch_active_goals(self, user_id: str) -> list[dict]:
        return (
            self._client.table("goals")
            .select("id, name, target_amount, current_amount, target_date")
            .eq("user_id", user_id)
            .is_("deleted_at", "null")
            .is_("completed_at", "null")
            .execute()
            .data
        )

    def fetch_goal_balances(self, user_id: str) -> dict[str, float]:
        """goal_id -> saved amount: the sum of the goal's Kumbara compartment rows."""
        rows = _select_all(
            lambda: self._client.table("piggy_bank_entries")
            .select("id, goal_id, amount")
            .eq("user_id", user_id)
            .not_.is_("goal_id", "null")
            .order("id")
        )
        balances: dict[str, float] = {}
        for row in rows:
            balances[row["goal_id"]] = balances.get(row["goal_id"], 0.0) + float(row["amount"])
        return balances

    def fetch_existing_report_id(self, user_id: str, week_start_iso: str) -> str | None:
        rows = (
            self._client.table("weekly_reports")
            .select("id")
            .eq("user_id", user_id)
            .eq("week_start", week_start_iso)
            .execute()
            .data
        )
        return rows[0]["id"] if rows else None

    def upsert_weekly_report(self, row: dict) -> None:
        row = {**row, "updated_at": _now_iso()}
        self._client.table("weekly_reports").upsert(row, on_conflict="user_id,week_start").execute()

    def update_narration(self, report_id: str, narration: str) -> None:
        self._client.table("weekly_reports").update(
            {"narration": narration, "updated_at": _now_iso()}
        ).eq("id", report_id).execute()

    # ---------- monthly income / Kumbara ----------

    def fetch_total_expense(self, user_id: str, from_date: date, to_date: date) -> float:
        rows = _select_all(
            lambda: self._client.table("transactions")
            .select("id, amount")
            .eq("user_id", user_id)
            .eq("type", "expense")
            .is_("deleted_at", "null")
            .gte("occurred_at", from_date.isoformat())
            .lte("occurred_at", to_date.isoformat())
            .order("id")
        )
        return sum(row["amount"] for row in rows)

    def ensure_auto_income_transaction(
        self, transaction_id: str, user_id: str, category_id: str, amount: float, occurred_at: date
    ) -> bool:
        """Returns True only if this call actually inserted the row — False if it
        already existed (deterministic id from the caller makes this check exact,
        not just best-effort)."""
        existing = self._client.table("transactions").select("id").eq("id", transaction_id).execute().data
        if existing:
            return False
        now = _now_iso()
        self._client.table("transactions").insert(
            {
                "id": transaction_id,
                "user_id": user_id,
                "category_id": category_id,
                "type": "income",
                "amount": amount,
                "occurred_at": occurred_at.isoformat(),
                "source": "auto_monthly_income",
                "created_at": now,
                "updated_at": now,
            }
        ).execute()
        return True

    def ensure_piggy_bank_entry(self, entry_id: str, user_id: str, amount: float, reason: str) -> bool:
        """Check-then-insert with a deterministic id from the caller, so a re-run (the
        job is daily now, and may retry) never deposits the same thing twice. Returns
        True only if this call actually inserted the row."""
        existing = self._client.table("piggy_bank_entries").select("id").eq("id", entry_id).execute().data
        if existing:
            return False
        now = _now_iso()
        self._client.table("piggy_bank_entries").insert(
            {
                "id": entry_id,
                "user_id": user_id,
                "amount": amount,
                "reason": reason,
                "created_at": now,
                "updated_at": now,
            }
        ).execute()
        return True

    def update_last_auto_income_month(self, user_id: str, month: date) -> None:
        self._client.table("profiles").update(
            {"last_auto_income_month": month.isoformat()}
        ).eq("id", user_id).execute()

    # ---------- recurring payments (Aboneliklerim) ----------

    def fetch_active_recurring_payments_page(self, after: str | None, limit: int) -> list[dict]:
        """One keyset page of rows with active = true and not soft-deleted — cancelling
        from the client sets active = false, which is enough to stop this job from ever
        seeing it again."""
        query = self._client.table("recurring_payments").select("*").eq("active", True).is_("deleted_at", "null")
        return _keyset_page(query, after, limit)

    def ensure_recurring_payment_transaction(
        self,
        transaction_id: str,
        user_id: str,
        category_id: str | None,
        amount: float,
        occurred_at: date,
        transaction_type: str = "expense",
    ) -> bool:
        """Same check-then-insert idempotency as ensure_auto_income_transaction, for
        the row's own category and type (an expense, or a 'budget'-destination income)."""
        existing = self._client.table("transactions").select("id").eq("id", transaction_id).execute().data
        if existing:
            return False
        now = _now_iso()
        self._client.table("transactions").insert(
            {
                "id": transaction_id,
                "user_id": user_id,
                "category_id": category_id,
                "type": transaction_type,
                "amount": amount,
                "occurred_at": occurred_at.isoformat(),
                "source": "auto_recurring_payment" if transaction_type == "expense" else "auto_recurring_income",
                "created_at": now,
                "updated_at": now,
            }
        ).execute()
        return True

    def update_recurring_payment_last_processed_month(self, payment_id: str, month: date) -> None:
        self._client.table("recurring_payments").update(
            {"last_processed_month": month.isoformat()}
        ).eq("id", payment_id).execute()

    # ---------- Pro entitlement ----------

    def fetch_pro_user_ids(self, user_ids: list[str]) -> set[str]:
        """Which of these users are Pro."""
        if not user_ids:
            return set()
        rows = (
            self._client.table("entitlements").select("user_id")
            .in_("user_id", user_ids).eq("is_pro", True)
            .execute().data
        )
        return {row["user_id"] for row in rows}

    # ---------- account deletion ----------

    def verify_user_jwt(self, access_token: str) -> str:
        """Returns the user id the token belongs to; raises if invalid/expired —
        the only thing standing between a client request and a real account
        deletion, so this must reject anything it isn't sure about."""
        return self._client.auth.get_user(access_token).user.id

    def delete_user(self, user_id: str) -> None:
        """Deletes the auth.users row — every other user-owned table (profiles,
        consents, transactions, goals, piggy_bank_entries, entitlements, ...) is
        FK'd to it with on delete cascade, so this alone is a full account wipe."""
        self._client.auth.admin.delete_user(user_id)

    def upsert_entitlement(self, user_id: str, is_pro: bool, revenuecat_customer_id: str) -> None:
        self._client.table("entitlements").upsert(
            {
                "user_id": user_id,
                "is_pro": is_pro,
                "revenuecat_customer_id": revenuecat_customer_id,
                "updated_at": _now_iso(),
            }
        ).execute()


def _now_iso() -> str:
    return datetime.now(timezone.utc).isoformat()
