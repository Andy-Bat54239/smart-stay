import { useMemo, useState } from 'react';
import { addDays, format, isWeekend } from 'date-fns';
import { CartesianGrid, Line, LineChart, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import { AlertTriangle, CalendarPlus, Check, Download, FileSpreadsheet, Gauge, RefreshCw, Tag, Users, X, TrendingUp } from 'lucide-react';
import { toast } from 'sonner';
import { AppShell } from '@/components/layout/AppShell';
import { ForecastWhatIf } from '@/components/dashboard/ForecastWhatIf';
import { Button } from '@/components/ui/button';
import { Card, CardHeader } from '@/components/ui/card';
import { Badge } from '@/components/ui/badge';
import { Field, Input, Stat, td, th } from '@/components/ui/form';
import { useLanguage } from '@/context/LanguageContext';
import { useSession } from '@/context/SessionContext';
import { useStore } from '@/data/store';
import { baselineForecast, forecastEvents, MODEL_INFO, seedRooms, type RoomType } from '@/data/seed';
import type { Forecast } from '@/data/forecast';
import { apiMode } from '@/api/mode';
import { exportReport, hotelTime } from '@/api/reports';
import { useApiError } from '@/api/errors';
import { cn, downloadCsv, fcfa, fmtDate, today } from '@/lib/utils';

const TYPES: RoomType[] = ['Solo', 'Duo', 'VIP', 'Standard'];
const COUNT: Record<RoomType, number> = Object.fromEntries(TYPES.map((t) => [t, seedRooms.filter((r) => r.type === t).length])) as Record<RoomType, number>;
const PRICE: Record<RoomType, number> = Object.fromEntries(TYPES.map((t) => [t, seedRooms.find((r) => r.type === t)!.price])) as Record<RoomType, number>;
const HEAT_DAYS = 28;

// How each room type reacts to weekends vs weekdays (demo assumption)
const TYPE_BIAS: Record<RoomType, { weekday: number; weekend: number }> = {
  Solo: { weekday: 1.12, weekend: 0.82 },
  Duo: { weekday: 0.92, weekend: 1.12 },
  VIP: { weekday: 0.8, weekend: 1.22 },
  Standard: { weekday: 0.88, weekend: 1.15 },
};

interface LocalEvent { date: string; name: string; lift: number }

// ── What the cards show, in both modes ─────────────────────────────────────

interface DemandDay {
  date: Date;
  occ: number;
  byType: Partial<Record<RoomType, number>>;
  /** A holiday or an event that night. */
  marker: boolean;
}

interface Rec {
  key: string;
  date: Date;
  tp: RoomType;
  v: number;
  change: number;
  suggested: number;
  decision?: 'yes' | 'no';
  decidedBy?: string;
}

interface RiskDay { date: Date; types: RoomType[]; overbooked?: boolean }
interface StaffDay { date: Date; rooms: number; hk: number; fd: number; kitchen: number }
interface EventRow { key: string; date: Date; end?: Date; name: string; badge: string; remove?: () => void }

const heat = (v: number) => `color-mix(in oklab, var(--series-1) ${Math.round(8 + (v / 100) * 92)}%, var(--surface))`;

function Stats({ demand, totalRooms, accuracy, mape, riskDays }: { demand: DemandDay[]; totalRooms: number; accuracy?: number; mape?: number; riskDays: number }) {
  const { t } = useLanguage();
  const avg = (list: DemandDay[]) => (list.length ? list.reduce((s, d) => s + d.occ, 0) / list.length : 0);
  const roomNights = Math.round(demand.reduce((s, d) => s + (d.occ / 100) * totalRooms, 0));
  return (
    <div className="mb-5 grid grid-cols-2 gap-3 lg:grid-cols-4">
      <Stat label={t('Next 7 days', '7 prochains jours')} value={`${avg(demand.slice(0, 7)).toFixed(0)}%`} sub={t('avg occupancy', 'occupation moyenne')} />
      <Stat label={t('Next 4 weeks', '4 prochaines semaines')} value={`${avg(demand).toFixed(0)}%`} sub={t(`${roomNights} room-nights`, `${roomNights} nuitées`)} />
      <Stat
        label={t('Forecast accuracy', 'Précision')}
        value={accuracy !== undefined ? `${accuracy}%` : '—'}
        sub={mape !== undefined ? `MAPE ${mape}%` : t('not measured yet', 'pas encore mesurée')}
        tone={accuracy === undefined ? undefined : accuracy >= 80 ? 'ok' : 'warn'}
      />
      <Stat label={t('Overbooking risk days', 'Jours à risque')} value={riskDays} tone={riskDays ? 'bad' : 'ok'} sub={t('≥ 95% on a room type', '≥ 95 % sur un type')} />
    </div>
  );
}

function HeatMap({ demand, types, count }: { demand: DemandDay[]; types: RoomType[]; count: Partial<Record<RoomType, number>> }) {
  const { t, lang } = useLanguage();
  return (
    <Card>
      <CardHeader icon={<Gauge />} title={t('Demand heat map · next 4 weeks', 'Carte de la demande · 4 semaines')} subtitle={t('Predicted occupancy by room type and day', 'Occupation prévue par type de chambre et par jour')} />
      <div className="overflow-x-auto p-5 scrollbar-thin">
        <div className="min-w-[860px]">
          <div className="grid gap-1" style={{ gridTemplateColumns: `90px repeat(${demand.length}, minmax(0,1fr))` }}>
            <div />
            {demand.map((d) => (
              <div key={+d.date} className={cn('text-center text-[9px] font-semibold text-muted', isWeekend(d.date) && 'text-ink')}>
                {fmtDate(d.date, lang, 'EEEEE')}<br />{fmtDate(d.date, lang, 'd')}
              </div>
            ))}
            {types.map((tp, row) => (
              <div key={tp} className="contents">
                <div className="flex items-center text-xs font-semibold text-foreground">{tp} <span className="ml-1 text-[10px] text-muted">×{count[tp] ?? 0}</span></div>
                {demand.map((d) => {
                  const v = d.byType[tp] ?? 0;
                  return (
                    <div key={+d.date} title={`${tp} · ${fmtDate(d.date, lang, 'EEE d MMM')}: ${v}%`} className={cn('relative grid h-9 place-items-center rounded-md text-[10px] font-bold tabular', v > 60 ? 'text-white' : 'text-foreground')} style={{ background: heat(v) }}>
                      {v}
                      {d.marker && row === 0 && <span className="absolute -top-1 right-0.5 text-[9px] text-ai">★</span>}
                    </div>
                  );
                })}
              </div>
            ))}
          </div>
          <div className="mt-3 flex items-center gap-3 text-[11px] text-muted">
            <span>0%</span><span className="h-2.5 w-40 rounded-full" style={{ background: `linear-gradient(90deg, ${heat(0)}, ${heat(50)}, ${heat(100)})` }} /><span>100%</span>
            <span className="ml-4 text-ai">★ {t('holiday or event', 'férié ou événement')}</span>
          </div>
        </div>
      </div>
    </Card>
  );
}

function PriceCard({ recs, onDecide, subtitle, accepted, scroll }: { recs: Rec[]; onDecide?: (r: Rec, d: 'yes' | 'no') => void; subtitle: string; accepted: string; scroll?: boolean }) {
  const { t, lang } = useLanguage();
  return (
    <Card>
      <CardHeader icon={<Tag />} title={t('Dynamic pricing recommendations', 'Recommandations de prix dynamiques')} subtitle={subtitle} />
      <div className={cn('overflow-x-auto p-3', scroll && 'max-h-[440px] overflow-y-auto scrollbar-thin')}>
        <table className="w-full min-w-[480px] text-[13px]">
          <thead><tr><th className={th}>{t('Date', 'Date')}</th><th className={th}>{t('Type', 'Type')}</th><th className={cn(th, 'text-right')}>{t('Demand', 'Demande')}</th><th className={cn(th, 'text-right')}>{t('Suggested', 'Proposé')}</th><th className={th} /></tr></thead>
          <tbody>
            {recs.map((r) => (
              <tr key={r.key} className="border-t">
                <td className={cn(td, 'text-foreground')}>{fmtDate(r.date, lang, 'EEE d MMM')}</td>
                <td className={td}>{r.tp}</td>
                <td className={cn(td, 'text-right tabular')}>{r.v}%</td>
                <td className={cn(td, 'text-right')}>
                  <span className={cn('font-bold tabular', r.change > 0 ? 'text-ok' : 'text-bad')}>{r.change > 0 ? '+' : ''}{r.change}%</span>
                  <span className="block text-[11px] text-muted tabular">{fcfa(r.suggested)}</span>
                </td>
                <td className={cn(td, 'text-right')}>
                  {r.decision ? (
                    <span title={r.decidedBy}><Badge tone={r.decision === 'yes' ? 'ok' : 'neutral'}>{r.decision === 'yes' ? accepted : t('Dismissed', 'Ignoré')}</Badge></span>
                  ) : onDecide ? (
                    <div className="flex justify-end gap-1">
                      <button aria-label={t('Accept', 'Accepter')} className="grid size-7 place-items-center rounded-lg bg-ok-soft text-ok" onClick={() => onDecide(r, 'yes')}><Check className="size-3.5" /></button>
                      <button aria-label={t('Dismiss', 'Ignorer')} className="grid size-7 place-items-center rounded-lg bg-surface-2 text-muted" onClick={() => onDecide(r, 'no')}><X className="size-3.5" /></button>
                    </div>
                  ) : null}
                </td>
              </tr>
            ))}
            {!recs.length && <tr><td colSpan={5} className="py-8 text-center text-muted">{t('Prices are well aligned with demand.', 'Les prix sont alignés sur la demande.')}</td></tr>}
          </tbody>
        </table>
      </div>
    </Card>
  );
}

function EventsCard({ rows, onAdd, lastDay, withEnd }: { rows: EventRow[]; onAdd?: (e: { date: string; end: string; name: string; lift: number }) => Promise<boolean>; lastDay: Date; withEnd?: boolean }) {
  const { t, lang } = useLanguage();
  const [ev, setEv] = useState({ date: format(addDays(today(), 10), 'yyyy-MM-dd'), end: '', name: '', lift: 15 });
  const [busy, setBusy] = useState(false);
  return (
    <Card>
      <CardHeader icon={<CalendarPlus />} title={t('Seasonal & event drivers', 'Saisonnalité & événements')} subtitle={t('Add a local event — the forecast updates', 'Ajoutez un événement — la prévision se met à jour')} />
      <div className="space-y-2 p-5">
        {rows.map((e) => (
          <div key={e.key} className="flex items-center gap-3 rounded-xl border px-3 py-2.5 text-sm">
            <span className="w-28 text-xs text-muted">{fmtDate(e.date, lang, 'EEE d MMM')}{e.end && +e.end !== +e.date ? ` → ${fmtDate(e.end, lang, 'd MMM')}` : ''}</span>
            <span className="flex-1 font-semibold text-foreground">{e.name}</span>
            <Badge tone="ai">{e.badge}</Badge>
            {e.remove && <button aria-label={t('Remove event', 'Supprimer l’événement')} onClick={e.remove}><X className="size-3.5 text-muted" /></button>}
          </div>
        ))}
        {!rows.length && <p className="py-2 text-sm text-muted">{t('No holiday or event in the next 4 weeks.', 'Aucun férié ni événement dans les 4 prochaines semaines.')}</p>}
        {onAdd && (
          <form
            className={cn('grid gap-2 pt-2 sm:items-end', withEnd ? 'sm:grid-cols-[130px_130px_1fr_80px_auto]' : 'sm:grid-cols-[140px_1fr_90px_auto]')}
            onSubmit={async (e) => {
              e.preventDefault();
              if (!ev.name.trim()) return;
              setBusy(true);
              const ok = await onAdd({ ...ev, name: ev.name.trim(), end: ev.end || ev.date });
              setBusy(false);
              if (ok) setEv({ ...ev, name: '', end: '' });
            }}
          >
            <Field label={withEnd ? t('From', 'Du') : t('Date', 'Date')}><Input type="date" value={ev.date} min={format(today(), 'yyyy-MM-dd')} max={format(lastDay, 'yyyy-MM-dd')} onChange={(e) => setEv({ ...ev, date: e.target.value })} /></Field>
            {withEnd && <Field label={t('To', 'Au')}><Input type="date" value={ev.end || ev.date} min={ev.date} max={format(lastDay, 'yyyy-MM-dd')} onChange={(e) => setEv({ ...ev, end: e.target.value })} /></Field>}
            <Field label={t('Event', 'Événement')}><Input value={ev.name} onChange={(e) => setEv({ ...ev, name: e.target.value })} placeholder={t('e.g. Oil & gas conference', 'ex. Conférence pétrolière')} /></Field>
            <Field label={t('Impact (pts)', 'Impact (pts)')}><Input type="number" min={1} max={40} value={ev.lift} onChange={(e) => setEv({ ...ev, lift: +e.target.value })} /></Field>
            <Button type="submit" disabled={!ev.name.trim() || busy}>{t('Add', 'Ajouter')}</Button>
          </form>
        )}
      </div>
    </Card>
  );
}

function StaffingCard({ staffing, totalRooms, risk }: { staffing: StaffDay[]; totalRooms: number; risk: RiskDay[] }) {
  const { t, lang } = useLanguage();
  return (
    <Card>
      <CardHeader icon={<Users />} title={t('Staffing suggestions · next 7 days', 'Personnel suggéré · 7 jours')} />
      <div className="overflow-x-auto p-3">
        <table className="w-full min-w-[420px] text-[13px]">
          <thead><tr><th className={th}>{t('Day', 'Jour')}</th><th className={cn(th, 'text-right')}>{t('Rooms', 'Chambres')}</th><th className={cn(th, 'text-right')}>Housekeeping</th><th className={cn(th, 'text-right')}>{t('Front desk', 'Accueil')}</th><th className={cn(th, 'text-right')}>{t('Kitchen', 'Cuisine')}</th></tr></thead>
          <tbody>
            {staffing.map((s) => (
              <tr key={+s.date} className="border-t">
                <td className={cn(td, 'text-foreground')}>{fmtDate(s.date, lang, 'EEE d')}</td>
                <td className={cn(td, 'text-right tabular')}>{s.rooms}/{totalRooms}</td>
                <td className={cn(td, 'text-right font-semibold tabular', s.hk > 2 && 'text-warn')}>{s.hk}</td>
                <td className={cn(td, 'text-right tabular')}>{s.fd}</td>
                <td className={cn(td, 'text-right tabular')}>{s.kitchen}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      {risk.length > 0 && (
        <div className="m-4 mt-0 space-y-1.5 rounded-xl border border-bad/25 bg-bad-soft p-3 text-xs">
          <p className="flex items-center gap-1.5 font-bold text-bad"><AlertTriangle className="size-3.5" /> {t('Overbooking risk', 'Risque de surréservation')}</p>
          {risk.slice(0, 4).map((d) => (
            <p key={+d.date} className="text-foreground">
              {fmtDate(d.date, lang, 'EEE d MMM')}: {d.types.join(', ')}{d.overbooked ? t(' (already overbooked)', ' (déjà en surréservation)') : ''} — {t('stop OTA sales, keep waitlist open', 'fermer les ventes OTA, garder la liste d’attente')}
            </p>
          ))}
        </div>
      )}
    </Card>
  );
}

function AccuracyCard({ history, weeks, subtitle, bar }: { history: { label: string; actual: number; predicted: number }[]; weeks: { wk: string; acc?: number }[]; subtitle: string; bar: (acc: number) => number }) {
  const { t } = useLanguage();
  return (
    <Card>
      <CardHeader icon={<TrendingUp />} title={t('Forecast vs actual', 'Prévision vs réel')} subtitle={subtitle} />
      <div className="flex gap-4 px-5 pt-3 text-[11px] font-semibold text-muted">
        <span className="flex items-center gap-1.5"><span className="h-0.5 w-4 rounded bg-[var(--series-1)]" /> {t('Actual', 'Réel')}</span>
        <span className="flex items-center gap-1.5"><span className="h-0.5 w-4 border-t-2 border-dashed border-[var(--series-2)]" /> {t('Predicted', 'Prévu')}</span>
      </div>
      <div className="h-[180px] px-2 pt-2">
        {history.length ? (
          <ResponsiveContainer>
            <LineChart data={history} margin={{ top: 8, right: 12, left: -20, bottom: 0 }}>
              <CartesianGrid vertical={false} stroke="var(--chart-grid)" />
              <XAxis dataKey="label" tickLine={false} axisLine={false} tick={{ fontSize: 10, fill: 'var(--muted-foreground)' }} interval={2} />
              <YAxis domain={[0, 100]} tickLine={false} axisLine={false} tick={{ fontSize: 10, fill: 'var(--muted-foreground)' }} tickFormatter={(v) => `${v}%`} />
              <Tooltip contentStyle={{ background: 'var(--surface)', border: '1px solid var(--border)', borderRadius: 12, fontSize: 12 }} />
              <Line dataKey="actual" name={t('Actual', 'Réel')} stroke="var(--series-1)" strokeWidth={2} dot={false} />
              <Line dataKey="predicted" name={t('Predicted', 'Prévu')} stroke="var(--series-2)" strokeWidth={2} strokeDasharray="5 4" dot={false} />
            </LineChart>
          </ResponsiveContainer>
        ) : (
          <p className="grid h-full place-items-center text-sm text-muted">{t('Not enough history yet.', 'Pas encore assez d’historique.')}</p>
        )}
      </div>
      <div className="grid grid-cols-8 gap-1 px-5 pb-5 pt-2">
        {weeks.map((a) => (
          <div key={a.wk} className="text-center">
            <div className="mx-auto flex h-14 w-full items-end overflow-hidden rounded-md bg-surface-2"><div className="w-full rounded-md bg-[var(--series-1)]" style={{ height: `${a.acc === undefined ? 0 : bar(a.acc)}%` }} /></div>
            <p className="mt-1 text-[10px] font-bold text-foreground tabular">{a.acc === undefined ? '—' : `${a.acc}%`}</p>
            <p className="text-[9px] text-muted">{a.wk}</p>
          </div>
        ))}
      </div>
    </Card>
  );
}

export default function ForecastingPage() {
  return apiMode ? <LiveForecasting /> : <DemoForecasting />;
}

// ── API mode: the forecast from the server ───────────────────────────────────

function LiveForecasting() {
  const { t, lang } = useLanguage();
  const { session } = useSession();
  const store = useStore();
  const fail = useApiError();
  const f: Forecast | null = store.forecast;
  const canEdit = session?.permissions?.forecasting === 'edit';
  const [refreshing, setRefreshing] = useState(false);

  const types = (f ? (Object.keys(f.prices) as RoomType[]) : []).filter((tp) => f?.days[0]?.types[tp]);
  const count: Partial<Record<RoomType, number>> = Object.fromEntries(types.map((tp) => [tp, f?.days[0]?.types[tp]?.capacity ?? 0]));
  const demand: DemandDay[] = (f?.days ?? []).slice(0, HEAT_DAYS).map((d) => ({
    date: d.date,
    occ: d.total.occupancy,
    byType: Object.fromEntries(types.map((tp) => [tp, Math.round(d.types[tp]?.occupancy ?? 0)])),
    marker: !!d.holiday || d.eventPoints > 0,
  }));
  const recs: Rec[] = (f?.recommendations ?? []).map((r) => ({
    key: `${format(r.date, 'yyyy-MM-dd')}-${r.roomType}`,
    date: r.date,
    tp: r.roomType,
    v: Math.round(r.occupancy),
    change: r.change,
    suggested: r.suggested,
    decision: r.decision === 'accepted' ? 'yes' : r.decision === 'dismissed' ? 'no' : undefined,
    decidedBy: r.decidedBy,
  }));
  const end = addDays(today(), HEAT_DAYS);
  const events: EventRow[] = [
    ...(f?.events ?? []).filter((e) => e.start < end).map((e) => ({
      key: e.id,
      date: e.start,
      end: e.end,
      name: e.name,
      badge: `+${e.points} pts`,
      remove: canEdit ? () => void store.dispatch({ type: 'forecast-event-delete', id: e.id }).then((ok) => ok && toast.success(t('Event removed — forecast updated', 'Événement supprimé — prévision mise à jour'))) : undefined,
    })),
    ...(f?.holidays ?? []).filter((h) => h.date < end).map((h) => ({ key: `h-${+h.date}`, date: h.date, name: t(h.en, h.fr), badge: t('Public holiday', 'Jour férié') })),
  ].sort((a, b) => +a.date - +b.date);

  const refresh = async () => {
    setRefreshing(true);
    const ok = await store.dispatch({ type: 'forecast-refresh' });
    setRefreshing(false);
    if (ok) toast.success(t('Forecast updated', 'Prévision mise à jour'));
  };
  const download = (fmt: 'pdf' | 'xlsx') =>
    exportReport('forecast', { from: today(), to: addDays(today(), HEAT_DAYS - 1) }, fmt, lang).catch(fail);

  const subtitle = f?.asOf
    ? `${t('Seasonality + pickup', 'Saisonnalité + rythme de réservation')} · ${t('learnt from', 'appris sur')} ${f.historyDays ?? 0} ${t('days of history', 'jours d’historique')} · ${t('as of', 'au')} ${hotelTime(f.asOf, lang)}`
    : t('Seasonality + pickup, learnt from the hotel’s bookings', 'Saisonnalité + rythme de réservation, appris sur les réservations de l’hôtel');

  return (
    <AppShell
      title={t('AI occupancy forecasting', 'Prévisions d’occupation IA')}
      subtitle={subtitle}
      actions={
        <div className="flex gap-2">
          {canEdit && <Button variant="outline" size="sm" onClick={refresh} disabled={refreshing}><RefreshCw className={cn(refreshing && 'animate-spin')} /> {t('Refresh', 'Actualiser')}</Button>}
          <Button variant="outline" size="sm" onClick={() => download('pdf')} disabled={!f?.asOf}><Download /> PDF</Button>
          <Button variant="outline" size="sm" onClick={() => download('xlsx')} disabled={!f?.asOf}><FileSpreadsheet /> Excel</Button>
        </div>
      }
    >
      {f?.stale && (
        <div className="mb-5 flex items-start gap-2 rounded-xl border border-warn/30 bg-warn-soft px-4 py-3 text-sm text-foreground">
          <AlertTriangle className="mt-0.5 size-4 shrink-0 text-warn" />
          <p>
            {!f.asOf
              ? t('No forecast yet: the forecasting service has not run. It runs every night at 02:00, or now with Refresh.', 'Pas encore de prévision : le service de prévision n’a pas tourné. Il tourne chaque nuit à 02:00, ou tout de suite avec Actualiser.')
              : f.lastAttemptFailed && f.lastAttempt
                ? t(`The forecasting service couldn’t be reached (${hotelTime(f.lastAttempt, lang)}). This is the forecast from ${hotelTime(f.asOf, lang)}.`, `Le service de prévision était injoignable (${hotelTime(f.lastAttempt, lang)}). Voici la prévision du ${hotelTime(f.asOf, lang)}.`)
                : t(`This forecast is from ${hotelTime(f.asOf, lang)}. A new one is made every night at 02:00.`, `Cette prévision date du ${hotelTime(f.asOf, lang)}. Une nouvelle est faite chaque nuit à 02:00.`)}
          </p>
        </div>
      )}
      <Stats demand={demand} totalRooms={f?.days[0]?.total.capacity ?? 0} accuracy={f?.accuracy} mape={f?.mape} riskDays={f?.risks.length ?? 0} />

      <div className="space-y-5">
        <ForecastWhatIf />
        {demand.length > 0 && <HeatMap demand={demand} types={types} count={count} />}

        <div className="grid gap-5 xl:grid-cols-2">
          <PriceCard
            recs={recs}
            scroll
            subtitle={t('Next 14 nights, from the forecast per room type — suggestions only, prices don’t change', '14 prochaines nuits, selon la prévision par type — suggestions seulement, les prix ne changent pas')}
            accepted={t('Accepted · price unchanged', 'Acceptée · prix inchangé')}
            onDecide={canEdit ? (r, d) => void store.dispatch({ type: 'price-decision', date: r.date, roomType: r.tp, change: r.change, decision: d === 'yes' ? 'accepted' : 'dismissed' })
              .then((ok) => ok && toast.success(d === 'yes' ? t('Accepted — room prices are not changed', 'Acceptée — les tarifs ne changent pas') : t('Suggestion dismissed', 'Suggestion ignorée'))) : undefined}
          />
          <EventsCard
            rows={events}
            withEnd
            lastDay={addDays(today(), 89)}
            onAdd={canEdit ? async (e) => {
              const ok = await store.dispatch({ type: 'forecast-event-add', name: e.name, start: new Date(e.date + 'T00:00'), end: new Date(e.end + 'T00:00'), points: e.lift });
              if (ok) toast.success(t('Event added — forecast updated', 'Événement ajouté — prévision mise à jour'));
              return ok;
            } : undefined}
          />
        </div>

        <div className="grid gap-5 xl:grid-cols-2">
          <StaffingCard
            staffing={(f?.staffing ?? []).map((s) => ({ date: s.date, rooms: s.rooms, hk: s.housekeepers, fd: s.frontDesk, kitchen: s.kitchen }))}
            totalRooms={f?.days[0]?.total.capacity ?? 0}
            risk={(f?.risks ?? []).map((r) => ({ date: r.date, types: r.roomTypes, overbooked: r.overbooked }))}
          />
          <AccuracyCard
            subtitle={t('Last 14 nights forecast 7 days ahead, and accuracy week by week', '14 dernières nuits prévues 7 jours avant, et précision semaine par semaine')}
            history={(f?.recent ?? []).map((r) => ({ label: fmtDate(r.date, lang, 'EEE d'), actual: Math.round(r.actual), predicted: Math.round(r.predicted) }))}
            weeks={(f?.weeks ?? []).map((w) => ({ wk: fmtDate(w.start, lang, 'd MMM'), acc: w.mape === undefined ? undefined : +(100 - w.mape).toFixed(1) }))}
            bar={(acc) => Math.max(4, Math.min(100, (acc - 50) * 2))}
          />
        </div>
      </div>
    </AppShell>
  );
}

// ── Demo mode: scripted data, events and decisions kept in the page ──────────

function useDemand(extra: LocalEvent[]) {
  return useMemo(() => {
    const base = baselineForecast(HEAT_DAYS).filter((d) => d.date >= today());
    return base.map((d) => {
      const key = format(d.date, 'yyyy-MM-dd');
      const add = extra.filter((e) => e.date === key).reduce((s, e) => s + e.lift, 0);
      const occ = Math.min(100, d.base + add);
      const wk = isWeekend(d.date) || d.date.getDay() === 5;
      const byType = Object.fromEntries(TYPES.map((tp) => [tp, Math.min(100, Math.round(occ * (wk ? TYPE_BIAS[tp].weekend : TYPE_BIAS[tp].weekday)))])) as Record<RoomType, number>;
      return { date: d.date, occ, byType, event: d.event, local: extra.filter((e) => e.date === key) };
    });
  }, [extra]);
}

function DemoForecasting() {
  const { t, lang } = useLanguage();
  const store = useStore();
  const [events, setEvents] = useState<LocalEvent[]>([]);
  const [accepted, setAccepted] = useState<Record<string, 'yes' | 'no'>>({});
  const raw = useDemand(events);
  const demand: DemandDay[] = raw.map((d) => ({ date: d.date, occ: d.occ, byType: d.byType, marker: !!d.event || d.local.length > 0 }));

  const recs: Rec[] = raw.slice(0, 14).flatMap((d) =>
    TYPES.filter((tp) => tp !== 'Standard' || d.byType[tp] > 80).map((tp) => {
      const v = d.byType[tp];
      const change = v >= 92 ? 15 : v >= 82 ? 10 : v <= 40 ? -15 : v <= 50 ? -10 : 0;
      const key = `${format(d.date, 'yyyy-MM-dd')}-${tp}`;
      return { key, date: d.date, tp, v, change, suggested: PRICE[tp] * (1 + change / 100), decision: accepted[key] };
    }),
  ).filter((r) => r.change !== 0).slice(0, 10);

  const risk: RiskDay[] = raw.filter((d) => TYPES.some((tp) => d.byType[tp] >= 95)).map((d) => ({ date: d.date, types: TYPES.filter((tp) => d.byType[tp] >= 95) }));
  const staffing: StaffDay[] = raw.slice(0, 7).map((d) => {
    const rooms = Math.round((d.occ / 100) * seedRooms.length);
    return { date: d.date, rooms, hk: Math.max(2, Math.ceil(rooms / 5)), fd: rooms > 9 ? 3 : 2, kitchen: Math.max(2, Math.ceil(rooms / 4)) };
  });

  // Forecast vs actual: last 8 weeks
  const weeks = Array.from({ length: 8 }, (_, i) => {
    const mape = [7.9, 7.1, 6.8, 6.2, 6.5, 5.9, 5.4, MODEL_INFO.mape][i];
    return { wk: fmtDate(addDays(today(), -7 * (7 - i)), lang, 'd MMM'), acc: +(100 - mape).toFixed(1) };
  });
  const history = baselineForecast(0).filter((d) => d.actual !== undefined).map((d) => ({ label: fmtDate(d.date, lang, 'EEE d'), actual: Math.round(d.actual!), predicted: Math.round(d.base) }));

  const rows: EventRow[] = [
    ...forecastEvents.filter((e) => e.date >= today()).map((e) => ({ key: `b-${e.en}`, date: e.date, name: t(e.en, e.fr), badge: `+${e.lift} pts` })),
    ...events.map((e, i) => ({ key: `l-${i}`, date: new Date(e.date + 'T00:00'), name: e.name, badge: `+${e.lift} pts`, remove: () => setEvents(events.filter((x) => x !== e)) })),
  ].sort((a, b) => +a.date - +b.date);

  const exportCsv = () => {
    downloadCsv(`forecast-${fmtDate(today(), 'en', 'yyyy-MM-dd')}.csv`, [
      ['Date', 'Occupancy %', ...TYPES.map((tp) => `${tp} %`), 'Event'],
      ...raw.map((d) => [format(d.date, 'yyyy-MM-dd'), d.occ.toFixed(0), ...TYPES.map((tp) => d.byType[tp]), [d.event?.en, ...d.local.map((e) => e.name)].filter(Boolean).join('; ')]),
    ]);
    toast.success(t('Forecast exported', 'Prévision exportée'));
  };

  return (
    <AppShell
      title={t('AI occupancy forecasting', 'Prévisions d’occupation IA')}
      subtitle={`${MODEL_INFO.name} · ${t('trained on', 'entraîné sur')} ${MODEL_INFO.trainedOn} ${t('days of history', 'jours d’historique')}`}
      actions={<Button variant="outline" size="sm" onClick={exportCsv}><Download /> CSV</Button>}
    >
      <Stats demand={demand} totalRooms={seedRooms.length} accuracy={MODEL_INFO.accuracy} mape={MODEL_INFO.mape} riskDays={risk.length} />

      <div className="space-y-5">
        <ForecastWhatIf />
        <HeatMap demand={demand} types={TYPES} count={COUNT} />

        <div className="grid gap-5 xl:grid-cols-2">
          <PriceCard
            recs={recs}
            subtitle={t('Based on predicted demand per room type', 'Selon la demande prévue par type')}
            accepted={t('Applied', 'Appliqué')}
            onDecide={(r, d) => {
              setAccepted({ ...accepted, [r.key]: d });
              if (d === 'yes') {
                store.dispatch({ type: 'audit', cat: 'settings', en: `Rate ${r.tp} ${format(r.date, 'yyyy-MM-dd')} ${r.change > 0 ? '+' : ''}${r.change}% (AI)`, fr: `Tarif ${r.tp} ${format(r.date, 'yyyy-MM-dd')} ${r.change > 0 ? '+' : ''}${r.change} % (IA)` });
                toast.success(t('Rate updated', 'Tarif mis à jour'));
              }
            }}
          />
          <EventsCard
            rows={rows}
            lastDay={addDays(today(), HEAT_DAYS - 1)}
            onAdd={async (e) => {
              setEvents([...events, { date: e.date, name: e.name, lift: e.lift }]);
              toast.success(t('Event added — forecast updated', 'Événement ajouté — prévision mise à jour'));
              return true;
            }}
          />
        </div>

        <div className="grid gap-5 xl:grid-cols-2">
          <StaffingCard staffing={staffing} totalRooms={seedRooms.length} risk={risk} />
          <AccuracyCard
            subtitle={t('Last 14 days, and weekly accuracy trend', '14 derniers jours et tendance hebdomadaire')}
            history={history}
            weeks={weeks}
            bar={(acc) => (acc - 85) * 6.6}
          />
        </div>
      </div>
    </AppShell>
  );
}
