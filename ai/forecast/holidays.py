"""Gabon's public holidays (to confirm with the client).

Fixed dates, the Christian holidays that follow Easter, and the two Eids. The Eid dates depend on
the moon being sighted, so the table below holds the expected dates and may be a day off.
"""

from __future__ import annotations

from dataclasses import dataclass
from datetime import date, timedelta


@dataclass(frozen=True)
class Holiday:
    date: date
    en: str
    fr: str


# (month, day, English, French)
FIXED = (
    (1, 1, "New Year's Day", "Jour de l'an"),
    (4, 17, "Women's Day", "Journée de la femme"),
    (5, 1, "Labour Day", "Fête du travail"),
    (8, 15, "Assumption", "Assomption"),
    (8, 16, "Independence Day", "Fête de l'indépendance"),
    (8, 17, "Independence Day", "Fête de l'indépendance"),
    (8, 30, "Liberation Day", "Journée de la libération"),
    (11, 1, "All Saints' Day", "Toussaint"),
    (12, 25, "Christmas Day", "Noël"),
)

# Expected dates (moon sighting may move them by a day).
EID_AL_FITR = {2025: date(2025, 3, 30), 2026: date(2026, 3, 20), 2027: date(2027, 3, 9), 2028: date(2028, 2, 26)}
EID_AL_ADHA = {2025: date(2025, 6, 6), 2026: date(2026, 5, 27), 2027: date(2027, 5, 16), 2028: date(2028, 5, 5)}


def easter(year: int) -> date:
    """Easter Sunday (Gregorian calendar, anonymous algorithm)."""
    a = year % 19
    b, c = divmod(year, 100)
    d, e = divmod(b, 4)
    f = (b + 8) // 25
    g = (b - f + 1) // 3
    h = (19 * a + b - d - g + 15) % 30
    i, k = divmod(c, 4)
    l = (32 + 2 * e + 2 * i - h - k) % 7  # noqa: E741 (the algorithm's name)
    m = (a + 11 * h + 22 * l) // 451
    month, day = divmod(h + l - 7 * m + 114, 31)
    return date(year, month, day + 1)


def holidays_of(year: int) -> list[Holiday]:
    days = [Holiday(date(year, m, d), en, fr) for m, d, en, fr in FIXED]
    e = easter(year)
    days += [
        Holiday(e + timedelta(days=1), "Easter Monday", "Lundi de Pâques"),
        Holiday(e + timedelta(days=39), "Ascension Day", "Ascension"),
        Holiday(e + timedelta(days=50), "Whit Monday", "Lundi de Pentecôte"),
    ]
    if year in EID_AL_FITR:
        days.append(Holiday(EID_AL_FITR[year], "Eid al-Fitr", "Aïd el-Fitr"))
    if year in EID_AL_ADHA:
        days.append(Holiday(EID_AL_ADHA[year], "Eid al-Adha (Tabaski)", "Aïd el-Kébir (Tabaski)"))
    return days


def holidays_between(start: date, end: date) -> dict[date, Holiday]:
    """Holidays from `start` to `end` (both included), one per date: two on the same day share it."""
    out: dict[date, Holiday] = {}
    for year in range(start.year, end.year + 1):
        for h in holidays_of(year):
            if start <= h.date <= end:
                if h.date in out:
                    prev = out[h.date]
                    h = Holiday(h.date, f"{prev.en} · {h.en}", f"{prev.fr} · {h.fr}")
                out[h.date] = h
    return dict(sorted(out.items()))
