"""Structural check that the LLM's narration only uses numbers it was given.

The prompt already forbids inventing numbers; this enforces it. Every number written
in the narration must match some number in the ReportFacts / ProfileSnapshot the
narrator saw — within rounding (12,34 may be written "12" or "12,3"; 1.234,56 TL may be
written "1.235 TL"), and ignoring sign, since a negative delta reads as "azaldı 300".
A narration that fails is retried, then dropped (report_service), never shown.
"""

import re
from collections.abc import Iterable
from datetime import date

from app.models import ProfileSnapshot, ReportFacts

# Small whole numbers read as words of counting ("2 hafta", "3 kategori") and carry no
# financial claim; anything that could be an amount or a percentage must be backed.
_SMALL_INT_LIMIT = 10

# 1.234.567,89 | 1.234 | 12,5 | 12.5 | 1234 — a digit run with separators inside.
_NUMBER_TOKEN = re.compile(r"\d+(?:[.,]\d+)*")


def parse_turkish_number(token: str) -> float:
    """Turkish uses '.' for thousands and ',' for decimals, but an LLM may still write
    an English-style "12.5" — a '.' followed by exactly three digits is a thousands
    separator, otherwise it's a decimal point."""
    if re.fullmatch(r"\d{1,3}(\.\d{3})+(,\d+)?", token):
        return float(token.replace(".", "").replace(",", "."))
    if "," in token:
        return float(token.replace(".", "").replace(",", "."))
    return float(token)


def _numbers_in(value) -> Iterable[float]:
    if isinstance(value, bool) or value is None:
        return
    if isinstance(value, (int, float)):
        yield float(value)
    elif isinstance(value, str):
        # Dates ("2026-11-23") may be narrated as "23 Kasım 2026".
        try:
            d = date.fromisoformat(value)
            yield from (float(d.day), float(d.month), float(d.year))
        except ValueError:
            pass
    elif isinstance(value, dict):
        for v in value.values():
            yield from _numbers_in(v)
    elif isinstance(value, (list, tuple)):
        for v in value:
            yield from _numbers_in(v)


def allowed_numbers(facts: ReportFacts, profile: ProfileSnapshot) -> list[float]:
    values = list(_numbers_in(facts.model_dump(mode="json")))
    values += list(_numbers_in(profile.model_dump(mode="json")))
    return [abs(v) for v in values]


def _is_backed(n: float, allowed: list[float]) -> bool:
    if n == int(n) and 0 <= n <= _SMALL_INT_LIMIT:
        return True
    return any(abs(n - a) <= max(0.5, abs(a) * 0.005) for a in allowed)


def unsupported_numbers(narration: str, facts: ReportFacts, profile: ProfileSnapshot) -> list[str]:
    """The number tokens in narration that no fact backs — empty means it passes."""
    allowed = allowed_numbers(facts, profile)
    bad = []
    for token in _NUMBER_TOKEN.findall(narration):
        try:
            value = parse_turkish_number(token)
        except ValueError:
            bad.append(token)
            continue
        if not _is_backed(value, allowed):
            bad.append(token)
    return bad
