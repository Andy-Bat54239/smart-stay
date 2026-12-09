"""Occupancy forecast for each room type: a seasonal baseline blended with pickup.

Pure functions, no I/O. Everything is counted in rooms per night ("the night of 24 Dec" is the
stay that checks in on 24 Dec or earlier and leaves on 25 Dec or later).

- **Baseline**: each room type's average occupancy × a weekday factor × a month factor, learnt
  from the last 365 nights. Each factor is pulled toward 1 (or toward the hotel's weekday
  factor, for a room type) when few nights back it up, so the yearly pattern appears as months
  of history come in.
- **Pickup**: the rooms already booked for a night, plus the rooms that were usually booked
  later than that, at the same lead time and on the same weekday (from each stay's creation date).
  The forecast stands at the start of the day, so tonight still expects today's usual walk-ins.
- **Blend**: tonight is all pickup; the baseline takes over linearly until it is alone 28 days out.
- **Holidays and events**: a holiday adds the effect seen on past holidays (8 points with no
  history); a manager's event adds its points. The forecast never goes below the rooms already
  booked nor above capacity (unless more is already booked).
- **Backtest**: each of the last 8 weeks is forecast again as it would have been 7 days before
  it started, from the stays booked by then only. Its errors give the accuracy and the
  uncertainty band at each lead time.
"""

from __future__ import annotations

from dataclasses import dataclass
from datetime import date, timedelta

import numpy as np

from .holidays import Holiday, holidays_between

METHOD = "seasonality+pickup"

HAPPENED = frozenset({"checked-in", "checked-out"})
ON_BOOKS = frozenset({"pending", "confirmed", "checked-in"})

FIT_DAYS = 365
BLEND_DAYS = 28
DEFAULT_RATE = 0.5  # occupancy assumed with no history at all
DEFAULT_HOLIDAY_POINTS = 8.0
K_WEEKDAY = 10.0  # shrinkage: a factor counts as much as this many nights at its prior
K_MONTH = 15.0
K_HOLIDAY = 3.0
K_PICKUP = 8.0
BAND_Z = 1.28  # 80 % band
BACKTEST_WEEKS = 8
BACKTEST_LEAD = 7
MIN_FIT_DAYS = 28  # a backtest week needs this much history before its cutoff
LEAD_BUCKETS = (7, 14, 28)  # upper bounds of the band's lead buckets; the last one is 28+
FALLBACK_BAND = 0.15  # band (share of capacity) when the backtest has too few errors
MAX_LEAD = 130


@dataclass(frozen=True)
class Stay:
    type: str
    check_in: date
    check_out: date
    created: date  # hotel date the booking was made
    status: str


@dataclass(frozen=True)
class Event:
    start: date
    end: date
    points: float


@dataclass(frozen=True)
class Cell:
    expected: float  # rooms
    low: float
    high: float
    on_books: int
    capacity: int

    @property
    def occupancy(self) -> float:
        return 100.0 * self.expected / self.capacity if self.capacity else 0.0


@dataclass(frozen=True)
class Day:
    date: date
    lead: int
    holiday: Holiday | None
    event_points: float
    total: Cell
    types: dict[str, Cell]


@dataclass(frozen=True)
class WeekScore:
    start: date
    end: date
    mape: float | None


@dataclass(frozen=True)
class Recent:
    date: date
    predicted: float  # hotel occupancy %
    actual: float


@dataclass(frozen=True)
class Backtest:
    mape: float | None
    accuracy: float | None
    weeks: list[WeekScore]
    recent: list[Recent]


@dataclass(frozen=True)
class Factors:
    weekday: list[float]  # Monday … Sunday
    month: list[float]  # January … December
    holiday_points: float


@dataclass(frozen=True)
class Forecast:
    method: str
    history_days: int
    stays: int
    days: list[Day]
    holidays: list[Holiday]
    backtest: Backtest
    factors: Factors


class _Book:
    """The stays as arrays indexed by night (days since `origin`)."""

    def __init__(self, today: date, horizon: int, rooms: dict[str, int], stays: list[Stay]):
        self.types = list(rooms)
        self.cap = np.array([rooms[t] for t in self.types], dtype=float)
        index = {t: i for i, t in enumerate(self.types)}
        stays = [s for s in stays if s.type in index and s.check_out > s.check_in]
        happened = [s for s in stays if s.status in HAPPENED]
        self.happened = len(happened)
        self.data_start = min((s.check_in for s in happened), default=None)
        lookback = today - timedelta(days=FIT_DAYS + 7 * (BACKTEST_WEEKS + 2))
        self.origin = min([s.check_in for s in stays] + [lookback])
        self.today = self.idx(today)
        self.n = self.today + horizon + 1
        days = [self.origin + timedelta(days=i) for i in range(self.n)]
        self.dow = np.array([d.weekday() for d in days])
        self.month = np.array([d.month - 1 for d in days])
        self.holidays = {self.idx(d): h for d, h in holidays_between(self.origin, days[-1]).items()}

        # Each night of a stay that happened: its room type, the night, and how long before it was booked.
        t, night, ell = [], [], []
        for s in happened:
            first, last, made = self.idx(s.check_in), self.idx(s.check_out), self.idx(s.created)
            for h in range(first, min(last, self.n)):
                t.append(index[s.type])
                night.append(h)
                ell.append(max(0, h - made))
        self.p_type = np.array(t, dtype=int)
        self.p_night = np.array(night, dtype=int)
        self.p_ell = np.array(ell, dtype=int)
        self.actual = np.zeros((len(self.types), self.n))
        np.add.at(self.actual, (self.p_type, self.p_night), 1)

        # Rooms on the books now (live forecast): bookings not cancelled, from tonight on.
        self.on_books_now = np.zeros((len(self.types), self.n))
        for s in stays:
            if s.status in ON_BOOKS:
                for h in range(max(self.idx(s.check_in), self.today), min(self.idx(s.check_out), self.n)):
                    self.on_books_now[index[s.type], h] += 1

    def idx(self, d: date) -> int:
        return (d - self.origin).days

    def day(self, i: int) -> date:
        return self.origin + timedelta(days=int(i))

    def on_books_at(self, a: int, horizon: int) -> np.ndarray:
        """Rooms booked before day `a` for the nights a … a+horizon−1 (backtest)."""
        sel = (self.p_night >= a) & (self.p_night < a + horizon) & (self.p_ell > self.p_night - a)
        out = np.zeros((len(self.types), horizon))
        np.add.at(out, (self.p_type[sel], self.p_night[sel] - a), 1)
        return out


@dataclass(frozen=True)
class _Fit:
    level: np.ndarray  # (T,) average occupancy rate
    weekday: np.ndarray  # (T, 7)
    hotel_weekday: np.ndarray  # (7,)
    month: np.ndarray  # (12,)
    holiday_points: float
    pickup: np.ndarray  # (T, 7, MAX_LEAD + 1): rooms usually booked less than L days before the night
    days: int


def _shrink(raw: float, n: float, prior: float, k: float) -> float:
    return (n * raw + k * prior) / (n + k)


def _fit(book: _Book, a: int) -> _Fit:
    """Learn the model from the nights before day `a` and the stays booked before it."""
    types = len(book.types)
    lo = a if book.data_start is None else max(a - FIT_DAYS, book.idx(book.data_start))
    days = max(0, a - lo)
    if days == 0:
        return _Fit(np.full(types, DEFAULT_RATE), np.ones((types, 7)), np.ones(7), np.ones(12), DEFAULT_HOLIDAY_POINTS,
                    np.zeros((types, 7, MAX_LEAD + 1)), 0)

    rate = book.actual[:, lo:a] / book.cap[:, None]
    hotel = book.actual[:, lo:a].sum(axis=0) / book.cap.sum()
    dow, mon = book.dow[lo:a], book.month[lo:a]
    level = rate.mean(axis=1)
    hotel_level = hotel.mean()

    nights = np.array([(dow == w).sum() for w in range(7)])
    hotel_weekday = np.ones(7)
    weekday = np.ones((types, 7))
    for w in range(7):
        m = dow == w
        raw = hotel[m].mean() / hotel_level if nights[w] and hotel_level > 0 else 1.0
        hotel_weekday[w] = _shrink(raw, nights[w], 1.0, K_WEEKDAY)
        for t in range(types):
            raw_t = rate[t, m].mean() / level[t] if nights[w] and level[t] > 0 else hotel_weekday[w]
            weekday[t, w] = _shrink(raw_t, nights[w], hotel_weekday[w], K_WEEKDAY)

    expected = hotel_level * hotel_weekday[dow]
    ratio = np.divide(hotel, expected, out=np.ones_like(hotel), where=expected > 0)
    month = np.ones(12)
    for mo in range(12):
        m = mon == mo
        if m.any():
            month[mo] = _shrink(ratio[m].mean(), m.sum(), 1.0, K_MONTH)

    base = expected * month[mon]
    diffs = [100 * (hotel[i - lo] - base[i - lo]) for i in book.holidays if lo <= i < a]
    holiday_points = _shrink(float(np.mean(diffs)), len(diffs), DEFAULT_HOLIDAY_POINTS, K_HOLIDAY) if diffs else DEFAULT_HOLIDAY_POINTS

    sel = (book.p_night >= lo) & (book.p_night < a)
    hist = np.zeros((types, 7, MAX_LEAD + 1))
    np.add.at(hist, (book.p_type[sel], book.dow[book.p_night[sel]], np.minimum(book.p_ell[sel], MAX_LEAD)), 1)
    # below[t, w, L] = nights of stays booked less than L days ahead
    below = np.concatenate([np.zeros((types, 7, 1)), np.cumsum(hist, axis=2)[:, :, :-1]], axis=2)
    per_weekday = below / np.maximum(nights, 1)[None, :, None]
    overall = below.sum(axis=1) / days
    pickup = (nights[None, :, None] * per_weekday + K_PICKUP * overall[:, None, :]) / (nights[None, :, None] + K_PICKUP)
    return _Fit(level, weekday, hotel_weekday, month, holiday_points, pickup, days)


def _predict(book: _Book, fit: _Fit, a: int, horizon: int, on_books: np.ndarray, extra_points: np.ndarray) -> np.ndarray:
    """Expected rooms per type for the nights a … a+horizon−1, standing at day `a`."""
    nights = np.arange(a, a + horizon)
    lead = nights - a
    dw, mo = book.dow[nights], book.month[nights]
    base = np.clip(fit.level[:, None] * fit.weekday[:, dw] * fit.month[mo][None, :], 0, 1) * book.cap[:, None]
    pick = on_books + fit.pickup[:, dw, np.minimum(lead + 1, MAX_LEAD)]  # booked on the day itself … lead days before
    alpha = np.clip(1 - lead / BLEND_DAYS, 0, 1)
    fc = alpha * pick + (1 - alpha) * base
    holiday = np.array([fit.holiday_points if i in book.holidays else 0.0 for i in nights])
    fc = fc + (holiday + extra_points)[None, :] / 100 * book.cap[:, None]
    return np.clip(fc, on_books, np.maximum(book.cap[:, None], on_books))


def _bucket(lead: int) -> int:
    for b, upper in enumerate(LEAD_BUCKETS):
        if lead < upper:
            return b
    return len(LEAD_BUCKETS)


def _rmse(errors: list[float], fallback: float) -> float:
    return float(np.sqrt(np.mean(np.square(errors)))) if len(errors) >= 5 else fallback


def _backtest(book: _Book) -> tuple[Backtest, np.ndarray, np.ndarray]:
    """Weekly scores, the last 14 nights, and the band (rooms) per type and for the hotel, by lead bucket."""
    buckets = len(LEAD_BUCKETS) + 1
    type_errors: list[list[list[float]]] = [[[] for _ in range(buckets)] for _ in book.types]
    hotel_errors: list[list[float]] = [[] for _ in range(buckets)]
    weeks: list[WeekScore] = []
    recent: list[Recent] = []
    total_cap = book.cap.sum()
    start = None if book.data_start is None else book.idx(book.data_start)

    for k in range(BACKTEST_WEEKS, 0, -1):
        week = book.today - 7 * k
        a = week - BACKTEST_LEAD
        if start is None or a - start < MIN_FIT_DAYS:
            continue
        horizon = book.today - a
        fit = _fit(book, a)
        fc = _predict(book, fit, a, horizon, book.on_books_at(a, horizon), np.zeros(horizon))
        actual = book.actual[:, a:book.today]
        for lead in range(horizon):
            b = _bucket(lead)
            for t in range(len(book.types)):
                type_errors[t][b].append(fc[t, lead] - actual[t, lead])
            hotel_errors[b].append(fc[:, lead].sum() - actual[:, lead].sum())
        span = slice(BACKTEST_LEAD, BACKTEST_LEAD + 7)
        predicted = 100 * fc[:, span].sum(axis=0) / total_cap
        observed = 100 * actual[:, span].sum(axis=0) / total_cap
        ape = [abs(p - o) / o * 100 for p, o in zip(predicted, observed) if o > 0]
        weeks.append(WeekScore(book.day(week), book.day(week + 6), round(float(np.mean(ape)), 1) if ape else None))
        if k <= 2:
            recent += [Recent(book.day(week + j), round(float(p), 1), round(float(o), 1)) for j, (p, o) in enumerate(zip(predicted, observed))]

    scored = [w.mape for w in weeks if w.mape is not None]
    mape = round(float(np.mean(scored)), 1) if scored else None
    accuracy = None if mape is None else round(max(0.0, 100 - mape), 1)
    type_band = np.array([[BAND_Z * _rmse(type_errors[t][b], FALLBACK_BAND * book.cap[t]) for b in range(buckets)] for t in range(len(book.types))])
    hotel_band = np.array([BAND_Z * _rmse(hotel_errors[b], FALLBACK_BAND * total_cap) for b in range(buckets)])
    return Backtest(mape, accuracy, weeks, recent), type_band, hotel_band


def forecast(today: date, horizon: int, rooms: dict[str, int], stays: list[Stay], events: list[Event]) -> Forecast:
    """Forecast the nights today … today+horizon−1 for each room type and for the hotel."""
    book = _Book(today, horizon, rooms, stays)
    backtest, type_band, hotel_band = _backtest(book)
    a = book.today
    fit = _fit(book, a)
    nights = [today + timedelta(days=i) for i in range(horizon)]
    extra = np.array([sum(e.points for e in events if e.start <= d <= e.end) for d in nights], dtype=float)
    on_books = book.on_books_now[:, a:a + horizon]
    fc = _predict(book, fit, a, horizon, on_books, extra)

    days: list[Day] = []
    total_cap = int(book.cap.sum())
    for lead, d in enumerate(nights):
        b = _bucket(lead)
        types: dict[str, Cell] = {}
        for t, name in enumerate(book.types):
            cap, booked, exp = int(book.cap[t]), int(on_books[t, lead]), float(fc[t, lead])
            top = max(cap, booked)
            types[name] = Cell(round(exp, 2), round(float(max(booked, exp - type_band[t, b])), 2), round(float(min(top, exp + type_band[t, b])), 2), booked, cap)
        booked = int(on_books[:, lead].sum())
        exp = float(fc[:, lead].sum())
        top = max(total_cap, booked)
        total = Cell(round(exp, 2), round(float(max(booked, exp - hotel_band[b])), 2), round(float(min(top, exp + hotel_band[b])), 2), booked, total_cap)
        days.append(Day(d, lead, book.holidays.get(a + lead), float(extra[lead]), total, types))

    factors = Factors([round(float(x), 3) for x in fit.hotel_weekday], [round(float(x), 3) for x in fit.month], round(fit.holiday_points, 1))
    holidays = [h for h in (book.holidays.get(a + i) for i in range(horizon)) if h is not None]
    return Forecast(METHOD, fit.days, book.happened, days, holidays, backtest, factors)
