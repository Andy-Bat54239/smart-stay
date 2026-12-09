import { useEffect, useMemo, useRef, useState } from 'react';
import { addDays, subMonths, subWeeks, subYears } from 'date-fns';
import { Area, AreaChart, Bar, BarChart, CartesianGrid, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import { BarChart3, CalendarClock, Download, FileText, Globe2, LayoutGrid, Moon, Plus, Printer, Sparkles, Trash2, Wand2 } from 'lucide-react';
import { apiMode } from '@/api/mode';
import { change, exportReport, hotelTime, nationalityLabel, presetPeriod, useBreakdown, useRecipients, useReportData, type Dim, type Period, type Preset } from '@/api/reports';
import { useApiError } from '@/api/errors';
import { isoDay } from '@/api/mappers';
import type { KpiReportDto, MixDto, RevenuePointDto } from '@/api/types';
import { useSession } from '@/context/SessionContext';
import { toast } from 'sonner';
import { AppShell } from '@/components/layout/AppShell';
import { Kpi } from '@/components/dashboard/widgets';
import { Button } from '@/components/ui/button';
import { Card, CardHeader } from '@/components/ui/card';
import { Badge } from '@/components/ui/badge';
import { Segmented } from '@/components/ui/misc';
import { Chip, Field, Input, Select, Switch, td, th } from '@/components/ui/form';
import { useLanguage } from '@/context/LanguageContext';
import { useStore } from '@/data/store';
import { channelMix, MODEL_INFO, revenueByMonth, seedRooms } from '@/data/seed';
import { LOS_DIST, NATIONALITY_MIX, type ReportFrequency, type ScheduledReport, type ScheduleInput } from '@/data/seed2';
import { cn, compact, downloadCsv, fcfa, fmtDate, today } from '@/lib/utils';
import { Activity, BedDouble, Coins, Percent } from 'lucide-react';

const COST_RATIO = 0.58; // operating costs as share of revenue (demo assumption)
const ROOMS = seedRooms.length;

function rng(seed: number) {
  return () => ((seed = (seed * 9301 + 49297) % 233280) / 233280);
}

type Grain = 'day' | 'week' | 'month' | 'year';
function series(grain: Grain, lang: 'en' | 'fr') {
  const r = rng(grain.length * 13 + 5);
  if (grain === 'month') return revenueByMonth.map((m) => ({ label: fmtDate(m.month, lang, 'MMM'), rooms: m.rooms, services: m.services }));
  const n = grain === 'day' ? 30 : grain === 'week' ? 12 : 4;
  return Array.from({ length: n }, (_, i) => {
    const d = grain === 'day' ? addDays(today(), -(n - 1 - i)) : grain === 'week' ? subWeeks(today(), n - 1 - i) : subYears(today(), n - 1 - i);
    const scale = grain === 'day' ? 420_000 : grain === 'week' ? 2_900_000 : 120_000_000 + i * 18_000_000;
    const wk = grain === 'day' && (d.getDay() === 5 || d.getDay() === 6) ? 1.6 : 1;
    const rooms = Math.round(scale * (0.75 + r() * 0.5) * wk);
    return { label: grain === 'year' ? fmtDate(d, lang, 'yyyy') : fmtDate(d, lang, grain === 'day' ? 'd MMM' : "'W'w"), rooms, services: Math.round(rooms * (0.18 + r() * 0.08)) };
  });
}

/** What the page shows: the demo's numbers, or (API mode) the server's for the chosen period. */
interface View {
  kpis?: { occ: number; adr: number; revpar: number; goppar: number; dOcc?: number; dAdr?: number; dRevpar?: number; dGoppar?: number; costRatio: number };
  revenue: { label: string; rooms: number; services: number }[];
  /** share and commission in percent */
  channels: { key: string; share: number; commission: number; revenue?: number }[];
  nationalities: { key: string; label: string; share: number }[];
  los: { nights: string; share: number }[];
  avgNights: number;
}

function demoView(grain: Grain, lang: 'en' | 'fr'): View {
  const m = revenueByMonth[revenueByMonth.length - 1];
  const p = revenueByMonth[revenueByMonth.length - 2];
  const rev = m.rooms + m.services;
  const days = 30;
  const occ = 63.4;
  const soldNights = Math.round((occ / 100) * ROOMS * days);
  const growth = ((rev - p.rooms - p.services) / (p.rooms + p.services)) * 100;
  return {
    kpis: { occ, adr: m.rooms / soldNights, revpar: m.rooms / (ROOMS * days), goppar: (rev * (1 - COST_RATIO)) / (ROOMS * days), dOcc: 3.1, dGoppar: growth, costRatio: COST_RATIO },
    revenue: series(grain, lang),
    channels: channelMix.map((c) => ({ key: c.channel, share: c.share, commission: c.channel === 'ota' ? 15 : 0 })),
    nationalities: NATIONALITY_MIX.map((n) => ({ key: n.en, label: lang === 'en' ? n.en : n.fr, share: n.share })),
    los: LOS_DIST,
    avgNights: 2.6,
  };
}

function liveView(data: { kpis?: KpiReportDto; mix?: MixDto; revenue?: RevenuePointDto[] }, grain: Grain, lang: 'en' | 'fr'): View {
  const { kpis, mix, revenue } = data;
  const c = kpis?.current;
  const p = kpis?.previous;
  const label = (start: string) => {
    const d = new Date(`${start}T00:00:00`);
    return fmtDate(d, lang, grain === 'day' ? 'd MMM' : grain === 'week' ? "'W'I" : grain === 'month' ? 'MMM yy' : 'yyyy');
  };
  return {
    kpis: c && p ? {
      occ: c.occupancy, adr: c.adr, revpar: c.revpar, goppar: c.goppar,
      dOcc: change(c.occupancy, p.occupancy), dAdr: change(c.adr, p.adr), dRevpar: change(c.revpar, p.revpar), dGoppar: change(c.goppar, p.goppar),
      costRatio: kpis.costRatio,
    } : undefined,
    revenue: (revenue ?? []).map((x) => ({ label: label(x.start), rooms: x.rooms, services: x.services })),
    channels: (mix?.channels ?? []).map((x) => ({ key: x.key, share: x.share, commission: Math.round((x.commission ?? 0) * 100), revenue: x.revenue })),
    nationalities: (mix?.nationalities ?? []).map((x) => ({ key: x.key, label: nationalityLabel(x.key, lang), share: x.share })),
    los: (mix?.lengthOfStay ?? []).map((x) => ({ nights: x.key, share: x.share })),
    avgNights: mix?.averageNights ?? 0,
  };
}

const CH_LABEL: Record<string, { en: string; fr: string }> = { direct: { en: 'Direct (web & app)', fr: 'Direct (site & app)' }, phone: { en: 'Phone / WhatsApp', fr: 'Téléphone / WhatsApp' }, ota: { en: 'OTA', fr: 'OTA' }, 'walk-in': { en: 'Walk-in', fr: 'Sans réservation' } };

const WIDGETS = ['revenue', 'channels', 'nationality', 'los', 'accuracy'] as const;
type Widget = (typeof WIDGETS)[number];
const WIDGET_LABEL: Record<Widget, { en: string; fr: string }> = {
  revenue: { en: 'Revenue trend', fr: 'Tendance du CA' },
  channels: { en: 'Channels', fr: 'Canaux' },
  nationality: { en: 'Nationalities', fr: 'Nationalités' },
  los: { en: 'Length of stay', fr: 'Durée de séjour' },
  accuracy: { en: 'Forecast accuracy', fr: 'Précision prévision' },
};

function useWidgets() {
  const [on, setOn] = useState<Widget[]>(() => {
    try {
      const v = JSON.parse(localStorage.getItem('smartstay_bi_widgets') ?? 'null');
      return Array.isArray(v) ? v : [...WIDGETS];
    } catch {
      return [...WIDGETS];
    }
  });
  const toggle = (w: Widget) => {
    const next = on.includes(w) ? on.filter((x) => x !== w) : [...on, w];
    setOn(next);
    try {
      localStorage.setItem('smartstay_bi_widgets', JSON.stringify(next));
    } catch {}
  };
  return [on, toggle] as const;
}

const tip = { background: 'var(--surface)', border: '1px solid var(--border)', borderRadius: 12, fontSize: 12 };

/** API mode: written only from the period's figures (no forecast or stock claims). */
function liveSummary(lang: 'en' | 'fr', k: KpiReportDto, mix: MixDto, period: Period, unassigned: number) {
  const c = k.current;
  const g = change(c.revenue, k.previous.revenue);
  const svc = c.revenue ? Math.round((c.servicesRevenue / c.revenue) * 100) : 0;
  const top = [...mix.channels].sort((a, b) => b.bookings - a.bookings)[0];
  const ota = mix.channels.find((x) => x.key === 'ota');
  const span = `${fmtDate(period.from, lang, 'd MMM')} – ${fmtDate(period.to, lang, 'd MMM yyyy')}`;
  const n1 = (x: number) => (lang === 'fr' ? x.toFixed(1).replace('.', ',') : x.toFixed(1));
  const topName = top ? (lang === 'en' ? CH_LABEL[top.key]?.en : CH_LABEL[top.key]?.fr) ?? top.key : '—';
  if (lang === 'en') {
    return `Executive summary — ${span}\n\nRevenue stands at ${fcfa(c.revenue)} before tax${g === undefined ? '' : `, ${g >= 0 ? 'up' : 'down'} ${n1(Math.abs(g))}% on the previous ${c.days} days`}; services and F&B contribute ${svc}%. Occupancy is ${n1(c.occupancy)}% (${c.nightsSold} room-nights sold), with an ADR of ${fcfa(c.adr)} and a RevPAR of ${fcfa(c.revpar)}.\n\n${topName} is the strongest channel (${top ? n1(top.share) : 0}% of ${mix.bookings} arrivals)${ota && ota.bookings ? `; OTAs bring ${n1(ota.share)}% at ${Math.round((ota.commission ?? 0) * 100)}% commission, about ${fcfa(Math.round(ota.revenue * (ota.commission ?? 0)))} this period` : ''}. Guests stay ${n1(mix.averageNights)} nights on average.\n\nWatch points: ${unassigned} upcoming booking(s) still need a room. GOPPAR (${fcfa(c.goppar)}) assumes operating costs of ${Math.round(k.costRatio * 100)}% of revenue, still to confirm.`;
  }
  return `Synthèse — ${span}\n\nLe chiffre d’affaires atteint ${fcfa(c.revenue)} HT${g === undefined ? '' : `, ${g >= 0 ? 'en hausse' : 'en baisse'} de ${n1(Math.abs(g))} % sur les ${c.days} jours précédents`} ; services et restauration représentent ${svc} %. Le taux d’occupation est de ${n1(c.occupancy)} % (${c.nightsSold} nuitées vendues), avec un prix moyen de ${fcfa(c.adr)} et un RevPAR de ${fcfa(c.revpar)}.\n\n${topName} est le premier canal (${top ? n1(top.share) : 0} % des ${mix.bookings} arrivées)${ota && ota.bookings ? ` ; les OTA apportent ${n1(ota.share)} % avec ${Math.round((ota.commission ?? 0) * 100)} % de commission, soit environ ${fcfa(Math.round(ota.revenue * (ota.commission ?? 0)))} sur la période` : ''}. Les clients restent ${n1(mix.averageNights)} nuits en moyenne.\n\nPoints de vigilance : ${unassigned} réservation(s) à venir sans chambre. Le GOPPAR (${fcfa(c.goppar)}) suppose des coûts d’exploitation de ${Math.round(k.costRatio * 100)} % du CA, à confirmer.`;
}

function ExecSummary({ live }: { live?: { kpis?: KpiReportDto; mix?: MixDto; period: Period } }) {
  const { t, lang } = useLanguage();
  const store = useStore();
  const [text, setText] = useState('');
  const [busy, setBusy] = useState(false);
  const timer = useRef<number>(0);
  useEffect(() => () => clearTimeout(timer.current), []);
  const generate = () => {
    if (apiMode) {
      if (!live?.kpis || !live.mix) return;
      const unassigned = store.reservations.filter((r) => !r.roomId && (r.status === 'pending' || r.status === 'confirmed')).length;
      reveal(liveSummary(lang, live.kpis, live.mix, live.period, unassigned));
      return;
    }
    const m = revenueByMonth[revenueByMonth.length - 1];
    const p = revenueByMonth[revenueByMonth.length - 2];
    const rev = m.rooms + m.services;
    const g = ((rev - p.rooms - p.services) / (p.rooms + p.services)) * 100;
    const unassigned = store.reservations.filter((r) => !r.roomId && r.status !== 'cancelled').length;
    const top = [...channelMix].sort((a, b) => b.share - a.share)[0];
    const full = lang === 'en'
      ? `Executive summary — ${fmtDate(today(), 'en', 'MMMM yyyy')}\n\nRevenue this month stands at ${fcfa(rev)}, ${g >= 0 ? 'up' : 'down'} ${Math.abs(g).toFixed(1)}% on last month; services and F&B contribute ${Math.round((m.services / rev) * 100)}%. Direct bookings remain the strongest channel (${top.share}%), keeping commission costs low.\n\nThe forecast model is running at ${MODEL_INFO.accuracy}% accuracy. Weekends and the upcoming end-of-year holidays drive peaks; VIP rooms are the first to sell out, so a +10% weekend VIP rate is recommended.\n\nWatch points: ${unassigned} booking(s) still need a room, towel and soap-kit stock is below 40%, and one staff account was suspended after failed logins.\n\nRecommended actions: approve the AI weekend pricing, launch a TikTok/WhatsApp promotion for weekdays to lift Solo occupancy, and reorder linen before Friday.`
      : `Synthèse — ${fmtDate(today(), 'fr', 'MMMM yyyy')}\n\nLe chiffre d’affaires du mois atteint ${fcfa(rev)}, ${g >= 0 ? 'en hausse' : 'en baisse'} de ${Math.abs(g).toFixed(1).replace('.', ',')} % sur le mois précédent ; services et restauration représentent ${Math.round((m.services / rev) * 100)} %. Les réservations directes restent le premier canal (${top.share} %), ce qui limite les commissions.\n\nLe modèle de prévision affiche ${MODEL_INFO.accuracy.toString().replace('.', ',')} % de précision. Les week-ends et les fêtes de fin d’année créent les pics ; les chambres VIP partent en premier, d’où une hausse recommandée de 10 % le week-end.\n\nPoints de vigilance : ${unassigned} réservation(s) sans chambre, stock de serviettes et de kits sous 40 %, et un compte du personnel suspendu après des échecs de connexion.\n\nActions recommandées : valider la tarification IA du week-end, lancer une promotion TikTok/WhatsApp en semaine pour les chambres Solo, et commander du linge avant vendredi.`;
    reveal(full);
  };
  const reveal = (full: string) => {
    setBusy(true);
    setText('');
    let i = 0;
    const step = () => {
      i += 6;
      setText(full.slice(0, i));
      if (i < full.length) timer.current = window.setTimeout(step, 12);
      else setBusy(false);
    };
    timer.current = window.setTimeout(step, 500);
  };
  return (
    <Card className="print-area">
      <CardHeader
        icon={<Sparkles />}
        title={t('AI executive summary', 'Synthèse IA')}
        subtitle={apiMode ? t('Written from the figures of the chosen period', 'Rédigée à partir des chiffres de la période choisie') : t('Written from this month’s live data', 'Rédigée à partir des données du mois')}
        action={
          <div className="no-print flex gap-2">
            {text && !busy && <Button size="sm" variant="ghost" onClick={() => window.print()}><Printer /> PDF</Button>}
            <Button size="sm" variant="ai" onClick={generate} disabled={busy || (apiMode && !live?.kpis)}><Wand2 /> {text ? t('Regenerate', 'Régénérer') : t('Generate', 'Générer')}</Button>
          </div>
        }
      />
      <div className="p-5">
        {text ? (
          <div className="whitespace-pre-line rounded-2xl border bg-surface-2 p-5 text-[13px] leading-relaxed text-foreground">
            {text}
            {busy && <span className="ml-0.5 inline-block h-3.5 w-1.5 animate-pulse rounded-sm bg-ai align-middle" />}
          </div>
        ) : (
          <p className="rounded-2xl border border-dashed p-8 text-center text-sm text-muted">{t('One click turns the dashboards below into a board-ready summary.', 'Un clic transforme les tableaux ci-dessous en synthèse prête pour la direction.')}</p>
        )}
      </div>
    </Card>
  );
}

function ReportBuilder({ period }: { period: Period }) {
  const { t, lang } = useLanguage();
  const store = useStore();
  const fail = useApiError();
  const [dim, setDim] = useState<Dim>('month');
  const live = useBreakdown(period, dim);
  const [metrics, setMetrics] = useState<string[]>(['revenue', 'nights']);
  const M = [
    { id: 'revenue', en: 'Revenue (FCFA)', fr: 'CA (FCFA)' },
    { id: 'nights', en: 'Room-nights', fr: 'Nuitées' },
    { id: 'bookings', en: 'Bookings', fr: 'Réservations' },
    { id: 'adr', en: 'ADR', fr: 'Prix moyen' },
  ];
  const rows = useMemo(() => {
    if (apiMode) {
      return (live.data ?? []).map((x) => ({
        k: dim === 'month' ? fmtDate(new Date(`${x.key}-01T00:00:00`), lang, 'MMM yyyy')
          : dim === 'channel' ? t(CH_LABEL[x.key]?.en ?? x.key, CH_LABEL[x.key]?.fr ?? x.key)
          : dim === 'nationality' ? nationalityLabel(x.key, lang)
          : x.key,
        revenue: x.revenue, nights: x.nights, bookings: x.bookings, adr: x.adr,
      }));
    }
    const r = rng(dim.length * 7);
    const keys =
      dim === 'month' ? revenueByMonth.map((m) => fmtDate(m.month, lang, 'MMM yyyy'))
      : dim === 'channel' ? channelMix.map((c) => c.channel)
      : dim === 'type' ? ['Solo', 'Duo', 'VIP', 'Standard']
      : NATIONALITY_MIX.map((n) => (lang === 'en' ? n.en : n.fr));
    return keys.map((k, i) => {
      const nights = Math.round(40 + r() * 120 + (dim === 'month' ? i * 6 : 0));
      const adr = Math.round(55000 + r() * 35000);
      return { k, revenue: nights * adr, nights, bookings: Math.round(nights / 2.3), adr };
    });
  }, [dim, lang, live.data, t]);
  const serverExport = (format: 'pdf' | 'xlsx') =>
    exportReport('custom', period, format, lang, { dim, metrics }).catch(fail);
  const exportIt = () => {
    downloadCsv(`report-${dim}-${fmtDate(today(), 'en', 'yyyy-MM-dd')}.csv`, [[dim, ...metrics], ...rows.map((r) => [r.k, ...metrics.map((m) => r[m as 'revenue'])])]);
    store.dispatch({ type: 'audit', cat: 'settings', en: `Exported custom report (${dim})`, fr: `Rapport personnalisé exporté (${dim})` });
    toast.success(t('Report exported (opens in Excel)', 'Rapport exporté (ouvrable dans Excel)'));
  };
  return (
    <Card className="print-area">
      <CardHeader icon={<LayoutGrid />} title={t('Custom report builder', 'Générateur de rapports')} subtitle={t('Pick a breakdown and metrics — preview updates live', 'Choisissez un axe et des mesures — aperçu en direct')} action={apiMode
        ? <div className="no-print flex gap-2"><Button size="sm" variant="ghost" onClick={() => serverExport('pdf')} disabled={!metrics.length}><Printer /> PDF</Button><Button size="sm" variant="outline" onClick={() => serverExport('xlsx')} disabled={!metrics.length}><Download /> Excel</Button></div>
        : <div className="no-print flex gap-2"><Button size="sm" variant="ghost" onClick={() => window.print()}><Printer /> PDF</Button><Button size="sm" variant="outline" onClick={exportIt}><Download /> Excel</Button></div>} />
      <div className="no-print flex flex-wrap items-center gap-2 px-5 pt-4">
        <span className="text-xs font-semibold text-muted">{t('By', 'Par')}</span>
        {([['month', t('Month', 'Mois')], ['channel', t('Channel', 'Canal')], ['type', t('Room type', 'Type')], ['nationality', t('Nationality', 'Nationalité')]] as const).map(([k, l]) => <Chip key={k} active={dim === k} onClick={() => setDim(k)}>{l}</Chip>)}
        <span className="ml-3 text-xs font-semibold text-muted">{t('Show', 'Afficher')}</span>
        {M.map((m) => <Chip key={m.id} active={metrics.includes(m.id)} onClick={() => setMetrics(metrics.includes(m.id) ? metrics.filter((x) => x !== m.id) : [...metrics, m.id])}>{t(m.en, m.fr)}</Chip>)}
      </div>
      <div className="overflow-x-auto p-3">
        <table className="w-full text-[13px]">
          <thead><tr><th className={th}>{t('Breakdown', 'Axe')}</th>{metrics.map((m) => <th key={m} className={cn(th, 'text-right')}>{t(M.find((x) => x.id === m)!.en, M.find((x) => x.id === m)!.fr)}</th>)}</tr></thead>
          <tbody>
            {apiMode && !live.loading && !rows.length && (
              <tr className="border-t"><td colSpan={metrics.length + 1} className={cn(td, 'text-center text-muted')}>{t('Nothing sold in this period.', 'Rien de vendu sur cette période.')}</td></tr>
            )}
            {rows.map((r) => (
              <tr key={r.k} className="border-t">
                <td className={cn(td, 'font-semibold text-foreground', (!apiMode || dim === 'month') && 'capitalize')}>{r.k}</td>
                {metrics.map((m) => <td key={m} className={cn(td, 'text-right tabular')}>{m === 'revenue' || m === 'adr' ? fcfa(r[m as 'revenue'], false) : r[m as 'nights']}</td>)}
              </tr>
            ))}
            <tr className="border-t-2 font-bold">
              <td className={cn(td, 'text-foreground')}>{t('Total', 'Total')}</td>
              {metrics.map((m) => <td key={m} className={cn(td, 'text-right tabular text-foreground')}>{m === 'adr' ? fcfa(Math.round(rows.reduce((s, r) => s + r.revenue, 0) / (rows.reduce((s, r) => s + r.nights, 0) || 1)), false) : m === 'revenue' ? fcfa(rows.reduce((s, r) => s + r.revenue, 0), false) : rows.reduce((s, r) => s + r[m as 'nights'], 0)}</td>)}
            </tr>
          </tbody>
        </table>
      </div>
    </Card>
  );
}

function Schedules() {
  return apiMode ? <LiveSchedules /> : <DemoSchedules />;
}

const REPORT_LABEL: Record<ScheduledReport, { en: string; fr: string }> = {
  performance: { en: 'Performance summary', fr: 'Synthèse de performance' },
  revenue: { en: 'Daily revenue', fr: 'Chiffre d’affaires quotidien' },
  arrivals: { en: 'Arrivals & departures', fr: 'Arrivées & départs' },
  forecast: { en: 'Occupancy forecast', fr: 'Prévision d’occupation' },
};

/** When it goes out and what it covers (backend reports/Frequency). */
function cadence(freq: ReportFrequency, report: ScheduledReport, time: string, t: (en: string, fr: string) => string) {
  const at = freq === 'daily' ? t(`Daily ${time}`, `Chaque jour ${time}`) : freq === 'weekly' ? t(`Mondays ${time}`, `Le lundi ${time}`) : t(`1st of the month ${time}`, `Le 1er du mois ${time}`);
  const covers = report === 'arrivals' ? t('that day', 'le jour même')
    : report === 'forecast' ? (freq === 'daily' ? t('the next 7 nights', 'les 7 nuits suivantes') : freq === 'weekly' ? t('the next 4 weeks', 'les 4 semaines suivantes') : t('the next 90 nights', 'les 90 nuits suivantes'))
    : freq === 'daily' ? t('the day before', 'la veille') : freq === 'weekly' ? t('the previous week', 'la semaine précédente') : t('the previous month', 'le mois précédent');
  return `${at} · ${covers}`;
}

/** API mode: schedules on the server, emailed to staff accounts; managers and admins change them. */
function LiveSchedules() {
  const { t, lang } = useLanguage();
  const { session } = useSession();
  const store = useStore();
  const canEdit = session?.role === 'manager' || session?.role === 'admin';
  const staff = useRecipients(canEdit);
  const blank = (): ScheduleInput => ({ name: '', report: 'performance', frequency: 'weekly', time: '08:00', format: 'pdf', recipients: session?.id ? [session.id] : [] });
  const [f, setF] = useState<ScheduleInput>(blank);
  const [busy, setBusy] = useState(false);
  const submit = async () => {
    setBusy(true);
    const ok = await store.dispatch({ type: 'schedule-add', input: { ...f, name: f.name.trim() } });
    setBusy(false);
    if (ok) {
      setF(blank());
      toast.success(t('Schedule created', 'Programmation créée'));
    }
  };
  const setActive = async (id: string, active: boolean) => {
    if (await store.dispatch({ type: 'schedule-update', id, patch: { active } })) toast.success(active ? t('Schedule resumed', 'Programmation reprise') : t('Schedule paused', 'Programmation suspendue'));
  };
  const remove = async (id: string) => {
    if (await store.dispatch({ type: 'schedule-delete', id })) toast.success(t('Schedule deleted', 'Programmation supprimée'));
  };
  const when = (d?: Date) => (d ? hotelTime(d, lang) : '—');
  return (
    <Card>
      <CardHeader icon={<CalendarClock />} title={t('Scheduled reports', 'Rapports programmés')} subtitle={t('Emailed to staff accounts with access to reports', 'Envoyés par email au personnel ayant accès aux rapports')} />
      <div className="space-y-2 p-5">
        {!store.reportSchedules.length && <p className="rounded-xl border border-dashed p-4 text-center text-xs text-muted">{t('No scheduled reports yet.', 'Aucun rapport programmé.')}</p>}
        {store.reportSchedules.map((s) => (
          <div key={s.id} className={cn('flex items-start gap-3 rounded-xl border px-3 py-2.5 text-xs', !s.active && 'opacity-60')}>
            <FileText className="mt-0.5 size-4 text-muted" />
            <div className="min-w-0 flex-1">
              <p className="font-semibold text-foreground">{s.name} <span className="font-normal text-muted">· {t(REPORT_LABEL[s.report].en, REPORT_LABEL[s.report].fr)}</span></p>
              <p className="text-muted">{cadence(s.frequency, s.report, s.time, t)}</p>
              <p className="truncate text-muted">→ {s.recipients.map((r) => (r.eligible ? r.name : `${r.name} (${t('skipped', 'ignoré')})`)).join(', ') || '—'}</p>
              <p className="text-muted">
                {s.active ? t(`Next: ${when(s.nextRunAt)}`, `Prochain : ${when(s.nextRunAt)}`) : t('Paused', 'Suspendue')}
                {s.lastRunAt && ` · ${t(`last sent ${when(s.lastRunAt)} to ${s.lastSent ?? 0}`, `dernier envoi ${when(s.lastRunAt)} à ${s.lastSent ?? 0}`)}${s.lastFailed ? t(`, ${s.lastFailed} failed`, `, ${s.lastFailed} échec(s)`) : ''}`}
              </p>
            </div>
            <Badge tone="neutral">{s.format === 'pdf' ? 'PDF' : 'Excel'}</Badge>
            {canEdit && <Switch on={s.active} onChange={(v) => setActive(s.id, v)} label={t('Active', 'Active')} />}
            {canEdit && <button aria-label={t('Delete schedule', 'Supprimer la programmation')} onClick={() => remove(s.id)}><Trash2 className="size-3.5 text-muted hover:text-bad" /></button>}
          </div>
        ))}
        {canEdit ? (
          <form className="grid gap-2 pt-2 sm:grid-cols-2" onSubmit={(e) => { e.preventDefault(); void submit(); }}>
            <Field label={t('Name', 'Nom')}><Input value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} placeholder={t('e.g. Weekly owner report', 'ex. Rapport hebdo du propriétaire')} /></Field>
            <Field label={t('Report', 'Rapport')}><Select value={f.report} onChange={(e) => setF({ ...f, report: e.target.value as ScheduledReport })}>{(Object.keys(REPORT_LABEL) as ScheduledReport[]).map((r) => <option key={r} value={r}>{t(REPORT_LABEL[r].en, REPORT_LABEL[r].fr)}</option>)}</Select></Field>
            <Field label={t('Frequency', 'Fréquence')}><Select value={f.frequency} onChange={(e) => setF({ ...f, frequency: e.target.value as ReportFrequency })}><option value="daily">{t('Daily', 'Quotidien')}</option><option value="weekly">{t('Weekly (Monday)', 'Hebdomadaire (lundi)')}</option><option value="monthly">{t('Monthly (1st)', 'Mensuel (le 1er)')}</option></Select></Field>
            <div className="grid grid-cols-2 gap-2">
              <Field label={t('Time', 'Heure')}><Input type="time" value={f.time} onChange={(e) => setF({ ...f, time: e.target.value })} /></Field>
              <Field label={t('Format', 'Format')}><Select value={f.format} onChange={(e) => setF({ ...f, format: e.target.value as 'pdf' | 'xlsx' })}><option value="pdf">PDF</option><option value="xlsx">Excel</option></Select></Field>
            </div>
            {/* not a <label>: a click on the caption would toggle the first chip */}
            <div className="sm:col-span-2">
              <span className="text-xs font-semibold text-muted">{t('Send to', 'Destinataires')}</span>
              <div className="mt-1.5 flex flex-wrap gap-1.5">
                {staff.map((u) => <Chip key={u.id} active={f.recipients.includes(u.id)} onClick={() => setF({ ...f, recipients: f.recipients.includes(u.id) ? f.recipients.filter((x) => x !== u.id) : [...f.recipients, u.id] })}>{u.name}</Chip>)}
              </div>
            </div>
            <p className="text-[11px] text-muted sm:col-span-2">{cadence(f.frequency, f.report, f.time, t)}</p>
            <Button type="submit" size="sm" className="sm:col-span-2" disabled={busy || !f.name.trim() || !f.recipients.length || !f.time}><Plus /> {t('Add schedule', 'Programmer')}</Button>
          </form>
        ) : (
          <p className="pt-1 text-[11px] text-muted">{t('Managers and administrators set up scheduled reports.', 'Les responsables et administrateurs gèrent les rapports programmés.')}</p>
        )}
      </div>
    </Card>
  );
}

function DemoSchedules() {
  const { t } = useLanguage();
  const [list, setList] = useState([
    { id: 1, name: t('Weekly forecast', 'Prévision hebdomadaire'), freq: 'weekly', when: t('Monday 08:00', 'Lundi 8h'), to: 'sophie@lephilo.ga', fmt: 'PDF' },
    { id: 2, name: t('Monthly financial report', 'Rapport financier mensuel'), freq: 'monthly', when: t('1st of month 07:00', '1er du mois 7h'), to: 'pierre@lephilo.ga', fmt: 'Excel' },
    { id: 3, name: t('Daily arrivals & departures', 'Arrivées & départs du jour'), freq: 'daily', when: '06:30', to: 'reception@lephilo.ga', fmt: 'PDF' },
  ]);
  const [f, setF] = useState({ name: '', freq: 'weekly', to: '', fmt: 'PDF' });
  return (
    <Card>
      <CardHeader icon={<CalendarClock />} title={t('Scheduled reports', 'Rapports programmés')} subtitle={t('Delivered automatically by email', 'Envoyés automatiquement par email')} />
      <div className="space-y-2 p-5">
        {list.map((s) => (
          <div key={s.id} className="flex items-center gap-3 rounded-xl border px-3 py-2.5 text-xs">
            <FileText className="size-4 text-muted" />
            <div className="min-w-0 flex-1"><p className="font-semibold text-foreground">{s.name}</p><p className="truncate text-muted">{s.when} → {s.to}</p></div>
            <Badge tone="neutral">{s.fmt}</Badge>
            <button aria-label="Delete schedule" onClick={() => setList(list.filter((x) => x.id !== s.id))}><Trash2 className="size-3.5 text-muted hover:text-bad" /></button>
          </div>
        ))}
        <form className="grid gap-2 pt-2 sm:grid-cols-2" onSubmit={(e) => { e.preventDefault(); setList([...list, { id: Date.now(), name: f.name, freq: f.freq, when: f.freq === 'daily' ? '07:00' : f.freq === 'weekly' ? t('Monday 08:00', 'Lundi 8h') : t('1st of month', '1er du mois'), to: f.to, fmt: f.fmt }]); setF({ name: '', freq: 'weekly', to: '', fmt: 'PDF' }); toast.success(t('Schedule created', 'Programmation créée')); }}>
          <Field label={t('Report', 'Rapport')}><Input value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} placeholder={t('e.g. Channel performance', 'ex. Performance des canaux')} /></Field>
          <Field label={t('Send to', 'Destinataire')}><Input type="email" value={f.to} onChange={(e) => setF({ ...f, to: e.target.value })} placeholder="name@lephilo.ga" /></Field>
          <Field label={t('Frequency', 'Fréquence')}><Select value={f.freq} onChange={(e) => setF({ ...f, freq: e.target.value })}><option value="daily">{t('Daily', 'Quotidien')}</option><option value="weekly">{t('Weekly', 'Hebdomadaire')}</option><option value="monthly">{t('Monthly', 'Mensuel')}</option></Select></Field>
          <Field label={t('Format', 'Format')}><Select value={f.fmt} onChange={(e) => setF({ ...f, fmt: e.target.value })}><option>PDF</option><option>Excel</option></Select></Field>
          <Button type="submit" size="sm" className="sm:col-span-2" disabled={!f.name || !/^\S+@\S+\.\S+$/.test(f.to)}><Plus /> {t('Add schedule', 'Programmer')}</Button>
        </form>
      </div>
    </Card>
  );
}

/** API mode: the period every figure on the page covers, and the fixed reports to download for it. */
function PeriodBar({ preset, setPreset, custom, setCustom, period }: { preset: Preset; setPreset: (p: Preset) => void; custom: Period; setCustom: (p: Period) => void; period: Period }) {
  const { t, lang } = useLanguage();
  const fail = useApiError();
  const [report, setReport] = useState<ScheduledReport>('performance');
  const day = (v: string) => new Date(`${v}T00:00:00`);
  const get = (format: 'pdf' | 'xlsx') => exportReport(report, period, format, lang).catch(fail);
  return (
    <Card className="mb-5 flex flex-wrap items-center gap-2 p-3">
      {([['month', t('This month', 'Ce mois-ci')], ['last-month', t('Last month', 'Mois dernier')], ['30d', t('Last 30 days', '30 derniers jours')], ['year', t('This year', 'Cette année')], ['custom', t('Custom', 'Personnalisée')]] as const).map(([k, l]) => (
        <Chip key={k} active={preset === k} onClick={() => setPreset(k)}>{l}</Chip>
      ))}
      {preset === 'custom' && (
        <div className="flex items-center gap-1.5">
          <Input type="date" aria-label={t('From', 'Du')} className="h-8 w-[150px]" value={isoDay(custom.from)} max={isoDay(custom.to)} onChange={(e) => e.target.value && setCustom({ ...custom, from: day(e.target.value) })} />
          <span className="text-xs text-muted">–</span>
          <Input type="date" aria-label={t('To', 'Au')} className="h-8 w-[150px]" value={isoDay(custom.to)} min={isoDay(custom.from)} onChange={(e) => e.target.value && setCustom({ ...custom, to: day(e.target.value) })} />
        </div>
      )}
      <span className="text-xs text-muted">{fmtDate(period.from, lang, 'd MMM yyyy')} – {fmtDate(period.to, lang, 'd MMM yyyy')}</span>
      <div className="ml-auto flex items-center gap-1.5">
        <Select aria-label={t('Report to download', 'Rapport à télécharger')} className="h-8 w-auto" value={report} onChange={(e) => setReport(e.target.value as ScheduledReport)}>
          <option value="performance">{t('Performance summary', 'Synthèse de performance')}</option>
          <option value="revenue">{t('Daily revenue', 'CA quotidien')}</option>
          <option value="arrivals">{t(`Arrivals & departures (${fmtDate(period.to, 'en', 'd MMM')})`, `Arrivées & départs (${fmtDate(period.to, 'fr', 'd MMM')})`)}</option>
        </Select>
        <Button size="sm" variant="ghost" onClick={() => get('pdf')}><Printer /> PDF</Button>
        <Button size="sm" variant="outline" onClick={() => get('xlsx')}><Download /> Excel</Button>
      </div>
    </Card>
  );
}

export default function ReportsPage() {
  const { t, lang } = useLanguage();
  const store = useStore();
  const [grain, setGrain] = useState<Grain>('month');
  const [on, toggle] = useWidgets();
  const [preset, setPreset] = useState<Preset>('month');
  const [custom, setCustom] = useState<Period>(() => presetPeriod('30d'));
  const period = preset === 'custom' ? custom : presetPeriod(preset);
  const live = useReportData(period, grain);
  const demo = useMemo(() => demoView(grain, lang), [grain, lang]);
  const view = apiMode ? liveView(live, grain, lang) : demo;
  const k = view.kpis;
  const days = live.kpis?.current.days ?? 0;
  const otaFee = (() => {
    const ota = view.channels.find((c) => c.key === 'ota');
    return ota?.revenue ? Math.round((ota.revenue * ota.commission) / 100) : 0;
  })();

  return (
    <AppShell
      title={t('Reports & business intelligence', 'Rapports & business intelligence')}
      subtitle={apiMode
        ? t(`Before tax, counted when earned · ${fmtDate(period.from, lang, 'd MMM')} – ${fmtDate(period.to, lang, 'd MMM yyyy')}`, `Hors taxes, à la réalisation · ${fmtDate(period.from, lang, 'd MMM')} – ${fmtDate(period.to, lang, 'd MMM yyyy')}`)
        : t(`Month to date · ${fmtDate(subMonths(today(), 0), lang, 'MMMM yyyy')}`, `Mois en cours · ${fmtDate(today(), lang, 'MMMM yyyy')}`)}
      actions={
        <div className="flex flex-wrap items-center gap-1.5">
          <span className="text-[11px] font-semibold text-muted">{t('Widgets:', 'Widgets :')}</span>
          {WIDGETS.map((w) => <Chip key={w} active={on.includes(w)} onClick={() => toggle(w)}>{t(WIDGET_LABEL[w].en, WIDGET_LABEL[w].fr)}</Chip>)}
        </div>
      }
    >
      {apiMode && <PeriodBar preset={preset} setPreset={setPreset} custom={custom} setCustom={setCustom} period={period} />}
      <div className="mb-5 grid grid-cols-2 gap-4 lg:grid-cols-4">
        <Kpi label={t('Occupancy rate', 'Taux d’occupation')} value={k?.occ ?? 0} format={(n) => `${n.toFixed(1)}%`} icon={<Percent />} delta={k?.dOcc} hint={apiMode ? t(`vs previous ${days} days`, `vs ${days} jours précédents`) : t('vs last month', 'vs mois dernier')} />
        <Kpi label={t('ADR', 'Prix moyen (ADR)')} value={k?.adr ?? 0} format={(n) => compact(n)} icon={<BedDouble />} delta={k?.dAdr} hint="FCFA" />
        <Kpi label="RevPAR" value={k?.revpar ?? 0} format={(n) => compact(n)} icon={<Activity />} delta={k?.dRevpar} hint="FCFA" />
        <Kpi label="GOPPAR" value={k?.goppar ?? 0} format={(n) => compact(n)} icon={<Coins />} delta={k?.dGoppar} hint={apiMode ? t(`costs ${Math.round((k?.costRatio ?? 0) * 100)}% (to confirm)`, `coûts ${Math.round((k?.costRatio ?? 0) * 100)} % (à confirmer)`) : t(`costs ${Math.round(COST_RATIO * 100)}% (demo)`, `coûts ${Math.round(COST_RATIO * 100)} % (démo)`)} />
      </div>

      <div className="space-y-5">
        <ExecSummary live={apiMode ? { kpis: live.kpis, mix: live.mix, period } : undefined} />

        {on.includes('revenue') && (
          <Card>
            <CardHeader icon={<BarChart3 />} title={t('Revenue trend', 'Évolution du chiffre d’affaires')} action={<Segmented value={grain} onChange={setGrain} options={[{ value: 'day', label: t('Daily', 'Jour') }, { value: 'week', label: t('Weekly', 'Semaine') }, { value: 'month', label: t('Monthly', 'Mois') }, { value: 'year', label: t('Yearly', 'Année') }]} />} />
            <div className="flex gap-4 px-5 pt-3 text-[11px] font-semibold text-muted">
              <span className="flex items-center gap-1.5"><span className="size-2.5 rounded-sm bg-[var(--series-1)]" /> {t('Rooms', 'Chambres')}</span>
              <span className="flex items-center gap-1.5"><span className="size-2.5 rounded-sm bg-[var(--series-2)]" /> {t('Services & F&B', 'Services & restauration')}</span>
            </div>
            <div className="h-[260px] px-2 pb-3 pt-2">
              <ResponsiveContainer>
                <AreaChart data={view.revenue} margin={{ top: 8, right: 16, left: -4, bottom: 0 }}>
                  <CartesianGrid vertical={false} stroke="var(--chart-grid)" />
                  <XAxis dataKey="label" tickLine={false} axisLine={false} tick={{ fontSize: 11, fill: 'var(--muted-foreground)' }} minTickGap={16} />
                  <YAxis tickLine={false} axisLine={false} tick={{ fontSize: 11, fill: 'var(--muted-foreground)' }} tickFormatter={compact} />
                  <Tooltip contentStyle={tip} formatter={(v: number) => fcfa(v)} />
                  <Area type="monotone" dataKey="rooms" stackId="1" stroke="var(--series-1)" strokeWidth={2} fill="var(--series-1)" fillOpacity={0.18} />
                  <Area type="monotone" dataKey="services" stackId="1" stroke="var(--series-2)" strokeWidth={2} fill="var(--series-2)" fillOpacity={0.18} />
                </AreaChart>
              </ResponsiveContainer>
            </div>
          </Card>
        )}

        <div className="grid gap-5 xl:grid-cols-3">
          {on.includes('channels') && (
            <Card>
              <CardHeader icon={<BarChart3 />} title={t('Channel performance', 'Performance des canaux')} subtitle={t('Share of bookings · commission', 'Part des réservations · commission')} />
              <div className="space-y-3 p-5">
                {view.channels.map((c) => (
                  <div key={c.key}>
                    <div className="mb-1 flex justify-between text-xs"><span className="font-semibold text-foreground">{t(CH_LABEL[c.key]?.en ?? c.key, CH_LABEL[c.key]?.fr ?? c.key)}</span><span className="tabular text-muted"><b className="text-foreground">{c.share}%</b> · {c.commission}% {t('fee', 'comm.')}</span></div>
                    <div className="h-2 overflow-hidden rounded-full bg-surface-2"><div className="h-full rounded-full bg-[var(--series-1)]" style={{ width: `${c.share}%` }} /></div>
                  </div>
                ))}
                {apiMode ? (
                  otaFee > 0 && <p className="rounded-xl bg-ai-soft px-3 py-2 text-[11px] text-foreground"><Sparkles className="mr-1 inline size-3 text-ai" />{t(`OTA commission this period: about ${fcfa(otaFee)}.`, `Commission OTA sur la période : environ ${fcfa(otaFee)}.`)}</p>
                ) : (
                  <p className="rounded-xl bg-ai-soft px-3 py-2 text-[11px] text-foreground"><Sparkles className="mr-1 inline size-3 text-ai" />{t('Shifting 5 pts from OTA to direct saves ~180k FCFA/month in commission.', 'Transférer 5 pts de l’OTA vers le direct économise ~180k FCFA/mois de commission.')}</p>
                )}
              </div>
            </Card>
          )}
          {on.includes('nationality') && (
            <Card>
              <CardHeader icon={<Globe2 />} title={t('Guest nationality', 'Nationalité des clients')} subtitle={apiMode ? t('Arrivals in the period', 'Arrivées de la période') : t('Last 12 months', '12 derniers mois')} />
              <div className="space-y-2.5 p-5">
                {view.nationalities.map((n) => (
                  <div key={n.key} className="flex items-center gap-3 text-xs">
                    <span className="w-28 truncate font-semibold text-foreground">{n.label}</span>
                    <div className="h-2 flex-1 overflow-hidden rounded-full bg-surface-2"><div className="h-full rounded-full bg-[var(--series-1)]" style={{ width: `${n.share}%` }} /></div>
                    <span className="w-9 text-right font-bold tabular text-foreground">{n.share}%</span>
                  </div>
                ))}
              </div>
            </Card>
          )}
          {on.includes('los') && (
            <Card>
              <CardHeader icon={<Moon />} title={t('Length of stay', 'Durée de séjour')} subtitle={t(`Share of stays by nights · avg ${view.avgNights.toFixed(1)}`, `Part des séjours par nuits · moy. ${view.avgNights.toFixed(1).replace('.', ',')}`)} />
              <div className="h-[220px] px-2 pb-3 pt-3">
                <ResponsiveContainer>
                  <BarChart data={view.los} margin={{ top: 16, right: 12, left: -24, bottom: 0 }}>
                    <CartesianGrid vertical={false} stroke="var(--chart-grid)" />
                    <XAxis dataKey="nights" tickLine={false} axisLine={false} tick={{ fontSize: 11, fill: 'var(--muted-foreground)' }} />
                    <YAxis tickLine={false} axisLine={false} tick={{ fontSize: 11, fill: 'var(--muted-foreground)' }} tickFormatter={(v) => `${v}%`} />
                    <Tooltip contentStyle={tip} formatter={(v: number) => `${v}%`} labelFormatter={(l) => `${l} ${t('night(s)', 'nuit(s)')}`} cursor={{ fill: 'var(--accent-soft)' }} />
                    <Bar dataKey="share" fill="var(--series-1)" radius={[4, 4, 0, 0]} maxBarSize={32} />
                  </BarChart>
                </ResponsiveContainer>
              </div>
            </Card>
          )}
        </div>

        {on.includes('accuracy') && (
          <Card>
            <CardHeader icon={<Sparkles />} title={t('Forecast accuracy report', 'Rapport de précision')} subtitle={apiMode ? t('Last 8 weeks, each forecast 7 days ahead — lower MAPE is better', '8 dernières semaines, prévues 7 jours avant — un MAPE plus bas est meilleur') : t('Weekly MAPE — lower is better', 'MAPE hebdomadaire — plus bas = mieux')} />
            <div className="grid gap-3 p-5 sm:grid-cols-4">
              {(apiMode
                ? [
                    { l: t('Model', 'Modèle'), v: t('Seasonality + pickup', 'Saisonnalité + rythme') },
                    { l: 'MAPE', v: store.forecast?.mape !== undefined ? `${store.forecast.mape}%` : '—' },
                    { l: t('Accuracy', 'Précision'), v: store.forecast?.accuracy !== undefined ? `${store.forecast.accuracy}%` : '—' },
                    { l: t('Training data', 'Données'), v: store.forecast?.historyDays !== undefined ? t(`${store.forecast.historyDays} days`, `${store.forecast.historyDays} jours`) : '—' },
                  ]
                : [{ l: t('Model', 'Modèle'), v: MODEL_INFO.name }, { l: 'MAPE', v: `${MODEL_INFO.mape}%` }, { l: t('Accuracy', 'Précision'), v: `${MODEL_INFO.accuracy}%` }, { l: t('Training data', 'Données'), v: t(`${MODEL_INFO.trainedOn} days`, `${MODEL_INFO.trainedOn} jours`) }]
              ).map((x) => (
                <div key={x.l} className="rounded-xl border bg-surface-2 p-3"><p className="text-[11px] text-muted">{x.l}</p><p className="mt-1 text-sm font-bold text-foreground">{x.v}</p></div>
              ))}
            </div>
          </Card>
        )}

        <div className="grid gap-5 xl:grid-cols-[1.4fr_1fr]">
          <ReportBuilder period={period} />
          <Schedules />
        </div>
      </div>
    </AppShell>
  );
}
