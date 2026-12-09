from datetime import date, timedelta
import random

from forecast.holidays import easter, holidays_between
from forecast.model import Event, Stay, forecast

TODAY = date(2027, 3, 1)  # a Monday
ROOMS = {"Duo": 4, "Solo": 2}


def history(days: int = 400, seed: int = 7, weekend: float = 0.9, weekday: float = 0.3) -> list[Stay]:
    """One-night stays: Friday and Saturday nights busy, other nights quiet, booked 0–20 days ahead."""
    rnd = random.Random(seed)
    stays = []
    for i in range(days, 0, -1):
        night = TODAY - timedelta(days=i)
        p = weekend if night.weekday() in (4, 5) else weekday
        for room_type, n in ROOMS.items():
            for _ in range(n):
                if rnd.random() < p:
                    lead = rnd.randint(0, 20)
                    stays.append(Stay(room_type, night, night + timedelta(days=1), night - timedelta(days=lead), "checked-out"))
    return stays


def test_learns_the_weekday_pattern():
    f = forecast(TODAY, 28, ROOMS, history(), [])
    far = [d for d in f.days if d.lead >= 21]
    fri_sat = [d.total.occupancy for d in far if d.date.weekday() in (4, 5)]
    others = [d.total.occupancy for d in far if d.date.weekday() not in (4, 5) and d.holiday is None]
    assert min(fri_sat) > max(others)
    assert 80 <= sum(fri_sat) / len(fri_sat) <= 100
    assert 20 <= sum(others) / len(others) <= 40
    assert f.factors.weekday[4] > 2 * f.factors.weekday[1]
    assert f.history_days == 365


def test_stays_between_the_rooms_on_the_books_and_capacity():
    tonight = [Stay("Duo", TODAY + timedelta(days=3), TODAY + timedelta(days=4), TODAY, "confirmed") for _ in range(4)]
    overbooked = [Stay("Solo", TODAY + timedelta(days=5), TODAY + timedelta(days=6), TODAY, "pending") for _ in range(3)]
    f = forecast(TODAY, 30, ROOMS, history() + tonight + overbooked, [Event(TODAY, TODAY + timedelta(days=29), 40)])
    for d in f.days:
        for c in d.types.values():
            assert c.on_books <= c.expected <= max(c.capacity, c.on_books)
            assert c.low <= c.expected <= c.high
    assert f.days[3].types["Duo"].expected == 4
    assert f.days[5].types["Solo"].on_books == 3 and f.days[5].types["Solo"].expected == 3


def test_cancelled_and_past_bookings_are_not_on_the_books():
    stays = history() + [
        Stay("Duo", TODAY + timedelta(days=2), TODAY + timedelta(days=3), TODAY, "cancelled"),
        Stay("Duo", TODAY - timedelta(days=1), TODAY + timedelta(days=3), TODAY - timedelta(days=9), "checked-in"),
    ]
    f = forecast(TODAY, 5, ROOMS, stays, [])
    assert f.days[2].types["Duo"].on_books == 1


def test_events_add_their_points():
    stays = history()
    day = TODAY + timedelta(days=40)  # far enough that nothing is booked yet
    plain = forecast(TODAY, 60, ROOMS, stays, [])
    lifted = forecast(TODAY, 60, ROOMS, stays, [Event(day, day + timedelta(days=1), 15)])
    i = 40
    assert lifted.days[i].event_points == 15
    assert abs((lifted.days[i].total.occupancy - plain.days[i].total.occupancy) - 15) < 0.6
    assert lifted.days[i + 2].total.expected == plain.days[i + 2].total.expected


def test_holidays_add_the_default_lift_without_history():
    f = forecast(TODAY, 40, ROOMS, [], [])  # Easter Monday is 28 days out: baseline only
    easter_monday = date(2027, 3, 29)
    assert easter(2027) == date(2027, 3, 28)
    d = next(d for d in f.days if d.date == easter_monday)
    assert d.holiday is not None and d.holiday.en == "Easter Monday"
    after = next(x for x in f.days if x.date == easter_monday + timedelta(days=7))  # same weekday, no holiday
    assert abs(d.total.occupancy - after.total.occupancy - 8) < 0.6
    assert f.history_days == 0 and f.backtest.mape is None


def test_gabon_holidays():
    days = holidays_between(date(2027, 1, 1), date(2027, 12, 31))
    assert days[date(2027, 8, 17)].fr == "Fête de l'indépendance"
    assert date(2027, 5, 6) in days  # Ascension: Easter + 39
    assert date(2027, 5, 17) in days  # Whit Monday: Easter + 50
    assert days[date(2027, 3, 9)].en == "Eid al-Fitr"
    assert len(days) == 14


def test_backtest_only_uses_bookings_made_before_its_cutoff():
    stays = history()
    base = forecast(TODAY, 7, ROOMS, stays, [])
    # A late booking for a night of the most recent backtest week, made after that week's cutoff.
    night = TODAY - timedelta(days=4)
    late = Stay("Solo", night, night + timedelta(days=1), night, "checked-out")
    with_late = forecast(TODAY, 7, ROOMS, stays + [late], [])
    week = len(base.backtest.weeks) - 1
    before = next(r for r in base.backtest.recent if r.date == night)
    after = next(r for r in with_late.backtest.recent if r.date == night)
    assert after.predicted == before.predicted  # not seen in advance …
    assert after.actual > before.actual  # … but counted once it happened
    assert len(base.backtest.weeks) == 8 and base.backtest.weeks[week].end == TODAY - timedelta(days=1)
    assert len(base.backtest.recent) == 14
    assert base.backtest.accuracy is not None and base.backtest.accuracy > 50
