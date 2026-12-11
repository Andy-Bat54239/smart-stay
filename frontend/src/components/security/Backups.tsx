import { useEffect, useState } from 'react';
import { formatDistanceToNowStrict } from 'date-fns';
import { enGB, fr } from 'date-fns/locale';
import { AlertTriangle, ChevronDown, DatabaseBackup, HardDriveDownload, Loader2 } from 'lucide-react';
import { toast } from 'sonner';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Card, CardHeader } from '@/components/ui/card';
import { useLanguage } from '@/context/LanguageContext';
import { cn, fmtDate } from '@/lib/utils';
import { api } from '@/api/client';
import { useApiError } from '@/api/errors';
import { useBackups } from '@/api/security';
import { CHANGE_EVENT } from '@/api/live';

const size = (b: number) => (b >= 1_048_576 ? `${(b / 1_048_576).toFixed(1)} MB` : `${Math.max(1, Math.round(b / 1024))} KB`);

/** Security → settings: the database backups the docker compose `backup` service makes (API mode). */
export function Backups({ canEdit }: { canEdit: boolean }) {
  const { t, lang } = useLanguage();
  const fail = useApiError();
  const { data: b, reload } = useBackups(true);
  const [asked, setAsked] = useState<string | null>(null); // last success file when Back up now was clicked
  const [showFiles, setShowFiles] = useState(false);
  const loc = lang === 'fr' ? fr : enGB;
  const ago = (d: string) => formatDistanceToNowStrict(new Date(d), { addSuffix: true, locale: loc });
  const when = (d: string) => fmtDate(new Date(d), lang, 'EEE d MMM HH:mm');
  const waiting = asked !== null || !!b?.requested || !!b?.busy;

  // While a backup is on its way, check every 3 s (for up to a minute).
  useEffect(() => {
    if (!waiting) return;
    const started = Date.now();
    const id = window.setInterval(() => {
      if (Date.now() - started > 60_000) {
        setAsked(null);
        return;
      }
      void reload();
    }, 3000);
    return () => window.clearInterval(id);
  }, [waiting]); // eslint-disable-line

  useEffect(() => {
    if (asked === null || !b || b.requested || b.busy) return;
    // the rest of the Security tab (status line, alerts) reloads too
    window.dispatchEvent(new CustomEvent(CHANGE_EVENT, { detail: ['security'] }));
    if ((b.lastSuccess?.file ?? '') !== asked) toast.success(t('Backup made', 'Sauvegarde faite'));
    else if (b.lastAttempt && !b.lastAttempt.ok) toast.error(t('The backup failed', 'La sauvegarde a échoué'));
    setAsked(null);
  }, [b]); // eslint-disable-line

  if (!b) return null;

  const now = () =>
    api('/security/backups/run', { method: 'POST' })
      .then(() => {
        setAsked(b.lastSuccess?.file ?? '');
        return reload();
      })
      .catch(fail);

  // the service runs on hotel time; show the time in this browser's time zone, like every other time here
  const nightly = b.nextRun ? fmtDate(new Date(b.nextRun), lang, 'HH:mm') : b.schedule ?? '03:00';
  const tone = !b.running || b.state === 'failed' || b.state === 'none' ? 'bad' : b.state === 'stale' ? 'warn' : 'ok';
  const headline =
    b.state === 'none' ? t('No backup yet', 'Aucune sauvegarde pour l’instant')
    : t(`Last backup ${when(b.lastSuccess!.at)} (${ago(b.lastSuccess!.at)}) · ${size(b.lastSuccess!.bytes)}`, `Dernière sauvegarde ${when(b.lastSuccess!.at)} (${ago(b.lastSuccess!.at)}) · ${size(b.lastSuccess!.bytes)}`);
  const problems: string[] = [];
  if (!b.running) problems.push(t('The backup service isn’t running. Start it with docker compose up -d.', 'Le service de sauvegarde ne tourne pas. Lancez-le avec docker compose up -d.'));
  if (b.state === 'stale') problems.push(t('No backup succeeded in the last 26 hours.', 'Aucune sauvegarde réussie depuis 26 heures.'));
  if (b.lastAttempt && !b.lastAttempt.ok) problems.push(t(`The last attempt (${when(b.lastAttempt.at)}) failed: ${b.lastAttempt.error}`, `La dernière tentative (${when(b.lastAttempt.at)}) a échoué : ${b.lastAttempt.error}`));
  if (b.copy.ok === false) problems.push(t(`Copying to ${b.copy.dir} failed: ${b.copy.error}`, `La copie vers ${b.copy.dir} a échoué : ${b.copy.error}`));
  const kind = (k: string) => (k === 'manual' ? t('on request', 'à la demande') : k === 'before-restore' ? t('before a restore', 'avant restauration') : t('nightly', 'nocturne'));

  return (
    <Card className="xl:col-span-2">
      <CardHeader
        icon={<DatabaseBackup />}
        title={t('Database backups', 'Sauvegardes de la base')}
        subtitle={t(`Every night at ${nightly} on this computer · ${b.keepDaily} nightly and ${b.keepWeekly} weekly kept`, `Chaque nuit à ${nightly} sur cet ordinateur · ${b.keepDaily} quotidiennes et ${b.keepWeekly} hebdomadaires conservées`)}
        action={canEdit && (
          <Button size="sm" variant="outline" disabled={waiting || !b.running} onClick={now}>
            {waiting ? <Loader2 className="animate-spin" /> : <HardDriveDownload />} {waiting ? t('Backing up…', 'Sauvegarde…') : t('Back up now', 'Sauvegarder maintenant')}
          </Button>
        )}
      />
      <div className="space-y-3 p-5 text-[13px]">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <span className="font-semibold text-foreground">{headline}</span>
          <Badge tone={tone}>{!b.running ? t('Service stopped', 'Service arrêté') : b.state === 'ok' ? t('Up to date', 'À jour') : b.state === 'stale' ? t('Out of date', 'En retard') : b.state === 'failed' ? t('Failed', 'Échec') : t('None', 'Aucune')}</Badge>
        </div>
        {problems.map((p) => (
          <p key={p} className="flex items-start gap-2 rounded-xl bg-bad-soft/60 px-3 py-2 text-xs text-foreground"><AlertTriangle className="mt-0.5 size-3.5 shrink-0 text-bad" />{p}</p>
        ))}
        <div className="grid gap-2 text-xs text-muted sm:grid-cols-3">
          <span>{t('Folder', 'Dossier')}: <span className="font-mono text-foreground">backups/</span></span>
          <span>
            {t('Second copy', 'Seconde copie')}:{' '}
            {b.copy.enabled ? <span className="font-mono text-foreground">{b.copy.dir}</span> : <span className="text-foreground">{t('none (set SMARTSTAY_BACKUP_COPY_DIR in .env)', 'aucune (SMARTSTAY_BACKUP_COPY_DIR dans .env)')}</span>}
          </span>
          <span>{b.nextRun && t(`Next: ${when(b.nextRun)}`, `Prochaine : ${when(b.nextRun)}`)}</span>
        </div>
        {b.files.length > 0 && (
          <div className="border-t pt-2">
            <button onClick={() => setShowFiles(!showFiles)} className="flex items-center gap-1 text-xs text-muted hover:text-foreground">
              <ChevronDown className={cn('size-3.5 transition-transform', showFiles && 'rotate-180')} /> {t(`${b.files.length} backup(s) kept`, `${b.files.length} sauvegarde(s) conservée(s)`)}
            </button>
            {showFiles && (
              <ul className="mt-2 max-h-56 space-y-1 overflow-auto scrollbar-thin">
                {b.files.map((f) => (
                  <li key={f.name} className="flex items-center justify-between gap-3 rounded-lg px-2 py-1 hover:bg-surface-2">
                    <span className="font-mono text-[11px] text-foreground">{f.name}</span>
                    <span className="text-[11px] text-muted">{kind(f.kind)}{f.weekly ? ` · ${t('weekly', 'hebdomadaire')}` : ''} · {size(f.bytes)}</span>
                  </li>
                ))}
              </ul>
            )}
            <p className="mt-2 text-[11px] text-muted">{t('Restore with scripts/restore-backup.sh (see the backend README); never from the app.', 'Restauration avec scripts/restore-backup.sh (voir le README du backend), jamais depuis l’application.')}</p>
          </div>
        )}
      </div>
    </Card>
  );
}
