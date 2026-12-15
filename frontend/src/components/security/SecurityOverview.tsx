import { useEffect, useState } from 'react';
import { Link } from 'react-router';
import { formatDistanceToNowStrict } from 'date-fns';
import { enGB, fr } from 'date-fns/locale';
import { AlertTriangle, Check, ChevronDown, KeyRound, Laptop, Lock, MonitorSmartphone, ShieldAlert, Smartphone } from 'lucide-react';
import { toast } from 'sonner';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Card, CardHeader } from '@/components/ui/card';
import { Field, Select, Switch } from '@/components/ui/form';
import { useLanguage } from '@/context/LanguageContext';
import { ROLE_LABEL, type Role } from '@/context/SessionContext';
import { api } from '@/api/client';
import { useApiError } from '@/api/errors';
import { Backups } from './Backups';
import { useSecurityOverview, type SecurityAlertDto, type SecuritySettingsDto } from '@/api/security';

type Draft = Omit<SecuritySettingsDto, 'updatedBy' | 'updatedAt'>;
const pick = (s: SecuritySettingsDto): Draft => ({
  sessionTimeoutMin: s.sessionTimeoutMin,
  lockAfter: s.lockAfter,
  guestRetentionMonths: s.guestRetentionMonths,
  anonymiseGuests: s.anonymiseGuests,
  chatRetentionMonths: s.chatRetentionMonths,
  newDeviceAlerts: s.newDeviceAlerts,
});
const deviceIcon = (d: string) => (/iPhone|Android|iPad/.test(d) ? Smartphone : /Windows/.test(d) ? MonitorSmartphone : Laptop);

/** Security → settings on the API: everything here is enforced or measured by the server. */
export function SecurityOverview({ canEdit }: { canEdit: boolean }) {
  const { t, lang } = useLanguage();
  const fail = useApiError();
  const { data, reload } = useSecurityOverview(true);
  const loc = lang === 'fr' ? fr : enGB;
  const [draft, setDraft] = useState<Draft | null>(null);
  const [busy, setBusy] = useState(false);
  const [showHandled, setShowHandled] = useState(false);
  useEffect(() => {
    if (data) setDraft(pick(data.settings));
  }, [data?.settings]); // eslint-disable-line

  if (!data || !draft) return <p className="p-6 text-sm text-muted">{t('Loading…', 'Chargement…')}</p>;
  const { sessions, alerts, status, anonymiseDue, settings } = data;
  const open = alerts.filter((a) => a.status === 'open');
  const handled = alerts.filter((a) => a.status === 'expected');
  const dirty = JSON.stringify(draft) !== JSON.stringify(pick(settings));
  const set = <K extends keyof Draft>(k: K, v: Draft[K]) => setDraft({ ...draft, [k]: v });
  const ago = (iso: string) => formatDistanceToNowStrict(new Date(iso), { addSuffix: true, locale: loc });

  const save = async () => {
    setBusy(true);
    try {
      await api('/security/settings', { method: 'PUT', body: draft });
      toast.success(t('Settings saved', 'Paramètres enregistrés'));
      await reload();
    } catch (e) {
      fail(e);
    } finally {
      setBusy(false);
    }
  };
  const revoke = (id: string, name: string) =>
    api(`/security/sessions/${id}`, { method: 'DELETE' })
      .then(() => {
        toast(t(`${name} was signed out of that device`, `${name} a été déconnecté(e) de cet appareil`));
        return reload();
      })
      .catch(fail);
  const expected = (a: SecurityAlertDto) =>
    api(`/security/alerts/${a.id}/expected`, { method: 'POST', body: {} })
      .then(() => reload())
      .catch(fail);

  return (
    <div className="grid gap-5 xl:grid-cols-2">
      <Card>
        <CardHeader icon={<ShieldAlert />} title={t('Alerts', 'Alertes')} subtitle={t('Rules on sign-ins, codes, exports, ID reveals, discounts and refunds', 'Règles sur connexions, codes, exports, pièces d’identité, remises et remboursements')} />
        <div className="space-y-2 p-5">
          {open.length === 0 && <p className="flex items-center gap-2 text-xs text-muted"><Check className="size-4 text-ok" /> {t('Nothing unusual.', 'Rien d’inhabituel.')}</p>}
          {open.map((a) => (
            <div key={a.id} className="flex items-start gap-3 rounded-xl border border-bad/25 bg-bad-soft/60 p-3 text-xs">
              <AlertTriangle className="mt-0.5 size-4 text-bad" />
              <div className="flex-1"><p className="font-semibold text-foreground">{t(a.en, a.fr)}</p><p className="text-muted">{ago(a.at)}</p></div>
              {canEdit && <button className="font-semibold text-muted hover:text-foreground" onClick={() => expected(a)}>{t('Expected', 'Prévu')}</button>}
            </div>
          ))}
          {handled.length > 0 && (
            <button className="flex items-center gap-1 pt-1 text-xs font-semibold text-muted hover:text-foreground" onClick={() => setShowHandled(!showHandled)}>
              <ChevronDown className={showHandled ? 'size-3.5 rotate-180' : 'size-3.5'} /> {t(`${handled.length} marked as expected`, `${handled.length} marquée(s) comme prévue(s)`)}
            </button>
          )}
          {showHandled && handled.map((a) => (
            <div key={a.id} className="rounded-xl border px-3 py-2 text-xs">
              <p className="text-foreground">{t(a.en, a.fr)}</p>
              <p className="text-muted">{ago(a.at)} · {t(`expected — ${a.handledBy}`, `prévue — ${a.handledBy}`)}{a.note ? ` · ${a.note}` : ''}</p>
            </div>
          ))}
        </div>
      </Card>

      <Card>
        <CardHeader icon={<Laptop />} title={t('Signed-in devices', 'Appareils connectés')} subtitle={t(`Staff sessions · idle ones end after ${settings.sessionTimeoutMin} min`, `Sessions du personnel · fin après ${settings.sessionTimeoutMin} min d’inactivité`)} />
        <div className="space-y-2 p-5">
          {sessions.map((s) => {
            const Icon = deviceIcon(s.device);
            const role = ROLE_LABEL[s.role as Role];
            return (
              <div key={s.id} className="flex items-center gap-3 rounded-xl border px-3 py-2.5 text-xs">
                <Icon className="size-4 text-muted" />
                <div className="min-w-0 flex-1">
                  <p className="font-semibold text-foreground">{s.name} <span className="font-normal text-muted">· {role ? t(role.en, role.fr) : s.role}</span> {s.current && <Badge tone="ok">{t('This device', 'Cet appareil')}</Badge>}</p>
                  <p className="text-muted">{s.device}{s.ip ? ` · ${s.ip}` : ''} · {t('active', 'actif')} {ago(s.lastActive)}</p>
                </div>
                {!s.current && canEdit && <button className="font-semibold text-bad hover:underline" onClick={() => revoke(s.id, s.name)}>{t('Sign out', 'Déconnecter')}</button>}
              </div>
            );
          })}
        </div>
      </Card>

      <Card>
        <CardHeader icon={<KeyRound />} title={t('Authentication', 'Authentification')} />
        <div className="space-y-3 p-5 text-[13px]">
          <div className="grid grid-cols-2 gap-3">
            <Field label={t('Sign out after idle', 'Déconnexion après inactivité')}>
              <Select disabled={!canEdit} value={draft.sessionTimeoutMin} onChange={(e) => set('sessionTimeoutMin', Number(e.target.value))}>
                {[15, 30, 60, 120, 480].map((m) => <option key={m} value={m}>{m < 480 ? `${m} min` : t('8 h (a shift)', '8 h (un service)')}</option>)}
              </Select>
            </Field>
            <Field label={t('Lock account after wrong passwords', 'Bloquer après mots de passe erronés')}>
              <Select disabled={!canEdit} value={draft.lockAfter} onChange={(e) => set('lockAfter', Number(e.target.value))}>
                {[3, 5, 10].map((n) => <option key={n} value={n}>{n}</option>)}
              </Select>
            </Field>
          </div>
          <div className="flex items-center justify-between gap-3">
            <span className="text-foreground">{t('Alert when staff sign in from a new device', 'Alerter quand le personnel se connecte depuis un nouvel appareil')}</span>
            <Switch on={draft.newDeviceAlerts} label="new-device" onChange={(v) => canEdit && set('newDeviceAlerts', v)} />
          </div>
          <div className="flex items-center justify-between gap-3 rounded-xl bg-surface-2 px-3 py-2 text-xs">
            <span className="text-foreground">{t('Email code at sign-in (MFA)', 'Code par email à la connexion (MFA)')}</span>
            {status.staffWithoutMfa === 0
              ? <Badge tone="ok">{t('Every active staff account', 'Tous les comptes actifs')}</Badge>
              : <Link to="/security" className="font-semibold text-warn hover:underline">{t(`${status.staffWithoutMfa} staff account(s) without it`, `${status.staffWithoutMfa} compte(s) sans`)}</Link>}
          </div>
        </div>
      </Card>

      <Card>
        <CardHeader icon={<Lock />} title={t('Data protection & retention', 'Protection & conservation des données')} />
        <div className="space-y-3 p-5 text-[13px]">
          {[
            { en: 'Passwords', fr: 'Mots de passe', ok: true, v: `bcrypt · ${t('cost', 'coût')} ${status.bcryptCost}` },
            {
              en: 'Guest ID numbers', fr: 'Numéros de pièce d’identité', ok: !status.devKey && status.plainIdNumbers === 0,
              v: status.plainIdNumbers > 0 ? t(`${status.plainIdNumbers} still in plain text`, `${status.plainIdNumbers} encore en clair`)
                : status.devKey ? t('AES-256-GCM · development key', 'AES-256-GCM · clé de développement') : 'AES-256-GCM',
            },
            { en: 'Card numbers', fr: 'Numéros de carte', ok: true, v: t('Not stored (references only)', 'Non stockés (références seulement)') },
            { en: 'Data in transit', fr: 'Données en transit', ok: true, v: status.httpsCookie ? 'HTTPS' : t('This computer only (HTTP)', 'Cet ordinateur seulement (HTTP)') },
            {
              en: 'Backups', fr: 'Sauvegardes', ok: status.backupsRunning && status.backups === 'ok',
              v: !status.backupsRunning ? t('Backup service stopped', 'Service de sauvegarde arrêté')
                : status.backups === 'ok' && status.lastBackupAt ? t(`Nightly · last ${ago(status.lastBackupAt)}`, `Chaque nuit · dernière ${ago(status.lastBackupAt)}`)
                : status.backups === 'none' ? t('None yet', 'Aucune pour l’instant') : status.backups === 'stale' ? t('Out of date', 'En retard') : t('Last one failed', 'La dernière a échoué'),
            },
          ].map((x) => (
            <div key={x.en} className="flex items-center justify-between gap-3"><span className="text-foreground">{t(x.en, x.fr)}</span><Badge tone={x.ok ? 'ok' : 'warn'}>{x.ok && <Lock className="size-3" />} {x.v}</Badge></div>
          ))}
          <div className="grid grid-cols-2 gap-3 border-t pt-3">
            <Field label={t('Guest profiles, after the last stay', 'Profils clients, après le dernier séjour')}>
              <Select disabled={!canEdit} value={draft.guestRetentionMonths} onChange={(e) => set('guestRetentionMonths', Number(e.target.value))}>
                {[12, 24, 36, 60].map((m) => <option key={m} value={m}>{t(`${m} months`, `${m} mois`)}</option>)}
              </Select>
            </Field>
            <Field label={t('Assistant chats', 'Conversations de l’assistant')}>
              <Select disabled={!canEdit} value={draft.chatRetentionMonths} onChange={(e) => set('chatRetentionMonths', Number(e.target.value))}>
                {[3, 6, 12].map((m) => <option key={m} value={m}>{t(`${m} months`, `${m} mois`)}</option>)}
              </Select>
            </Field>
          </div>
          <div className="flex items-center justify-between gap-3">
            <span className="text-foreground">
              {t('Anonymise guests after that period', 'Anonymiser les clients après cette durée')}
              <span className="block text-xs text-muted">{t(`${anonymiseDue} guest(s) would be anonymised tonight · bookings and payments are kept`, `${anonymiseDue} client(s) seraient anonymisé(s) cette nuit · réservations et paiements conservés`)}</span>
            </span>
            <Switch on={draft.anonymiseGuests} label="anonymise" onChange={(v) => canEdit && set('anonymiseGuests', v)} />
          </div>
          <div className="flex items-center justify-between gap-3 text-xs"><span className="text-foreground">{t('Audit log', 'Journal d’audit')}</span><Badge tone="neutral">{t('Kept, never deleted automatically', 'Conservé, jamais supprimé automatiquement')}</Badge></div>
          {canEdit && (
            <div className="flex items-center justify-between gap-3 border-t pt-3">
              <span className="text-[11px] text-muted">{settings.updatedBy ? t(`Last changed by ${settings.updatedBy} ${ago(settings.updatedAt!)}`, `Modifié par ${settings.updatedBy} ${ago(settings.updatedAt!)}`) : ''}</span>
              <Button size="sm" disabled={!dirty || busy} onClick={save}>{t('Save settings', 'Enregistrer')}</Button>
            </div>
          )}
        </div>
      </Card>
      <Backups canEdit={canEdit} />
    </div>
  );
}
