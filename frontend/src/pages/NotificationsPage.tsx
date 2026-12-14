import { useEffect, useState } from 'react';
import { formatDistanceToNowStrict } from 'date-fns';
import { enGB, fr } from 'date-fns/locale';
import { CalendarCheck, CheckCheck, CircleAlert, CreditCard, Mail, Megaphone, MessageCircle, Plug, Send, Smartphone, Wrench, Zap, LogIn, Settings2, Bell, SprayCan } from 'lucide-react';
import { toast } from 'sonner';
import { AppShell } from '@/components/layout/AppShell';
import { Button } from '@/components/ui/button';
import { Card, CardHeader } from '@/components/ui/card';
import { Badge } from '@/components/ui/badge';
import { Segmented } from '@/components/ui/misc';
import { Chip, Field, Input, Select, Switch, Textarea, td, th } from '@/components/ui/form';
import { useLanguage } from '@/context/LanguageContext';
import { useSession } from '@/context/SessionContext';
import { useStore } from '@/data/store';
import { AUDIENCES, integrations, type Audience, type AutoRule, type Broadcast, type Channel, type Notice } from '@/data/seed2';
import { cn, fmtDate } from '@/lib/utils';
import { useLocalPage } from '@/api/paged';
import { Pager } from '@/components/ui/Pager';
import { ContactPrefsTable } from '@/components/messaging';
import { api } from '@/api/client';
import { useApiError } from '@/api/errors';
import { apiMode } from '@/api/mode';
import type { BroadcastDto, MessagingStatusDto } from '@/api/types';
import { toBroadcast } from '@/api/mappers';

const KIND_ICON: Record<Notice['kind'], typeof Bell> = { booking: CalendarCheck, checkin: LogIn, housekeeping: SprayCan, maintenance: Wrench, payment: CreditCard, promo: Megaphone, system: Settings2, ai: Zap };
const KIND_TONE: Record<Notice['kind'], string> = { booking: 'bg-accent-soft text-ink', checkin: 'bg-info-soft text-info', housekeeping: 'bg-ai-soft text-ai', maintenance: 'bg-bad-soft text-bad', payment: 'bg-ok-soft text-ok', promo: 'bg-warn-soft text-warn', system: 'bg-surface-2 text-muted', ai: 'bg-ai-soft text-ai' };
const CH: { id: Channel; en: string; fr: string; icon: typeof Mail }[] = [
  { id: 'sms', en: 'SMS', fr: 'SMS', icon: Smartphone },
  { id: 'whatsapp', en: 'WhatsApp', fr: 'WhatsApp', icon: MessageCircle },
  { id: 'email', en: 'Email', fr: 'Email', icon: Mail },
];

function Center() {
  const { t, lang } = useLanguage();
  const { session } = useSession();
  const store = useStore();
  const [kind, setKind] = useState<Notice['kind'] | 'all' | 'unread'>('all');
  const mine = store.notices.filter((n) => session && n.roles.includes(session.role));
  const list = mine.filter((n) => kind === 'all' || (kind === 'unread' ? !n.read : n.kind === kind));
  const unread = mine.filter((n) => !n.read).length;
  const kinds = [...new Set(mine.map((n) => n.kind))];
  return (
    <Card>
      <CardHeader
        icon={<Bell />}
        title={t('Notification center', 'Centre de notifications')}
        subtitle={t(`${unread} unread`, `${unread} non lue(s)`)}
        action={unread > 0 && <Button size="sm" variant="ghost" onClick={() => store.dispatch({ type: 'notice-read', id: 'all', role: session!.role })}><CheckCheck /> {t('Mark all read', 'Tout marquer lu')}</Button>}
      />
      <div className="flex flex-wrap gap-1.5 px-5 pt-3">
        <Chip active={kind === 'all'} onClick={() => setKind('all')}>{t('All', 'Toutes')}</Chip>
        <Chip active={kind === 'unread'} onClick={() => setKind('unread')}>{t('Unread', 'Non lues')} <span className="opacity-60">{unread}</span></Chip>
        {kinds.map((k) => <Chip key={k} active={kind === k} onClick={() => setKind(k)}>{k}</Chip>)}
      </div>
      <div className="space-y-1 p-3">
        {list.map((n) => {
          const Icon = KIND_ICON[n.kind];
          return (
            <button key={n.id} onClick={() => store.dispatch({ type: 'notice-read', id: n.id, role: session!.role })} className={cn('flex w-full items-start gap-3 rounded-xl px-3 py-3 text-left transition-colors hover:bg-surface-2', !n.read && 'bg-accent-soft/50')}>
              <span className={cn('grid size-9 shrink-0 place-items-center rounded-xl', KIND_TONE[n.kind])}><Icon className="size-4" /></span>
              <div className="min-w-0 flex-1">
                <p className={cn('text-[13px] text-foreground', !n.read && 'font-semibold')}>{t(n.en, n.fr)}</p>
                <p className="mt-0.5 text-[11px] text-muted">{formatDistanceToNowStrict(n.at, { addSuffix: true, locale: lang === 'fr' ? fr : enGB })}</p>
              </div>
              {n.priority === 'high' && <Badge tone="bad"><CircleAlert className="size-3" /> {t('High', 'Urgent')}</Badge>}
              {!n.read && <span className="mt-2 size-2 shrink-0 rounded-full bg-gold-500" />}
            </button>
          );
        })}
        {!list.length && <p className="py-10 text-center text-sm text-muted">{t('You’re all caught up.', 'Vous êtes à jour.')}</p>}
      </div>
    </Card>
  );
}

const STATUS_TONE: Record<Broadcast['status'], 'ok' | 'info' | 'warn' | 'neutral'> = { sent: 'ok', scheduled: 'info', sending: 'warn', cancelled: 'neutral' };
const STATUS_TEXT: Record<Broadcast['status'], { en: string; fr: string }> = {
  sent: { en: 'Sent', fr: 'Envoyée' },
  scheduled: { en: 'Scheduled', fr: 'Programmée' },
  sending: { en: 'Sending', fr: 'En cours' },
  cancelled: { en: 'Cancelled', fr: 'Annulée' },
};

/** Recipients per audience: from the API (who would really get it), or demo counts. */
function useReach(kind: Broadcast['kind'], channels: Channel[]): Record<Audience, number | undefined> {
  const store = useStore();
  const fail = useApiError();
  const [live, setLive] = useState<Record<Audience, number> | null>(null);
  const key = channels.join(',');
  useEffect(() => {
    if (!apiMode) return;
    api<Record<Audience, number>>('/broadcasts/reach', { query: { kind, ...(key ? { channels: key } : {}) } }).then(setLive).catch(fail);
  }, [kind, key, fail]);
  if (apiMode) return { all: live?.all, past: live?.past, upcoming: live?.upcoming, inhouse: live?.inhouse, staff: live?.staff };
  const week = new Date(Date.now() + 7 * 86400000);
  return {
    all: kind === 'promo' ? 412 : 438,
    past: kind === 'promo' ? 286 : 301,
    upcoming: store.reservations.filter((r) => r.checkIn > new Date() && r.checkIn <= week && (r.status === 'pending' || r.status === 'confirmed')).length,
    inhouse: store.reservations.filter((r) => r.status === 'checked-in').length,
    staff: store.users.filter((u) => u.status === 'active').length,
  };
}

function Composer() {
  const { t, lang } = useLanguage();
  const { session } = useSession();
  const store = useStore();
  const broadcastPage = useLocalPage(store.broadcasts);
  const fail = useApiError();
  const blank = { title: '', body: '', audience: 'all' as Audience, kind: 'promo' as Broadcast['kind'], when: 'now', at: '' };
  const [f, setF] = useState(blank);
  const [ch, setCh] = useState<Channel[]>(['sms', 'whatsapp']);
  const [busy, setBusy] = useState(false);
  const staff = f.audience === 'staff';
  const reach = useReach(f.kind, ch);
  const smsParts = Math.ceil((f.title.length + f.body.length + 2) / 160) || 1;
  const scheduledAt = f.when === 'later' && f.at ? new Date(f.at) : undefined;
  const ready = !!f.title.trim() && !!f.body.trim() && (staff || ch.length > 0) && (f.when !== 'later' || !!scheduledAt);
  const draftAI = () => setF({ ...f, title: t('Weekend escape at Le Philo 🌴', 'Week-end évasion au Philo 🌴'), body: t('Book a Duo Stay this weekend and get a free estuary boat tour. Code PHILO10 for 10% off. Call +241 074 10 60 80.', 'Réservez un Séjour Duo ce week-end et profitez d’une balade en bateau offerte. Code PHILO10 : -10 %. Appelez le +241 074 10 60 80.') });
  const done = (b: Pick<Broadcast, 'status' | 'sent' | 'scheduledAt'>) => {
    toast.success(b.status === 'scheduled'
      ? t(`Scheduled for ${fmtDate(b.scheduledAt!, 'en', 'd MMM HH:mm')}`, `Programmée pour le ${fmtDate(b.scheduledAt!, 'fr', 'd MMM HH:mm')}`)
      : b.status === 'sending'
        ? t(`Sending to ${b.sent} recipient(s)…`, `Envoi à ${b.sent} destinataire(s)…`)
        : t(`Sent to ${b.sent} recipient(s)`, `Envoyée à ${b.sent} destinataire(s)`));
    setF(blank);
  };
  const send = async () => {
    const kind = staff ? 'notice' : f.kind;
    const channels = staff ? [] : ch;
    if (apiMode) {
      setBusy(true);
      try {
        const b = await api<BroadcastDto>('/broadcasts', { method: 'POST', body: { title: f.title, body: f.body, kind, audience: f.audience, channels, scheduledAt: scheduledAt?.toISOString() } });
        done(toBroadcast(b));
        await store.reload();
      } catch (e) {
        fail(e);
      } finally {
        setBusy(false);
      }
      return;
    }
    const at = f.when === 'best' ? nextThursday1830() : scheduledAt;
    const later = !!at && at > new Date();
    const sent = later ? 0 : (reach[f.audience] ?? 0);
    const b: Broadcast = { id: `BC${Date.now()}`, at: new Date(), title: f.title, body: f.body, kind, channels, audience: f.audience, status: later ? 'scheduled' : 'sent', scheduledAt: later ? at : undefined, sent, delivered: sent, failed: 0, by: session?.name ?? '' };
    store.dispatch({ type: 'broadcast', b });
    if (staff && !later) store.dispatch({ type: 'notice-add', notice: { id: `N${Date.now()}`, at: new Date(), en: `${f.title} — ${f.body}`, fr: `${f.title} — ${f.body}`, kind: 'system', roles: ['receptionist', 'housekeeping', 'finance', 'manager', 'admin'], read: false } });
    done(b);
  };
  const cancel = async (b: Broadcast) => {
    if (await store.dispatch({ type: 'broadcast-cancel', id: b.id })) toast(t('Broadcast cancelled', 'Diffusion annulée'));
  };
  const audienceText = (id: Audience) => { const a = AUDIENCES.find((x) => x.id === id)!; return t(a.en, a.fr); };
  return (
    <div className="grid gap-5 xl:grid-cols-[1fr_300px]">
      <Card>
        <CardHeader icon={<Megaphone />} title={t('Broadcast message', 'Message de diffusion')} subtitle={t('Promotions and announcements to guests or staff', 'Promotions et annonces aux clients ou au personnel')} action={<Button size="sm" variant="ai" onClick={draftAI}>{t('Draft with AI', 'Rédiger avec l’IA')}</Button>} />
        <div className="grid gap-3 p-5 sm:grid-cols-2">
          <Field label={t('Audience', 'Audience')}><Select value={f.audience} onChange={(e) => setF({ ...f, audience: e.target.value as Audience })}>{AUDIENCES.map((a) => <option key={a.id} value={a.id}>{t(a.en, a.fr)} ({reach[a.id] ?? '…'})</option>)}</Select></Field>
          <Field label={t('Type', 'Type')}>
            <Select value={staff ? 'notice' : f.kind} disabled={staff} onChange={(e) => setF({ ...f, kind: e.target.value as Broadcast['kind'] })}>
              <option value="promo">{t('Promotion (marketing consent only)', 'Promotion (clients consentants)')}</option>
              <option value="notice">{t('Service notice (everyone)', 'Annonce de service (tous)')}</option>
            </Select>
          </Field>
          <Field label={t('When', 'Quand')}>
            <Select value={f.when} onChange={(e) => setF({ ...f, when: e.target.value })}>
              <option value="now">{t('Send now', 'Maintenant')}</option>
              <option value="later">{t('At a set time…', 'À une heure précise…')}</option>
              {!apiMode && <option value="best">{t('Best time (AI: Thu 18:30)', 'Meilleur moment (IA : jeu. 18h30)')}</option>}
            </Select>
          </Field>
          {f.when === 'later' && (
            <Field label={t('Date and time', 'Date et heure')}><Input type="datetime-local" value={f.at} min={localInput(new Date())} onChange={(e) => setF({ ...f, at: e.target.value })} /></Field>
          )}
          <Field label={t('Title', 'Titre')} className="sm:col-span-2"><Input value={f.title} maxLength={120} onChange={(e) => setF({ ...f, title: e.target.value })} /></Field>
          <Field label={t('Message', 'Message')} className="sm:col-span-2" hint={!staff && ch.includes('sms') ? t(`${f.title.length + f.body.length} chars · ${smsParts} SMS part(s) per recipient`, `${f.title.length + f.body.length} car. · ${smsParts} SMS par destinataire`) : undefined}><Textarea value={f.body} maxLength={1000} onChange={(e) => setF({ ...f, body: e.target.value })} /></Field>
          {staff ? (
            <p className="text-[11px] text-muted sm:col-span-2">{t('Staff get it as a notice in the app.', 'Le personnel la reçoit comme notification dans l’application.')}</p>
          ) : (
            <div className="sm:col-span-2">
              <p className="mb-2 text-xs font-semibold text-muted">{t('Channels — each guest gets one message, on the first they accept', 'Canaux — un seul message par client, sur le premier qu’il accepte')}</p>
              <div className="flex flex-wrap gap-1.5">{CH.map((c) => <Chip key={c.id} active={ch.includes(c.id)} onClick={() => setCh(ch.includes(c.id) ? ch.filter((x) => x !== c.id) : [...ch, c.id])}>{ch.includes(c.id) && <span className="tabular text-[10px] font-bold">{ch.indexOf(c.id) + 1}</span>}<c.icon className="size-3.5" /> {t(c.en, c.fr)}</Chip>)}</div>
            </div>
          )}
          <div className="flex items-center justify-between gap-3 sm:col-span-2">
            <p className="text-[11px] text-muted">
              {staff ? '' : f.kind === 'promo'
                ? t('Only guests who accept promotions receive it. Blacklisted guests never do.', 'Seuls les clients qui acceptent les promotions la reçoivent. Jamais les clients sur liste noire.')
                : t('Goes to every guest of the audience, on the channels they accept for booking messages.', 'Va à tous les clients de l’audience, sur les canaux acceptés pour les messages de réservation.')}
            </p>
            <Button disabled={!ready || busy} onClick={send}><Send /> {f.when === 'now' ? t('Send', 'Envoyer') : t('Schedule', 'Programmer')}</Button>
          </div>
        </div>
      </Card>
      <div>
        <p className="mb-2 text-xs font-semibold text-muted">{t('Preview', 'Aperçu')}</p>
        <div className="mx-auto w-[260px] rounded-[36px] border-[6px] border-forest-900 bg-forest-950 p-3 shadow-pop">
          <div className="mx-auto mb-3 h-1.5 w-16 rounded-full bg-cream-100/20" />
          <div className="rounded-2xl bg-[#e7ffd9] p-3 text-[12px] leading-snug text-[#111] shadow">
            <p className="font-bold">{f.title || t('Your title', 'Votre titre')}</p>
            <p className="mt-1 whitespace-pre-line">{f.body || t('Your message appears here…', 'Votre message apparaît ici…')}</p>
            <p className="mt-1 text-right text-[10px] text-black/50">{fmtDate(new Date(), lang, 'HH:mm')} ✓✓</p>
          </div>
          <p className="mt-3 text-center text-[10px] text-cream-100/50">Auberge Le Philo · WhatsApp</p>
        </div>
      </div>
      <Card className="xl:col-span-2">
        <CardHeader icon={<Send />} title={t('Broadcast history', 'Historique des diffusions')} />
        <div className="overflow-x-auto p-3">
          <table className="w-full min-w-[720px] text-[13px]">
            <thead><tr><th className={th}>{t('Date', 'Date')}</th><th className={th}>{t('Title', 'Titre')}</th><th className={th}>{t('Channels', 'Canaux')}</th><th className={th}>{t('Audience', 'Audience')}</th><th className={th}>{t('Status', 'Statut')}</th><th className={cn(th, 'text-right')}>{t('Recipients', 'Destinataires')}</th><th className={cn(th, 'text-right')}>{t('Delivered', 'Remis')}</th><th className={th} /></tr></thead>
            <tbody>
              {broadcastPage.items.map((b) => (
                <tr key={b.id} className="border-t">
                  <td className={cn(td, 'text-muted')}>{fmtDate(b.status === 'scheduled' && b.scheduledAt ? b.scheduledAt : b.at, lang, 'd MMM HH:mm')}</td>
                  <td className={cn(td, 'font-semibold text-foreground')}>{b.title}<span className="block text-[11px] font-normal text-muted">{b.kind === 'promo' ? t('Promotion', 'Promotion') : t('Notice', 'Annonce')} · {b.by}</span></td>
                  <td className={td}><div className="flex gap-1">{b.channels.length ? b.channels.map((c) => <Badge key={c} tone="neutral">{c}</Badge>) : <Badge tone="neutral">{t('in-app', 'in-app')}</Badge>}</div></td>
                  <td className={cn(td, 'text-muted')}>{audienceText(b.audience)}</td>
                  <td className={td}><Badge tone={STATUS_TONE[b.status]}>{t(STATUS_TEXT[b.status].en, STATUS_TEXT[b.status].fr)}</Badge></td>
                  <td className={cn(td, 'text-right tabular')}>{b.status === 'sent' || b.status === 'sending' ? b.sent : '—'}</td>
                  <td className={cn(td, 'text-right tabular')}>{b.status === 'sent' ? <>{b.delivered}{b.failed > 0 && <span className="block text-[11px] text-bad">{t(`${b.failed} failed`, `${b.failed} en échec`)}</span>}</> : '—'}</td>
                  <td className={cn(td, 'text-right')}>{b.status === 'scheduled' && <Button size="sm" variant="ghost" onClick={() => cancel(b)}>{t('Cancel', 'Annuler')}</Button>}</td>
                </tr>
              ))}
              {!store.broadcasts.length && <tr><td colSpan={8} className="py-8 text-center text-sm text-muted">{t('No broadcasts yet.', 'Aucune diffusion pour l’instant.')}</td></tr>}
            </tbody>
          </table>
        </div>
        <Pager paged={broadcastPage} />
      </Card>
    </div>
  );
}

/** "yyyy-MM-ddTHH:mm" in local time, for datetime-local inputs. */
function localInput(d: Date) {
  const p = (n: number) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}T${p(d.getHours())}:${p(d.getMinutes())}`;
}

function nextThursday1830() {
  const d = new Date();
  d.setDate(d.getDate() + ((4 - d.getDay() + 7) % 7 || 7));
  d.setHours(18, 30, 0, 0);
  return d;
}

function Automations() {
  const { t } = useLanguage();
  const store = useStore();
  const toggle = async (r: AutoRule, on: boolean) => {
    if (await store.dispatch({ type: 'rule', id: r.id, on })) toast(on ? t('Automation on', 'Automatisation activée') : t('Automation paused', 'Automatisation suspendue'));
  };
  const channel = async (r: AutoRule, c: Channel) => {
    const next = r.channels.includes(c) ? r.channels.filter((x) => x !== c) : [...r.channels, c];
    if (!next.length) return void toast.error(t('Keep at least one channel', 'Gardez au moins un canal'));
    if (await store.dispatch({ type: 'rule', id: r.id, channels: next })) toast(t('Channels saved', 'Canaux enregistrés'));
  };
  return (
    <div className="grid gap-5 xl:grid-cols-[1fr_340px]">
      <Card>
        <CardHeader icon={<Zap />} title={t('Automated guest messages', 'Messages automatiques')} subtitle={t('One message per guest, in their language, on the first channel they accept (numbers show the order). Sent between 07:00 and 21:00.', 'Un message par client, dans sa langue, sur le premier canal accepté (les numéros montrent l’ordre). Envoyés entre 7h et 21h.')} />
        <div className="space-y-2 p-5">
          {store.rules.map((r) => (
            <div key={r.id} className={cn('flex flex-wrap items-center gap-3 rounded-xl border p-3', !r.on && 'opacity-60')}>
              <div className="min-w-0 flex-1">
                <p className="text-sm font-semibold text-foreground">{t(r.en, r.fr)}</p>
                <p className="text-[11px] text-muted">{t(r.when.en, r.when.fr)} · {t(`${r.sent30} sent in 30 days`, `${r.sent30} envoyés en 30 jours`)}</p>
              </div>
              <div className="flex flex-wrap gap-1">
                {CH.map((c) => (
                  <Chip key={c.id} active={r.channels.includes(c.id)} onClick={() => channel(r, c.id)}>
                    {r.channels.includes(c.id) && <span className="tabular text-[10px] font-bold">{r.channels.indexOf(c.id) + 1}</span>}<c.icon className="size-3.5" /> {t(c.en, c.fr)}
                  </Chip>
                ))}
              </div>
              <Switch on={r.on} label={r.en} onChange={(v) => toggle(r, v)} />
            </div>
          ))}
          {!store.rules.length && <p className="py-8 text-center text-sm text-muted">{t('Loading…', 'Chargement…')}</p>}
        </div>
      </Card>
      <Integrations />
    </div>
  );
}

const CHANNEL_NAME: Record<string, { en: string; fr: string }> = {
  email: { en: 'Email', fr: 'Email' },
  sms: { en: 'SMS gateway', fr: 'Passerelle SMS' },
  whatsapp: { en: 'WhatsApp', fr: 'WhatsApp' },
};

/** API mode: what each channel really uses and how sending went over 30 days. Mock mode: the demo list. */
function Integrations() {
  const { t } = useLanguage();
  const fail = useApiError();
  const [status, setStatus] = useState<MessagingStatusDto | null>(null);
  useEffect(() => {
    if (apiMode) api<MessagingStatusDto>('/messaging/status').then(setStatus).catch(fail);
  }, [fail]);
  if (apiMode) {
    return (
      <Card>
        <CardHeader icon={<Plug />} title={t('Integrations', 'Intégrations')} subtitle={t('Last 30 days', '30 derniers jours')} />
        <div className="space-y-2 p-5">
          {!status && <p className="text-xs text-muted">{t('Loading…', 'Chargement…')}</p>}
          {status?.channels.map((c) => {
            const name = CHANNEL_NAME[c.channel];
            const tone = c.failed30 > 0 ? 'bad' : c.live ? 'ok' : 'warn';
            return (
              <div key={c.channel} className="flex items-center gap-3 rounded-xl border px-3 py-2.5">
                <span className={cn('size-2.5 rounded-full', tone === 'ok' ? 'bg-ok' : tone === 'bad' ? 'bg-bad' : 'bg-warn')} />
                <div className="min-w-0 flex-1">
                  <p className="text-[13px] font-semibold text-foreground">{t(name.en, name.fr)}</p>
                  <p className="truncate text-[11px] text-muted">
                    {c.live ? c.provider.toUpperCase() : t('Test mode: written to the server log', 'Mode test : écrit dans le journal du serveur')} · {t(`${c.sent30} sent`, `${c.sent30} envoyés`)}
                    {c.failed30 > 0 && ` · ${t(`${c.failed30} failed`, `${c.failed30} en échec`)}`}
                  </p>
                  {c.lastError && c.failed30 > 0 && <p className="truncate text-[11px] text-bad">{c.lastError}</p>}
                </div>
                <Badge tone={tone}>{c.live ? t('Connected', 'Connecté') : t('Test mode', 'Mode test')}</Badge>
              </div>
            );
          })}
          {status && (
            <div className="flex items-center gap-3 rounded-xl border px-3 py-2.5">
              <span className="size-2.5 rounded-full bg-ok" />
              <div className="min-w-0 flex-1">
                <p className="text-[13px] font-semibold text-foreground">{t('In-app (live)', 'In-app (en direct)')}</p>
                <p className="truncate text-[11px] text-muted">{t(`${status.liveConnections} open page(s)`, `${status.liveConnections} page(s) ouverte(s)`)}</p>
              </div>
              <Badge tone="ok">{t('Connected', 'Connecté')}</Badge>
            </div>
          )}
        </div>
      </Card>
    );
  }
  return (
      <Card>
        <CardHeader icon={<Plug />} title={t('Integrations', 'Intégrations')} />
        <div className="space-y-2 p-5">
          {integrations.map((i) => (
            <div key={i.id} className="flex items-center gap-3 rounded-xl border px-3 py-2.5">
              <span className={cn('size-2.5 rounded-full', i.ok ? 'bg-ok' : 'bg-bad')} />
              <div className="min-w-0 flex-1"><p className="text-[13px] font-semibold text-foreground">{t(i.en, i.fr)}</p><p className="truncate text-[11px] text-muted">{i.detail}</p></div>
              <Badge tone={i.ok ? 'ok' : 'bad'}>{i.ok ? t('Connected', 'Connecté') : t('Offline', 'Hors ligne')}</Badge>
            </div>
          ))}
          <Button size="sm" variant="outline" className="w-full" onClick={() => toast.success(t('Test message sent to +241 074 10 60 80', 'Message test envoyé au +241 074 10 60 80'))}>{t('Send test message', 'Envoyer un test')}</Button>
        </div>
      </Card>
  );
}

function GuestPrefs() {
  const { t } = useLanguage();
  return (
    <Card>
      <CardHeader icon={<Settings2 />} title={t('How we contact you', 'Comment vous contacter')} subtitle={t('You can change this anytime', 'Modifiable à tout moment')} />
      <div className="p-3"><ContactPrefsTable path="/me/notification-prefs" /></div>
    </Card>
  );
}

export default function NotificationsPage() {
  const { t } = useLanguage();
  const { session } = useSession();
  const canBroadcast = session?.role === 'manager' || session?.role === 'admin';
  const [tab, setTab] = useState<'center' | 'broadcast' | 'auto'>('center');
  if (session?.role === 'guest')
    return (
      <AppShell title={t('Notifications', 'Notifications')}>
        <GuestPrefs />
      </AppShell>
    );
  return (
    <AppShell
      title={t('Notifications & communication', 'Notifications & communication')}
      subtitle={t('Alerts for your role, guest messaging and automations', 'Alertes de votre rôle, messages clients et automatisations')}
      actions={canBroadcast ? <Segmented value={tab} onChange={setTab} options={[{ value: 'center', label: t('Inbox', 'Boîte') }, { value: 'broadcast', label: t('Broadcast', 'Diffusion') }, { value: 'auto', label: t('Automations', 'Automatisations') }]} /> : undefined}
    >
      {tab === 'center' && <Center />}
      {tab === 'broadcast' && canBroadcast && <Composer />}
      {tab === 'auto' && canBroadcast && <Automations />}
    </AppShell>
  );
}
