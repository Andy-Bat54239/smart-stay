import { useState } from 'react';
import { formatDistanceToNowStrict } from 'date-fns';
import { enGB, fr } from 'date-fns/locale';
import { Check, KeyRound, ShieldPlus, X } from 'lucide-react';
import { toast } from 'sonner';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Card, CardHeader } from '@/components/ui/card';
import { Input } from '@/components/ui/form';
import { Avatar } from '@/components/ui/misc';
import { useLanguage } from '@/context/LanguageContext';
import { ROLE_LABEL } from '@/context/SessionContext';
import { fmtDate, today } from '@/lib/utils';
import { api } from '@/api/client';
import { useApiError } from '@/api/errors';
import { useAccessAdmin, type AccessRequestDto } from '@/api/security';
import { moduleLabel, useAccessLabel } from './RequestAccess';

const iso = (d: Date) => fmtDate(d, 'en', 'yyyy-MM-dd');

/** Access requests to decide and the personal grants in force (Security → Users, API mode). */
export function AccessAdmin({ canEdit }: { canEdit: boolean }) {
  const { t, lang } = useLanguage();
  const fail = useApiError();
  const label = useAccessLabel();
  const { data, reload } = useAccessAdmin(true);
  const loc = lang === 'fr' ? fr : enGB;
  const requests = data?.requests ?? [];
  const grants = data?.grants ?? [];
  if (!requests.length && !grants.length) return null;

  const revoke = (id: string, name: string) =>
    api(`/access-grants/${id}`, { method: 'DELETE' })
      .then(() => {
        toast(t(`Access taken back from ${name}`, `Accès retiré à ${name}`));
        return reload();
      })
      .catch(fail);

  return (
    <div className="grid gap-5 xl:grid-cols-2">
      {requests.length > 0 && (
        <Card className={grants.length ? '' : 'xl:col-span-2'}>
          <CardHeader icon={<KeyRound />} title={t('Access requests', 'Demandes d’accès')} subtitle={t('Staff asking for more than their role gives', 'Le personnel demande plus que son rôle')} />
          <div className="space-y-2 p-4">
            {requests.map((r) => (
              <RequestRow key={r.id} r={r} canEdit={canEdit} onDone={reload} />
            ))}
          </div>
        </Card>
      )}
      {grants.length > 0 && (
        <Card className={requests.length ? '' : 'xl:col-span-2'}>
          <CardHeader icon={<ShieldPlus />} title={t('Personal access', 'Accès personnels')} subtitle={t('On top of the role, for one person', 'En plus du rôle, pour une personne')} />
          <div className="space-y-2 p-4">
            {grants.map((g) => (
              <div key={g.id} className="flex flex-wrap items-center gap-3 rounded-xl border px-3 py-2.5 text-[13px]">
                <Avatar name={g.name} size={30} />
                <div className="min-w-0 flex-1">
                  <p className="font-semibold text-foreground">{g.name} <span className="font-normal text-muted">· {t(ROLE_LABEL[g.role].en, ROLE_LABEL[g.role].fr)}</span></p>
                  <p className="text-xs text-muted">
                    {label(g.module, g.level, g.until)}
                    {!g.until && ` · ${t('no end date', 'sans date de fin')}`} · {t(`by ${g.grantedBy}`, `par ${g.grantedBy}`)} {formatDistanceToNowStrict(new Date(g.createdAt), { addSuffix: true, locale: loc })}
                  </p>
                </div>
                {canEdit && <Button size="sm" variant="ghost" onClick={() => revoke(g.id, g.name)}><X /> {t('Revoke', 'Retirer')}</Button>}
              </div>
            ))}
          </div>
        </Card>
      )}
    </div>
  );
}

function RequestRow({ r, canEdit, onDone }: { r: AccessRequestDto; canEdit: boolean; onDone: () => Promise<unknown> }) {
  const { t, lang } = useLanguage();
  const fail = useApiError();
  const label = useAccessLabel();
  const loc = lang === 'fr' ? fr : enGB;
  const [until, setUntil] = useState(r.until ?? '');
  const [denying, setDenying] = useState(false);
  const [note, setNote] = useState('');
  const [busy, setBusy] = useState(false);
  const m = moduleLabel(r.module);
  const now = r.roleLevel === 'none' ? t('no access today', 'aucun accès aujourd’hui') : r.roleLevel === 'view' ? t('view today', 'lecture aujourd’hui') : t('edit today', 'modification aujourd’hui');

  const act = async (path: string, body: object, done: string) => {
    setBusy(true);
    try {
      await api(`/access-requests/${r.id}/${path}`, { method: 'POST', body });
      toast.success(done);
      await onDone();
    } catch (e) {
      fail(e);
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="rounded-xl border px-3 py-2.5 text-[13px]">
      <div className="flex flex-wrap items-center gap-3">
        <Avatar name={r.name} size={30} />
        <div className="min-w-0 flex-1">
          <p className="font-semibold text-foreground">
            {r.name} <span className="font-normal text-muted">· {t(ROLE_LABEL[r.role].en, ROLE_LABEL[r.role].fr)}</span>
          </p>
          <p className="text-xs text-muted">
            {label(r.module, r.level, r.until)} · {now} · {formatDistanceToNowStrict(new Date(r.createdAt), { addSuffix: true, locale: loc })}
          </p>
          <p className="mt-1 text-xs text-foreground">“{r.reason}”</p>
        </div>
        <Badge tone="warn">{t('Waiting', 'En attente')}</Badge>
      </div>
      {canEdit && (
        <div className="mt-2.5 flex flex-wrap items-center gap-2 border-t pt-2.5">
          {denying ? (
            <>
              <Input className="h-8 flex-1 text-xs" maxLength={200} value={note} onChange={(e) => setNote(e.target.value)} placeholder={t('Why (sent to them, optional)', 'Pourquoi (envoyé, facultatif)')} autoFocus />
              <Button size="sm" variant="danger" disabled={busy} onClick={() => act('deny', { note: note.trim() || undefined }, t('Refused', 'Refusée'))}>{t('Refuse', 'Refuser')}</Button>
              <Button size="sm" variant="ghost" onClick={() => setDenying(false)}>{t('Cancel', 'Annuler')}</Button>
            </>
          ) : (
            <>
              <label className="flex items-center gap-2 text-xs text-muted">
                {t('Until', 'Jusqu’au')}
                <Input type="date" className="h-8 w-40 text-xs" min={iso(today())} value={until} onChange={(e) => setUntil(e.target.value)} aria-label={t('Until', 'Jusqu’au')} />
              </label>
              <span className="text-[11px] text-muted">{until ? '' : t('no end date', 'sans date de fin')}</span>
              <span className="flex-1" />
              <Button size="sm" disabled={busy} onClick={() => act('approve', { until: until || null }, t(`${r.name} can now open ${m.en}`, `${r.name} peut maintenant ouvrir ${m.fr}`))}><Check /> {t('Approve', 'Approuver')}</Button>
              <Button size="sm" variant="ghost" onClick={() => setDenying(true)}><X /> {t('Refuse', 'Refuser')}</Button>
            </>
          )}
        </div>
      )}
    </div>
  );
}
