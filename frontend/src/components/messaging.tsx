// Guest contact preferences and the messages sent to a guest. API mode reads and saves them on the
// server; mock mode keeps the demo values in the page.
import { useEffect, useState } from 'react';
import { toast } from 'sonner';
import { api } from '@/api/client';
import { useApiError } from '@/api/errors';
import { apiMode } from '@/api/mode';
import type { ContactChannel, ContactPrefsDto, MessageDto } from '@/api/types';
import { Button } from '@/components/ui/button';
import { Switch, td, th } from '@/components/ui/form';
import { useLanguage } from '@/context/LanguageContext';
import { cn } from '@/lib/utils';

const CHANNELS: ContactChannel[] = ['email', 'sms', 'whatsapp'];
const ROWS = [
  { k: 'booking' as const, en: 'Booking confirmations & receipts', fr: 'Confirmations & reçus' },
  { k: 'reminders' as const, en: 'Check-in / check-out reminders', fr: 'Rappels d’arrivée / départ' },
  { k: 'promos' as const, en: 'Offers & events', fr: 'Offres & événements' },
];
const DEMO: ContactPrefsDto = {
  booking: { email: true, sms: true, whatsapp: true },
  reminders: { email: false, sms: true, whatsapp: true },
  promos: { email: true, sms: false, whatsapp: false },
};

/**
 * The guest × channel table. `path` is `/me/notification-prefs` (a guest's own) or
 * `/guests/{id}/notification-prefs` (staff, on the guest's profile).
 */
export function ContactPrefsTable({ path, canEdit = true }: { path: string; canEdit?: boolean }) {
  const { t } = useLanguage();
  const fail = useApiError();
  const [saved, setSaved] = useState<ContactPrefsDto | null>(apiMode ? null : DEMO);
  const [p, setP] = useState<ContactPrefsDto | null>(saved);
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    if (!apiMode) return;
    let live = true;
    setP(null);
    api<ContactPrefsDto>(path).then((x) => live && (setSaved(x), setP(x))).catch((e) => live && fail(e));
    return () => {
      live = false;
    };
  }, [path, fail]);

  if (!p) return <p className="p-5 text-xs text-muted">{t('Loading…', 'Chargement…')}</p>;
  const changed = JSON.stringify(p) !== JSON.stringify(saved);
  const save = async () => {
    if (!apiMode) {
      setSaved(p);
      toast.success(t('Preferences saved', 'Préférences enregistrées'));
      return;
    }
    setBusy(true);
    try {
      const next = await api<ContactPrefsDto>(path, { method: 'PUT', body: p });
      setSaved(next);
      setP(next);
      toast.success(t('Preferences saved', 'Préférences enregistrées'));
    } catch (e) {
      fail(e);
    } finally {
      setBusy(false);
    }
  };
  return (
    <div className="overflow-x-auto">
      <table className="w-full min-w-[400px] text-[13px]">
        <thead><tr><th className={th} />{CHANNELS.map((c) => <th key={c} className={cn(th, 'text-center')}>{c === 'sms' ? 'SMS' : c === 'email' ? 'Email' : 'WhatsApp'}</th>)}</tr></thead>
        <tbody>
          {ROWS.map((r) => (
            <tr key={r.k} className="border-t">
              <td className={cn(td, 'font-semibold text-foreground')}>{t(r.en, r.fr)}</td>
              {CHANNELS.map((c) => (
                <td key={c} className={cn(td, 'text-center')}>
                  <span className="inline-flex">
                    {canEdit
                      ? <Switch on={p[r.k][c]} label={`${r.en} ${c}`} onChange={(v) => setP({ ...p, [r.k]: { ...p[r.k], [c]: v } })} />
                      : <span className={cn('size-2.5 rounded-full', p[r.k][c] ? 'bg-ok' : 'bg-line-strong')} />}
                  </span>
                </td>
              ))}
            </tr>
          ))}
        </tbody>
      </table>
      <p className="px-3 pt-2 text-[11px] text-muted">{t('Offers are only sent with marketing consent: switching one on gives it, switching all off withdraws it.', 'Les offres ne sont envoyées qu’avec l’accord marketing : en activer une le donne, toutes les couper le retire.')}</p>
      {canEdit && <Button size="sm" className="m-2" disabled={!changed || busy} onClick={save}>{t('Save', 'Enregistrer')}</Button>}
    </div>
  );
}

const TEMPLATE: Record<string, { en: string; fr: string }> = {
  'booking-confirmation': { en: 'Booking confirmation', fr: 'Confirmation de réservation' },
  'payment-receipt': { en: 'Payment receipt', fr: 'Reçu de paiement' },
  'login-code': { en: 'Sign-in code', fr: 'Code de connexion' },
  'signup-code': { en: 'Account verification code', fr: 'Code de vérification du compte' },
  'staff-invite': { en: 'Staff invitation', fr: 'Invitation du personnel' },
};
export const templateLabel = (id: string) => TEMPLATE[id] ?? { en: id, fr: id };

/** API mode: the messages sent to one guest (needs notifications edit; empty otherwise). */
export function useGuestMessages(guestId: string | undefined) {
  const [list, setList] = useState<MessageDto[] | null>(null);
  useEffect(() => {
    if (!apiMode || !guestId) return;
    let live = true;
    setList(null);
    api<{ items: MessageDto[] }>('/messages', { query: { guestId, size: 20 } })
      .then((p) => live && setList(p.items))
      .catch(() => live && setList([]));
    return () => {
      live = false;
    };
  }, [guestId]);
  return list;
}
