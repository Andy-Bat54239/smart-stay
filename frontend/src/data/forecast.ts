// The occupancy forecast. API mode: computed by the Python service from the hotel's bookings and
// served by /api/forecast (store slice `forecast`). Demo mode: the scripted curve in seed.ts.
// `forecastSeries` gives both in one shape to the what-if card, the assistant and the copilot.
import { addDays } from 'date-fns';
import { apiMode } from '@/api/mode';
import { today } from '@/lib/utils';
import { baselineForecast, MODEL_INFO, seedRooms, type RoomType } from './seed';

export interface ForecastCell {
  /** Rooms expected (with the likely range), rooms already booked, rooms in total. */
  expected: number;
  occupancy: number;
  low: number;
  high: number;
  onBooks: number;
  capacity: number;
}

export interface ForecastDay {
  date: Date;
  total: ForecastCell;
  types: Partial<Record<RoomType, ForecastCell>>;
  holiday?: { en: string; fr: string };
  /** Points the manager's events add to this night (already in the forecast). */
  eventPoints: number;
}

export interface ForecastEventItem {
  id: string;
  name: string;
  start: Date;
  end: Date;
  points: number;
  createdBy: string;
}

export interface PriceSuggestion {
  date: Date;
  roomType: RoomType;
  occupancy: number;
  /** Percent; prices never change by themselves. */
  change: number;
  price: number;
  suggested: number;
  decision?: 'accepted' | 'dismissed';
  decidedBy?: string;
}

export interface Forecast {
  today: Date;
  /** When the forecast shown was made (none yet: undefined). */
  asOf?: Date;
  /** Not from today, or the last attempt to refresh it failed. */
  stale: boolean;
  lastAttempt?: Date;
  lastAttemptFailed: boolean;
  method?: string;
  historyDays?: number;
  stays?: number;
  mape?: number;
  accuracy?: number;
  /** Each of the last 8 weeks forecast 7 days ahead: its error. */
  weeks: { start: Date; end: Date; mape?: number }[];
  /** The last 14 nights: occupancy forecast 7+ days ahead against what happened (%). */
  recent: { date: Date; predicted: number; actual: number }[];
  factors?: { weekday: number[]; month: number[]; holidayPoints: number };
  days: ForecastDay[];
  holidays: { date: Date; en: string; fr: string }[];
  events: ForecastEventItem[];
  recommendations: PriceSuggestion[];
  risks: { date: Date; roomTypes: RoomType[]; overbooked: boolean }[];
  staffing: { date: Date; rooms: number; housekeepers: number; frontDesk: number; kitchen: number }[];
  elasticity: number;
  prices: Partial<Record<RoomType, number>>;
}

/** A night of the what-if chart: occupancy % with its band; `actual` for past nights. */
export interface SeriesPoint {
  date: Date;
  base: number;
  low: number;
  high: number;
  actual?: number;
  event?: { en: string; fr: string; lift?: number };
}

export interface Series {
  points: SeriesPoint[];
  /** e.g. "Seasonality + pickup · accuracy 83.4% · MAPE 16.6%". */
  model: { en: string; fr: string };
  elasticity: number;
  rooms: number;
  /** Average nightly rate (FCFA) across the rooms. */
  adr: number;
  /** API mode with no forecast yet. */
  empty: boolean;
}

/** The forecast for the next `days` nights plus the 14 nights before, in demo or API mode. */
export function forecastSeries(days: number, forecast: Forecast | null | undefined): Series {
  if (!apiMode) {
    return {
      points: baselineForecast(days).map((d) => ({ date: d.date, base: d.base, low: d.low, high: d.high, actual: d.actual, event: d.event })),
      model: { en: `${MODEL_INFO.name} · accuracy ${MODEL_INFO.accuracy}% · MAPE ${MODEL_INFO.mape}%`, fr: `${MODEL_INFO.name} · précision ${MODEL_INFO.accuracy}% · MAPE ${MODEL_INFO.mape}%` },
      elasticity: -0.9,
      rooms: seedRooms.length,
      adr: Math.round(seedRooms.reduce((s, r) => s + r.price, 0) / seedRooms.length),
      empty: false,
    };
  }
  const f = forecast;
  const first = f?.days[0];
  const rooms = first?.total.capacity ?? 0;
  const adr = first && rooms
    ? Math.round(Object.entries(first.types).reduce((s, [tp, c]) => s + (f!.prices[tp as RoomType] ?? 0) * (c?.capacity ?? 0), 0) / rooms)
    : 0;
  const pct = (rooms: number, c: ForecastCell) => (c.capacity ? (100 * rooms) / c.capacity : 0);
  /** The manager's event(s) on that night, by name. */
  const eventOn = (date: Date, lift: number) => {
    const names = (f?.events ?? []).filter((e) => e.start <= date && date <= e.end).map((e) => e.name).join(' · ');
    return { en: names || 'Event', fr: names || 'Événement', lift };
  };
  const past: SeriesPoint[] = (f?.recent ?? []).map((r) => ({ date: r.date, base: r.predicted, low: r.predicted, high: r.predicted, actual: r.actual }));
  const ahead: SeriesPoint[] = (f?.days ?? []).slice(0, days).map((d) => ({
    date: d.date,
    base: d.total.occupancy,
    low: pct(d.total.low, d.total),
    high: pct(d.total.high, d.total),
    event: d.holiday ? { en: d.holiday.en, fr: d.holiday.fr } : d.eventPoints ? eventOn(d.date, d.eventPoints) : undefined,
  }));
  const acc = f?.accuracy;
  return {
    points: [...past, ...ahead],
    model: {
      en: `Seasonality + pickup${acc !== undefined ? ` · accuracy ${acc}% · MAPE ${f!.mape}%` : ''}`,
      fr: `Saisonnalité + rythme de réservation${acc !== undefined ? ` · précision ${String(acc).replace('.', ',')} % · MAPE ${String(f!.mape).replace('.', ',')} %` : ''}`,
    },
    elasticity: f?.elasticity ?? -0.9,
    rooms,
    adr,
    empty: !f || f.days.length === 0,
  };
}

/** Upcoming nights (from today) of the series: occupancy % per night. */
export const upcoming = (s: Series) => s.points.filter((p) => p.date >= today() && p.date < addDays(today(), 400));
