// API mode: the staff side of the Assistant page — the live inbox where the reception takes a chat over,
// the FAQ Philo answers from, the questions it couldn't answer, and the numbers.
import { useCallback, useEffect, useState } from 'react';
import { formatDistanceToNowStrict } from 'date-fns';
import { enGB, fr } from 'date-fns/locale';
import { BookOpen, Bot, CheckCircle2, Headset, HelpCircle, MessageSquareText, Pencil, Plus, Send, Trash2, Undo2, XCircle } from 'lucide-react';
import { toast } from 'sonner';
import { Button } from '@/components/ui/button';
import { Card, CardHeader } from '@/components/ui/card';
import { Badge } from '@/components/ui/badge';
import { Avatar } from '@/components/ui/misc';
import { Chip, Field, Input, Stat, Textarea } from '@/components/ui/form';
import { useLanguage } from '@/context/LanguageContext';
import { useSession } from '@/context/SessionContext';
import { useStore } from '@/data/store';
import { useApiError } from '@/api/errors';
import { CHANGE_EVENT } from '@/api/live';
import type { LiveTopic } from '@/api/types';
import {
  addFaq,
  assistantStats,
  closeChat,
  deleteFaq,
  getChat,
  inbox,
  listFaq,
  listUnanswered,
  releaseChat,
  replyChat,
  resolveUnanswered,
  takeChat,
  TOPIC_LABEL,
  updateFaq,
  type AssistantStats,
  type ChatStatus,
  type ConversationDto,
  type FaqDto,
  type FaqInput,
  type InboxRow,
  type Unanswered,
} from '@/api/assistant';
import { cn, fcfa } from '@/lib/utils';

/** Loads with `load` and again whenever the server says assistant data changed. */
function useAssistant<T>(load: (() => Promise<T>) | null, deps: unknown[] = []): { data?: T; reload: () => void } {
  const [data, setData] = useState<T>();
  const fail = useApiError();
  const reload = useCallback(() => {
    if (!load) return;
    load().then(setData).catch(fail);
  }, deps); // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => {
    reload();
    const onChange = (e: Event) => {
      const topics = (e as CustomEvent<LiveTopic[]>).detail;
      if (!topics.length || topics.includes('assistant')) reload();
    };
    window.addEventListener(CHANGE_EVENT, onChange);
    return () => window.removeEventListener(CHANGE_EVENT, onChange);
  }, [reload]);
  return { data, reload };
}

const topic = (k: string | null) => TOPIC_LABEL[k ?? 'other'] ?? TOPIC_LABEL.other;
const tone: Record<ChatStatus, 'bad' | 'gold' | 'ai' | 'ok'> = { waiting: 'bad', staff: 'gold', ai: 'ai', closed: 'ok' };

function StatusBadge({ status }: { status: ChatStatus }) {
  const { t } = useLanguage();
  const label = { waiting: t('Needs a person', 'Attend une personne'), staff: t('Reception replying', 'Réception en ligne'), ai: t('Philo', 'Philo'), closed: t('Closed', 'Clôturée') }[status];
  return <Badge tone={tone[status]}>{label}</Badge>;
}

export function useCanEditAssistant() {
  const { session } = useSession();
  const store = useStore();
  return !!session && session.role !== 'guest' && store.permissions[session.role]?.assistant === 'edit';
}

// ── Stats ──────────────────────────────────────────────────────────────────

export function LiveStats() {
  const { t } = useLanguage();
  const { data: s } = useAssistant<AssistantStats>(() => assistantStats(7));
  const rated = s ? s.up + s.down : 0;
  return (
    <div className="mb-5 grid grid-cols-2 gap-3 lg:grid-cols-4">
      <Stat label={t('Chats · 7 days', 'Conversations · 7 j')} value={s?.conversations ?? '—'} sub={t('guests and visitors', 'clients et visiteurs')} />
      <Stat label={t('Handed to the reception', 'Transmises à la réception')} value={s ? `${s.escalationRate}%` : '—'} sub={s ? t(`${s.escalated} chat(s)`, `${s.escalated} conversation(s)`) : undefined} tone={s && s.escalationRate > 30 ? 'warn' : undefined} />
      <Stat label={t('Satisfaction', 'Satisfaction')} value={rated ? `${Math.round((100 * (s?.up ?? 0)) / rated)}%` : '—'} sub={t(`${rated} rated replies`, `${rated} réponses notées`)} tone={rated && (s?.up ?? 0) / rated >= 0.8 ? 'ok' : undefined} />
      <Stat label={t('Philo replies', 'Réponses de Philo')} value={s?.aiReplies ?? '—'} sub={s ? t(`${s.unanswered} question(s) to answer`, `${s.unanswered} question(s) à compléter`) : undefined} tone={s?.unanswered ? 'warn' : undefined} />
    </div>
  );
}

export function useWaitingCount() {
  const { data } = useAssistant<InboxRow[]>(inbox);
  return data?.filter((x) => x.status === 'waiting').length ?? 0;
}

// ── Inbox ──────────────────────────────────────────────────────────────────

export function LiveInbox() {
  const { t, lang } = useLanguage();
  const { session } = useSession();
  const fail = useApiError();
  const canEdit = useCanEditAssistant();
  const { data: rows = [] } = useAssistant<InboxRow[]>(inbox);
  const [filter, setFilter] = useState<'active' | 'ai' | 'closed' | 'all'>('active');
  const [sel, setSel] = useState<string | null>(null);
  const [reply, setReply] = useState('');
  const [busy, setBusy] = useState(false);
  const loc = lang === 'fr' ? fr : enGB;

  const matches = (r: InboxRow) => filter === 'all' || (filter === 'active' ? r.status === 'waiting' || r.status === 'staff' : r.status === filter);
  const shown = rows.filter(matches);
  const current = sel ?? shown[0]?.id ?? null;
  const { data: conv } = useAssistant<ConversationDto>(current ? () => getChat(current) : null, [current]);
  const mine = conv?.status === 'staff' && conv.assignedName === session?.name;

  const act = async (fn: () => Promise<unknown>, ok?: string) => {
    setBusy(true);
    try {
      await fn();
      if (ok) toast.success(ok);
    } catch (err) {
      fail(err);
    } finally {
      setBusy(false);
    }
  };

  const counts = {
    active: rows.filter((r) => r.status === 'waiting' || r.status === 'staff').length,
    ai: rows.filter((r) => r.status === 'ai').length,
    closed: rows.filter((r) => r.status === 'closed').length,
    all: rows.length,
  };
  const name = (r: { guestName: string | null; audience: string }) => r.guestName ?? (r.audience === 'visitor' ? t('Website visitor', 'Visiteur du site') : t('Guest', 'Client'));

  return (
    <div className="grid gap-5 xl:grid-cols-[340px_1fr]">
      <Card className="overflow-hidden">
        <div className="flex flex-wrap gap-1 border-b p-3">
          {(['active', 'ai', 'closed', 'all'] as const).map((k) => (
            <Chip key={k} active={filter === k} onClick={() => { setFilter(k); setSel(null); }}>
              {k === 'active' ? t('Needs the reception', 'Pour la réception') : k === 'ai' ? t('With Philo', 'Avec Philo') : k === 'closed' ? t('Closed', 'Clôturées') : t('All · 7 days', 'Toutes · 7 j')} <span className="opacity-60">{counts[k]}</span>
            </Chip>
          ))}
        </div>
        <div className="max-h-[560px] overflow-y-auto p-2 scrollbar-thin">
          {shown.map((r) => (
            <button key={r.id} onClick={() => setSel(r.id)} className={cn('flex w-full gap-3 rounded-xl px-3 py-2.5 text-left', current === r.id ? 'bg-accent-soft' : 'hover:bg-surface-2')}>
              <Avatar name={name(r)} size={32} />
              <div className="min-w-0 flex-1">
                <div className="flex items-center justify-between gap-2">
                  <span className="truncate text-[13px] font-semibold text-foreground">{name(r)}</span>
                  <span className="shrink-0 text-[10px] text-muted">{formatDistanceToNowStrict(new Date(r.updatedAt), { locale: loc })}</span>
                </div>
                <p className="truncate text-[11px] text-muted">{t(topic(r.topic).en, topic(r.topic).fr)} · {r.lang.toUpperCase()}{r.assignedName ? ` · ${r.assignedName}` : ''}</p>
                {r.lastText && <p className="truncate text-[11px] text-foreground/80">{r.lastAuthor === 'PERSON' ? '' : r.lastAuthor === 'AI' ? 'Philo : ' : `${t('Reception', 'Réception')} : `}{r.lastText}</p>}
              </div>
              <span className={cn('mt-1.5 size-2 shrink-0 rounded-full', r.status === 'waiting' ? 'bg-bad' : r.status === 'staff' ? 'bg-gold-500' : r.status === 'ai' ? 'bg-ai' : 'bg-ok')} />
            </button>
          ))}
          {!shown.length && <p className="p-6 text-center text-xs text-muted">{filter === 'active' ? t('Nobody is waiting for the reception.', 'Personne n’attend la réception.') : t('No conversations.', 'Aucune conversation.')}</p>}
        </div>
      </Card>

      {conv && conv.id === current ? (
        <Card className="flex h-[620px] flex-col overflow-hidden">
          <div className="flex flex-wrap items-center justify-between gap-2 border-b px-5 py-3">
            <div>
              <p className="font-bold text-foreground">{name(conv)}</p>
              <p className="text-[11px] text-muted">{t(topic(conv.topic).en, topic(conv.topic).fr)} · {t('Website chat', 'Chat du site')} · {conv.lang.toUpperCase()}</p>
            </div>
            <div className="flex flex-wrap items-center gap-2">
              <StatusBadge status={conv.status} />
              {canEdit && conv.status !== 'staff' && conv.status !== 'closed' && (
                <Button size="sm" disabled={busy} onClick={() => act(() => takeChat(conv.id), t('You’re in the chat — Philo stays quiet', 'Vous êtes dans la conversation — Philo reste en retrait'))}><Headset /> {t('Take over', 'Prendre la main')}</Button>
              )}
              {canEdit && conv.status === 'staff' && (
                <Button size="sm" variant="outline" disabled={busy} onClick={() => act(() => releaseChat(conv.id), t('Handed back to Philo', 'Rendue à Philo'))}><Undo2 /> {t('Hand back to Philo', 'Rendre à Philo')}</Button>
              )}
              {canEdit && conv.status !== 'closed' && (
                <Button size="sm" variant="outline" disabled={busy} onClick={() => act(() => closeChat(conv.id), t('Conversation closed', 'Conversation clôturée'))}><CheckCircle2 /> {t('Close', 'Clôturer')}</Button>
              )}
            </div>
          </div>
          <div className="min-h-0 flex-1 space-y-3 overflow-y-auto p-5 scrollbar-thin">
            {conv.messages.map((m) => {
              if (m.author === 'event') {
                const e = m.cards.find((c) => c.kind === 'event');
                return (
                  <div key={m.id} className="flex items-center gap-2 text-[11px] text-muted">
                    <span className="h-px flex-1 bg-line-strong" />
                    {e && e.kind === 'event' ? t(e.en, e.fr) : m.text}
                    <span className="h-px flex-1 bg-line-strong" />
                  </div>
                );
              }
              const proposals = m.cards.filter((c) => c.kind === 'booking' || c.kind === 'cancellation');
              return (
                <div key={m.id} className={cn('flex gap-2', m.author === 'person' ? '' : 'justify-end')}>
                  <div className={cn('max-w-[75%] whitespace-pre-line rounded-2xl px-4 py-2.5 text-[13px]', m.author === 'person' ? 'rounded-tl-md border bg-surface-2 text-foreground' : m.author === 'ai' ? 'rounded-br-md bg-ai-soft text-foreground' : 'rounded-br-md bg-primary text-primary-foreground')}>
                    <p className="mb-0.5 text-[10px] font-bold uppercase tracking-wider opacity-60">
                      {m.author === 'person' ? name(conv) : m.author === 'ai' ? 'Philo AI' : m.staffName ?? t('Reception', 'Réception')}
                      {m.rating === 1 && ' · 👍'}
                      {m.rating === -1 && ' · 👎'}
                    </p>
                    {m.text.replace(/\*\*/g, '')}
                    {proposals.map((c) => {
                      if (c.kind !== 'booking' && c.kind !== 'cancellation') return null;
                      const st = conv.proposals[c.id]?.state ?? 'open';
                      return (
                        <p key={c.id} className="mt-2 rounded-lg border bg-surface px-2.5 py-1.5 text-[11px] text-foreground">
                          {c.kind === 'booking' ? t(`Proposed: ${c.roomType}, ${c.checkIn} → ${c.checkOut}, ${fcfa(c.total)}`, `Proposé : ${c.roomType}, ${c.checkIn} → ${c.checkOut}, ${fcfa(c.total)}`) : t(`Proposed: cancel ${c.ref}`, `Proposé : annuler ${c.ref}`)}
                          {' · '}
                          <strong>{{ open: t('not confirmed', 'non confirmé'), expired: t('expired', 'expiré'), booked: t(`booked ${conv.proposals[c.id]?.ref ?? ''}`, `réservé ${conv.proposals[c.id]?.ref ?? ''}`), cancelled: t('cancelled', 'annulé') }[st]}</strong>
                        </p>
                      );
                    })}
                  </div>
                </div>
              );
            })}
          </div>
          {canEdit && conv.status !== 'closed' && (
            <form
              className="flex gap-2 border-t p-3"
              onSubmit={(e) => {
                e.preventDefault();
                if (!reply.trim()) return;
                const text = reply;
                setReply('');
                act(() => replyChat(conv.id, text));
              }}
            >
              <Input value={reply} onChange={(e) => setReply(e.target.value)} placeholder={mine ? t('Reply to the guest…', 'Répondre au client…') : t('Replying takes the chat over from Philo…', 'Répondre reprend la conversation à Philo…')} />
              <Button type="submit" disabled={!reply.trim() || busy}><Send /></Button>
            </form>
          )}
        </Card>
      ) : (
        <Card className="grid h-[620px] place-items-center text-sm text-muted"><span className="flex items-center gap-2"><Bot className="size-4" /> {t('Choose a conversation', 'Choisissez une conversation')}</span></Card>
      )}
    </div>
  );
}

// ── Knowledge: the FAQ and what Philo couldn't answer ──────────────────────

const EMPTY: FaqInput = { questionEn: '', answerEn: '', questionFr: '', answerFr: '' };

function FaqForm({ initial, onSave, onCancel, saving }: { initial: FaqInput; onSave: (f: FaqInput) => void; onCancel?: () => void; saving: boolean }) {
  const { t } = useLanguage();
  const [f, setF] = useState(initial);
  useEffect(() => setF(initial), [initial]);
  const complete = f.questionEn.trim() && f.answerEn.trim() && f.questionFr.trim() && f.answerFr.trim();
  return (
    <div className="grid gap-3 md:grid-cols-2">
      <Field label={t('Question (English)', 'Question (anglais)')}><Input value={f.questionEn} onChange={(e) => setF({ ...f, questionEn: e.target.value })} /></Field>
      <Field label={t('Question (French)', 'Question (français)')}><Input value={f.questionFr} onChange={(e) => setF({ ...f, questionFr: e.target.value })} /></Field>
      <Field label={t('Answer (English)', 'Réponse (anglais)')}><Textarea value={f.answerEn} onChange={(e) => setF({ ...f, answerEn: e.target.value })} className="min-h-[70px]" /></Field>
      <Field label={t('Answer (French)', 'Réponse (français)')}><Textarea value={f.answerFr} onChange={(e) => setF({ ...f, answerFr: e.target.value })} className="min-h-[70px]" /></Field>
      <div className="flex gap-2 md:col-span-2">
        <Button size="sm" disabled={!complete || saving} onClick={() => onSave(f)}>{t('Save', 'Enregistrer')}</Button>
        {onCancel && <Button size="sm" variant="outline" onClick={onCancel}>{t('Cancel', 'Annuler')}</Button>}
      </div>
    </div>
  );
}

export function LiveKnowledge() {
  const { t, lang } = useLanguage();
  const fail = useApiError();
  const canEdit = useCanEditAssistant();
  const { data: faq = [] } = useAssistant<FaqDto[]>(listFaq);
  const { data: open = [] } = useAssistant<Unanswered[]>(listUnanswered);
  const { data: stats } = useAssistant<AssistantStats>(() => assistantStats(7));
  const [editing, setEditing] = useState<string | null>(null);
  const [draft, setDraft] = useState<FaqInput | null>(null);
  const [answering, setAnswering] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);
  const loc = lang === 'fr' ? fr : enGB;

  const save = async (fn: () => Promise<unknown>, after: () => void) => {
    setSaving(true);
    try {
      await fn();
      after();
      toast.success(t('Saved — Philo uses it from the next message', 'Enregistré — Philo l’utilise dès le prochain message'));
    } catch (err) {
      fail(err);
    } finally {
      setSaving(false);
    }
  };
  const max = Math.max(1, ...(stats?.topics.map((x) => x.count) ?? [1]));

  return (
    <div className="grid gap-5 xl:grid-cols-[1fr_340px]">
      <Card>
        <CardHeader
          icon={<BookOpen />}
          title={t('FAQ & policies Philo answers from', 'FAQ & règles utilisées par Philo')}
          subtitle={t('Sent to Claude with every conversation · values marked in the README are still to confirm', 'Envoyées à Claude avec chaque conversation · les valeurs signalées dans le README restent à confirmer')}
          action={canEdit && !draft ? <Button size="sm" variant="outline" onClick={() => { setDraft(EMPTY); setAnswering(null); }}><Plus /> {t('Add', 'Ajouter')}</Button> : undefined}
        />
        <div className="space-y-2 p-5">
          {draft && (
            <div className="rounded-xl border border-ai/40 bg-ai-soft/40 p-3">
              <FaqForm
                initial={draft}
                saving={saving}
                onCancel={() => { setDraft(null); setAnswering(null); }}
                onSave={(f) => save(async () => { await addFaq(f); if (answering) await resolveUnanswered(answering); }, () => { setDraft(null); setAnswering(null); })}
              />
            </div>
          )}
          {faq.map((f) =>
            editing === f.id ? (
              <div key={f.id} className="rounded-xl border p-3">
                <FaqForm initial={f} saving={saving} onCancel={() => setEditing(null)} onSave={(x) => save(() => updateFaq(f.id, x), () => setEditing(null))} />
              </div>
            ) : (
              <div key={f.id} className="group rounded-xl border p-3">
                <div className="flex items-start justify-between gap-2">
                  <p className="text-sm font-semibold text-foreground">{t(f.questionEn, f.questionFr)}</p>
                  {canEdit && (
                    <div className="flex shrink-0 gap-1 opacity-60 group-hover:opacity-100">
                      <button onClick={() => setEditing(f.id)} className="rounded p-1 text-muted hover:text-foreground" aria-label={t('Edit', 'Modifier')}><Pencil className="size-3.5" /></button>
                      <button onClick={() => { if (window.confirm(t('Delete this entry?', 'Supprimer cette entrée ?'))) save(() => deleteFaq(f.id), () => undefined); }} className="rounded p-1 text-muted hover:text-bad" aria-label={t('Delete', 'Supprimer')}><Trash2 className="size-3.5" /></button>
                    </div>
                  )}
                </div>
                <p className="mt-1 text-[13px] text-muted">{t(f.answerEn, f.answerFr)}</p>
                {f.updatedBy && <p className="mt-1 text-[10px] text-muted">{t(`Updated by ${f.updatedBy}`, `Modifiée par ${f.updatedBy}`)} · {formatDistanceToNowStrict(new Date(f.updatedAt), { locale: loc, addSuffix: true })}</p>}
              </div>
            ),
          )}
        </div>
      </Card>
      <div className="space-y-5">
        <Card>
          <CardHeader icon={<HelpCircle />} title={t('Questions Philo couldn’t answer', 'Questions sans réponse')} subtitle={t('Add the answer to the FAQ, or dismiss', 'Ajoutez la réponse à la FAQ, ou ignorez')} />
          <div className="space-y-2 p-5">
            {open.map((q) => (
              <div key={q.id} className="rounded-xl border border-warn/40 bg-warn-soft/40 p-3">
                <p className="text-[13px] text-foreground">“{q.question}”</p>
                <p className="mt-0.5 text-[10px] text-muted">{q.lang.toUpperCase()} · {formatDistanceToNowStrict(new Date(q.at), { locale: loc, addSuffix: true })}</p>
                {canEdit && (
                  <div className="mt-2 flex gap-1.5">
                    <Button size="sm" variant="outline" onClick={() => { setDraft(q.lang.toLowerCase() === 'fr' ? { ...EMPTY, questionFr: q.question } : { ...EMPTY, questionEn: q.question }); setAnswering(q.id); }}><Plus /> {t('Answer', 'Répondre')}</Button>
                    <Button size="sm" variant="ghost" onClick={() => save(() => resolveUnanswered(q.id), () => undefined)}><XCircle /> {t('Dismiss', 'Ignorer')}</Button>
                  </div>
                )}
              </div>
            ))}
            {!open.length && <p className="text-center text-xs text-muted">{t('Nothing left unanswered.', 'Aucune question en attente.')}</p>}
          </div>
        </Card>
        <Card>
          <CardHeader icon={<MessageSquareText />} title={t('Top topics · 7 days', 'Sujets principaux · 7 jours')} />
          <div className="space-y-2.5 p-5">
            {(stats?.topics ?? []).map((x) => (
              <div key={x.topic} className="flex items-center gap-3 text-xs">
                <span className="w-32 truncate font-semibold text-foreground">{t(topic(x.topic).en, topic(x.topic).fr)}</span>
                <div className="h-2 flex-1 overflow-hidden rounded-full bg-surface-2"><div className="h-full rounded-full bg-[var(--series-1)]" style={{ width: `${(x.count / max) * 100}%` }} /></div>
                <span className="w-6 text-right tabular text-muted">{x.count}</span>
              </div>
            ))}
            {!stats?.topics.length && <p className="text-center text-xs text-muted">{t('No conversations this week yet.', 'Pas encore de conversation cette semaine.')}</p>}
          </div>
        </Card>
      </div>
    </div>
  );
}
