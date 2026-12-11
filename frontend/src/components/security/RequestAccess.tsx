import { useState } from 'react';
import { Link } from 'react-router';
import { KeyRound, Lock, Send, Undo2 } from 'lucide-react';
import { toast } from 'sonner';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Card } from '@/components/ui/card';
import { Dialog, DialogContent } from '@/components/ui/dialog';
import { Field, Input, Select, Textarea } from '@/components/ui/form';
import { useLanguage } from '@/context/LanguageContext';
import { useSession } from '@/context/SessionContext';
import { MODULES, type Module, type Perm } from '@/data/seed2';
import { fmtDate, today } from '@/lib/utils';
import { api } from '@/api/client';
import { useApiError } from '@/api/errors';
import { apiMode } from '@/api/mode';
import { useMyRequests, type AccessRequestDto } from '@/api/security';

const RANK: Record<Perm, number> = { none: 0, view: 1, edit: 2 };
const iso = (d: Date) => fmtDate(d, 'en', 'yyyy-MM-dd');

export const moduleLabel = (m: Module) => MODULES.find((x) => x.id === m) ?? { en: m, fr: m };

/** "Billing (edit) until Sun 14 Dec" in the page's language. */
export function useAccessLabel() {
  const { t, lang } = useLanguage();
  return (module: Module, level: 'view' | 'edit', until?: string | null) => {
    const m = moduleLabel(module);
    const l = level === 'edit' ? t('edit', 'modification') : t('view', 'lecture');
    const u = until ? t(` until ${fmtDate(new Date(`${until}T12:00`), lang, 'EEE d MMM')}`, ` jusqu’au ${fmtDate(new Date(`${until}T12:00`), lang, 'EEE d MMM')}`) : '';
    return `${t(m.en, m.fr)} (${l})${u}`;
  };
}

export function RequestStatus({ r }: { r: AccessRequestDto }) {
  const { t } = useLanguage();
  const map = {
    pending: { tone: 'warn', en: 'Waiting', fr: 'En attente' },
    approved: { tone: 'ok', en: 'Approved', fr: 'Acceptée' },
    denied: { tone: 'bad', en: 'Refused', fr: 'Refusée' },
    withdrawn: { tone: 'neutral', en: 'Withdrawn', fr: 'Retirée' },
  } as const;
  const s = map[r.status];
  return <Badge tone={s.tone}>{t(s.en, s.fr)}</Badge>;
}

/** Staff ask an administrator for more than their role gives (API mode). Lists their own requests too. */
export function RequestAccessDialog({ open, onOpenChange, module }: { open: boolean; onOpenChange: (v: boolean) => void; module?: Module }) {
  const { t, lang } = useLanguage();
  const { session } = useSession();
  const fail = useApiError();
  const label = useAccessLabel();
  const mine = useMyRequests(open && apiMode);
  const own = session?.permissions ?? {};
  // modules the person could get more of (never Security)
  const options = MODULES.filter((m) => m.id !== 'security' && RANK[own[m.id] ?? 'none'] < 2);
  const first = module && options.some((o) => o.id === module) ? module : options[0]?.id;
  const [f, setF] = useState<{ module?: Module; level: 'view' | 'edit'; reason: string; until: string }>({ level: 'view', reason: '', until: '' });
  const [busy, setBusy] = useState(false);
  const chosen = f.module ?? first;
  const current = chosen ? own[chosen] ?? 'none' : 'none';
  const level = current === 'view' ? 'edit' : f.level;

  const send = async () => {
    if (!chosen) return;
    setBusy(true);
    try {
      await api('/access-requests', { method: 'POST', body: { module: chosen, level, reason: f.reason.trim(), until: f.until || undefined } });
      toast.success(t('Request sent to the administrators', 'Demande envoyée aux administrateurs'));
      setF({ level: 'view', reason: '', until: '' });
      await mine.reload();
    } catch (e) {
      fail(e);
    } finally {
      setBusy(false);
    }
  };
  const withdraw = (id: string) =>
    api(`/access-requests/${id}`, { method: 'DELETE' })
      .then(() => mine.reload())
      .catch(fail);

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent title={t('Request access', 'Demander un accès')} description={t('An administrator approves or refuses it. Your role doesn’t change.', 'Un administrateur l’accepte ou la refuse. Votre rôle ne change pas.')}>
        <div className="space-y-4 overflow-y-auto p-6">
          {options.length === 0 ? (
            <p className="text-sm text-muted">{t('You already have every access you can ask for.', 'Vous avez déjà tous les accès que vous pouvez demander.')}</p>
          ) : (
            <div className="grid gap-3 sm:grid-cols-2">
              <Field label={t('Module', 'Module')}>
                <Select value={chosen} onChange={(e) => setF({ ...f, module: e.target.value as Module })}>
                  {options.map((m) => (
                    <option key={m.id} value={m.id}>{t(m.en, m.fr)}</option>
                  ))}
                </Select>
              </Field>
              <Field label={t('Access', 'Accès')} hint={current !== 'none' ? t(`Your role already gives view`, `Votre rôle donne déjà la lecture`) : undefined}>
                <Select value={level} onChange={(e) => setF({ ...f, level: e.target.value as 'view' | 'edit' })}>
                  {current === 'none' && <option value="view">{t('View', 'Lecture')}</option>}
                  <option value="edit">{t('Edit', 'Modification')}</option>
                </Select>
              </Field>
              <Field label={t('Why do you need it?', 'Pourquoi en avez-vous besoin ?')} className="sm:col-span-2">
                <Textarea rows={2} maxLength={200} value={f.reason} onChange={(e) => setF({ ...f, reason: e.target.value })} placeholder={t('e.g. evening check-outs this week', 'ex. les départs du soir cette semaine')} />
              </Field>
              <Field label={t('Until (optional)', 'Jusqu’au (facultatif)')} hint={t('Leave empty if you don’t know', 'Laissez vide si vous ne savez pas')}>
                <Input type="date" min={iso(today())} value={f.until} onChange={(e) => setF({ ...f, until: e.target.value })} />
              </Field>
              <div className="flex items-end justify-end">
                <Button disabled={busy || f.reason.trim().length < 3} onClick={send}><Send /> {t('Send request', 'Envoyer')}</Button>
              </div>
            </div>
          )}

          {(mine.data?.length ?? 0) > 0 && (
            <div className="border-t pt-4">
              <p className="mb-2 text-xs font-bold uppercase tracking-wider text-muted">{t('My requests', 'Mes demandes')}</p>
              <div className="space-y-2">
                {mine.data!.slice(0, 6).map((r) => (
                  <div key={r.id} className="flex flex-wrap items-center gap-2 rounded-xl border px-3 py-2 text-[13px]">
                    <div className="min-w-0 flex-1">
                      <p className="font-semibold text-foreground">{label(r.module, r.level, r.until)}</p>
                      <p className="text-xs text-muted">{fmtDate(new Date(r.createdAt), lang, 'd MMM HH:mm')}{r.note ? ` · ${r.note}` : ''}</p>
                    </div>
                    <RequestStatus r={r} />
                    {r.status === 'pending' && (
                      <Button size="sm" variant="ghost" onClick={() => withdraw(r.id)}><Undo2 /> {t('Withdraw', 'Retirer')}</Button>
                    )}
                  </div>
                ))}
              </div>
            </div>
          )}
        </div>
      </DialogContent>
    </Dialog>
  );
}

/** Shown instead of a page the person's access doesn't include (API mode, staff). */
export function NoAccess({ module }: { module: Module }) {
  const { t } = useLanguage();
  const [open, setOpen] = useState(false);
  const m = moduleLabel(module);
  return (
    <div className="mx-auto max-w-lg py-16">
      <Card className="p-8 text-center">
        <div className="mx-auto mb-4 grid size-12 place-items-center rounded-2xl bg-warn-soft text-warn"><Lock className="size-5" /></div>
        <h1 className="font-display text-2xl font-semibold text-ink">{t(`No access to ${m.en}`, `Pas d’accès à ${m.fr}`)}</h1>
        <p className="mt-2 text-sm text-muted">{t('Your role doesn’t include this page. You can ask an administrator for access.', 'Votre rôle n’inclut pas cette page. Vous pouvez demander l’accès à un administrateur.')}</p>
        <div className="mt-6 flex justify-center gap-2">
          <Button variant="outline" asChild><Link to="/dashboard">{t('Back to the dashboard', 'Retour au tableau de bord')}</Link></Button>
          {module !== 'security' && <Button onClick={() => setOpen(true)}><KeyRound /> {t('Request access', 'Demander l’accès')}</Button>}
        </div>
      </Card>
      <RequestAccessDialog open={open} onOpenChange={setOpen} module={module} />
    </div>
  );
}
