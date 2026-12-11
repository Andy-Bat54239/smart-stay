// API mode: the Reports page's figures, read from /api/reports for a chosen period. They are
// computed on the server (backend README, "Reports") and reloaded when the store reloads.
import { useEffect, useState } from 'react';
import { addDays, endOfMonth, startOfISOWeek, startOfMonth, startOfYear, subMonths, subWeeks, subYears } from 'date-fns';
import { useStore } from '@/data/store';
import { today } from '@/lib/utils';
import { api, download } from './client';
import { useApiError } from './errors';
import { isoDay } from './mappers';
import { apiMode } from './mode';
import type { BreakdownRowDto, KpiReportDto, MixDto, RecipientDto, RevenuePointDto } from './types';

export type Preset = 'month' | 'last-month' | '30d' | 'year' | 'custom';
export type Grain = 'day' | 'week' | 'month' | 'year';
export type Dim = 'month' | 'channel' | 'type' | 'nationality';
export interface Period {
  from: Date;
  to: Date;
}

/** This month (to date), last month, the last 30 days or this year (to date). */
export function presetPeriod(p: Exclude<Preset, 'custom'>): Period {
  const d = today();
  switch (p) {
    case 'month':
      return { from: startOfMonth(d), to: d };
    case 'last-month': {
      const m = subMonths(d, 1);
      return { from: startOfMonth(m), to: endOfMonth(m) };
    }
    case '30d':
      return { from: addDays(d, -29), to: d };
    case 'year':
      return { from: startOfYear(d), to: d };
  }
}

/** The revenue chart shows a fixed window ending with the period: 30 days, 12 weeks, 12 months or 3 years. */
export function revenueWindow(grain: Grain, to: Date): Period {
  switch (grain) {
    case 'day':
      return { from: addDays(to, -29), to };
    case 'week':
      return { from: subWeeks(startOfISOWeek(to), 11), to };
    case 'month':
      return { from: subMonths(startOfMonth(to), 11), to };
    case 'year':
      return { from: startOfYear(subYears(to, 2)), to };
  }
}

/** A JSON GET that runs again when its URL changes or the store reloads (live updates). */
function useGet<T>(path: string | null): { data?: T; loading: boolean } {
  const store = useStore();
  const fail = useApiError();
  const [state, setState] = useState<{ data?: T; loading: boolean }>({ loading: !!path });
  // Each store reload (after our own changes or a live event) gives new arrays here.
  const version = [store.reservations, store.charges];
  useEffect(() => {
    if (!path) return;
    let alive = true;
    setState((s) => ({ ...s, loading: true }));
    api<T>(path)
      .then((data) => alive && setState({ data, loading: false }))
      .catch((err) => {
        if (!alive) return;
        setState((s) => ({ ...s, loading: false }));
        fail(err);
      });
    return () => {
      alive = false;
    };
  }, [path, ...version]); // eslint-disable-line react-hooks/exhaustive-deps
  return state;
}

const range = (p: Period) => `from=${isoDay(p.from)}&to=${isoDay(p.to)}`;

export function useReportData(period: Period, grain: Grain) {
  const on = apiMode;
  const kpis = useGet<KpiReportDto>(on ? `/reports/kpis?${range(period)}` : null);
  const mix = useGet<MixDto>(on ? `/reports/mix?${range(period)}` : null);
  const revenue = useGet<RevenuePointDto[]>(on ? `/reports/revenue?grain=${grain}&${range(revenueWindow(grain, period.to))}` : null);
  return { kpis: kpis.data, mix: mix.data, revenue: revenue.data, loading: kpis.loading || mix.loading || revenue.loading };
}

export function useBreakdown(period: Period, dim: Dim) {
  return useGet<BreakdownRowDto[]>(apiMode ? `/reports/breakdown?dim=${dim}&${range(period)}` : null);
}

/** Staff a scheduled report can go to (active, allowed to view reports). */
export function useRecipients(enabled: boolean) {
  return useGet<RecipientDto[]>(apiMode && enabled ? '/report-schedules/recipients' : null).data ?? [];
}

/** Downloads a report file built on the server (audited there). The arrivals report covers `period.to`; the forecast starts today. */
export function exportReport(
  report: 'performance' | 'revenue' | 'arrivals' | 'forecast' | 'custom',
  period: Period,
  format: 'pdf' | 'xlsx',
  lang: 'en' | 'fr',
  builder?: { dim: Dim; metrics: string[] },
) {
  const q = new URLSearchParams({ report, format, lang, from: isoDay(report === 'arrivals' ? period.to : period.from), to: isoDay(period.to) });
  if (builder) {
    q.set('dim', builder.dim);
    q.set('metrics', builder.metrics.join(','));
  }
  return download(`/reports/export?${q}`, `lephilo-${report}.${format}`);
}

/** French names of the nationalities the server reports in English (others are shown as they are). */
const NATIONALITY_FR: Record<string, string> = {
  Cameroon: 'Cameroun',
  'Equatorial Guinea': 'Guinée équatoriale',
  Other: 'Autres',
  Senegal: 'Sénégal',
  Nigeria: 'Nigéria',
  Belgium: 'Belgique',
  Italy: 'Italie',
  Morocco: 'Maroc',
  Germany: 'Allemagne',
  Spain: 'Espagne',
  'United States': 'États-Unis',
};
export const nationalityLabel = (key: string, lang: 'en' | 'fr') => (lang === 'fr' ? (NATIONALITY_FR[key] ?? key) : key);

/** A date and time at the auberge (Africa/Libreville), whatever the browser's time zone: schedules run on hotel time. */
export function hotelTime(d: Date, lang: 'en' | 'fr') {
  return new Intl.DateTimeFormat(lang === 'fr' ? 'fr-FR' : 'en-GB', {
    timeZone: 'Africa/Libreville', weekday: 'short', day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit',
  }).format(d);
}

/** Relative change in percent (undefined when there was nothing before). */
export const change = (now: number, before: number) => (before ? ((now - before) / before) * 100 : undefined);
