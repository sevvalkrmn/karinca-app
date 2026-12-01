"""Small date-arithmetic helpers shared by the daily income and recurring payments
jobs: month stepping, paydays clamped to short months, and the payday-to-payday
budget period.
"""

import calendar
from datetime import date, datetime, timedelta
from zoneinfo import ZoneInfo


def today_istanbul() -> date:
    """The app's users are in Türkiye; the server runs in UTC. A salary due "today"
    means today in Istanbul, not whatever date UTC happens to be at 02:00 local.
    (Looked up per call, not at import: tests pass their own date and never need the
    tz database.)"""
    return datetime.now(ZoneInfo("Europe/Istanbul")).date()


def add_month(d: date) -> date:
    """First of the month after d's month."""
    if d.month == 12:
        return date(d.year + 1, 1, 1)
    return date(d.year, d.month + 1, 1)


def sub_month(d: date) -> date:
    """First of the month before d's month."""
    if d.month == 1:
        return date(d.year - 1, 12, 1)
    return date(d.year, d.month - 1, 1)


def month_end(d: date) -> date:
    return add_month(d) - timedelta(days=1)


def clamp_day(month: date, day_of_month: int) -> date:
    """That day in month's month, or the month's last day if it's shorter — a payday
    on the 31st lands on 28 February."""
    last_day = calendar.monthrange(month.year, month.month)[1]
    return date(month.year, month.month, min(max(day_of_month, 1), last_day))


def budget_period(day: date, income_day_of_month: int) -> tuple[date, date]:
    """The budget period containing day: from the most recent payday (day or earlier)
    to the day before the next one. income_day_of_month = 1 is the calendar month.
    Mirrors the Android client's DateRanges.budgetPeriod — keep the two in step."""
    this_month_payday = clamp_day(day, income_day_of_month)
    start = this_month_payday if this_month_payday <= day else clamp_day(sub_month(day), income_day_of_month)
    next_payday = clamp_day(add_month(start), income_day_of_month)
    return start, next_payday - timedelta(days=1)
