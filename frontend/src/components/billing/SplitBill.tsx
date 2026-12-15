import { useState } from 'react';
import { CheckCircle2, Loader2, RotateCcw, Smartphone, XCircle } from 'lucide-react';
import { toast } from 'sonner';
import { Button } from '@/components/ui/button';
import { Chip, Input } from '@/components/ui/form';
import { useLanguage } from '@/context/LanguageContext';
import { useStore } from '@/data/store';
import { cn, fcfa } from '@/lib/utils';
import { PAY_FAILURES, useApiError } from '@/api/errors';
import { apiMode } from '@/api/mode';
import { requestMobileMoney, useIntent } from '@/api/payments';
import type { IntentDto } from '@/api/types';

/** Equal shares of {@code total}; the last one takes the remainder, so they add up exactly. */
export function shares(total: number, ways: number): number[] {
  const each = Math.floor(total / ways);
  return Array.from({ length: ways }, (_, i) => (i === ways - 1 ? total - each * (ways - 1) : each));
}

function Share({ resId, amount, label, phone0, disabled }: { resId: string; amount: number; label: string; phone0?: string; disabled: boolean }) {
  const { t } = useLanguage();
  const store = useStore();
  const fail = useApiError();
  const [name, setName] = useState(label);
  const [phone, setPhone] = useState(phone0 ?? '');
  const [method, setMethod] = useState<'airtel' | 'moov'>('airtel');
  const [busy, setBusy] = useState(false);
  const [requested, setRequested] = useState<IntentDto | null>(null);
  const intent = useIntent(requested, (i) => {
    store.reload();
    if (i.status === 'succeeded') toast.success(t(`${name}: ${fcfa(i.amount)} received`, `${name} : ${fcfa(i.amount)} reçu`));
    else {
      const why = i.failureReason && PAY_FAILURES[i.failureReason];
      toast.error(`${name} — ${t('payment not completed', 'paiement non abouti')}${why ? ` (${t(why.en, why.fr)})` : ''}`);
    }
  });
  const status = intent?.status;

  const request = async () => {
    setBusy(true);
    try {
      setRequested(await requestMobileMoney({ reservationId: resId, method, amount, kind: 'payment', phone: phone.trim() }));
    } catch (err) {
      fail(err);
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className={cn('space-y-2 rounded-xl border bg-surface p-3 text-xs', status === 'succeeded' && 'border-ok/50 bg-ok-soft/40')}>
      <Input value={name} onChange={(e) => setName(e.target.value)} className="h-8 text-xs font-semibold" aria-label={t('Name', 'Nom')} disabled={!!status} />
      <p className="text-lg font-bold text-ink tabular">{fcfa(amount)}</p>
      {!status || status === 'failed' || status === 'expired' ? (
        <>
          <Input type="tel" value={phone} onChange={(e) => setPhone(e.target.value)} placeholder="+241 …" className="h-8 text-xs" aria-label={t('Phone', 'Téléphone')} />
          <div className="flex gap-1">
            {(['airtel', 'moov'] as const).map((m) => <Chip key={m} active={method === m} onClick={() => setMethod(m)}>{m === 'airtel' ? 'Airtel' : 'Moov'}</Chip>)}
          </div>
          <Button size="sm" variant="gold" className="w-full" disabled={disabled || busy || !phone.trim() || amount <= 0} onClick={request}>
            {busy ? <Loader2 className="animate-spin" /> : status ? <RotateCcw /> : <Smartphone />} {status ? t('Try again', 'Réessayer') : t('Request', 'Demander')}
          </Button>
          {status && <p className="flex items-center gap-1 text-bad"><XCircle className="size-3.5" /> {intent?.failureReason && PAY_FAILURES[intent.failureReason] ? t(PAY_FAILURES[intent.failureReason].en, PAY_FAILURES[intent.failureReason].fr) : t('Not paid', 'Non payé')}</p>}
        </>
      ) : status === 'pending' ? (
        <p className="flex items-center gap-1.5 text-muted"><Loader2 className="size-3.5 animate-spin" /> {t(`Waiting for the PIN on ${intent!.phoneHint}…`, `Attente du code sur le ${intent!.phoneHint}…`)}</p>
      ) : (
        <p className="flex items-center gap-1.5 font-semibold text-ok"><CheckCircle2 className="size-3.5" /> {t('Paid', 'Payé')} · {intent!.phoneHint}</p>
      )}
    </div>
  );
}

/**
 * Splits the balance in 2–4 shares. API mode: each share gets its own Airtel/Moov push to the phone
 * entered (several may wait at once, within the balance). Demo mode: a simulated link by email.
 */
export function SplitBill({ resId, balance, guestName, guestPhone }: { resId: string; balance: number; guestName?: string; guestPhone?: string }) {
  const { t } = useLanguage();
  const [ways, setWays] = useState(2);
  // the shares are fixed when the panel opens: the balance drops as each one is paid
  const [base] = useState(Math.max(0, balance));
  const [started, setStarted] = useState(false);
  const amounts = shares(base, ways);
  return (
    <div>
      <div className="flex flex-wrap items-center gap-3 text-xs">
        <span className="font-semibold text-foreground">{t(`Split ${fcfa(base)} between`, `Partager ${fcfa(base)} entre`)}</span>
        {[2, 3, 4].map((n) => <Chip key={n} active={ways === n} onClick={() => !started && setWays(n)}>{n} {t('people', 'pers.')}</Chip>)}
      </div>
      <div className="mt-3 grid gap-2 sm:grid-cols-2 lg:grid-cols-4" onClickCapture={() => apiMode && setStarted(true)}>
        {amounts.map((a, i) =>
          apiMode ? (
            <Share key={`${ways}-${i}`} resId={resId} amount={a} label={i === 0 && guestName ? guestName : `${t('Guest', 'Invité')} ${i + 1}`} phone0={i === 0 ? guestPhone : undefined} disabled={base <= 0} />
          ) : (
            <div key={i} className="rounded-xl border bg-surface p-3 text-xs">
              <p className="font-semibold text-foreground">{i === 0 ? guestName : `${t('Guest', 'Invité')} ${i + 1}`}</p>
              <p className="mt-1 text-lg font-bold text-ink tabular">{fcfa(a)}</p>
              <button className="mt-1 font-semibold text-gold-600 hover:underline dark:text-gold-300" onClick={() => toast.success(t('Payment link sent by email', 'Lien de paiement envoyé par email'))}>{t('Send Airtel/Moov link', 'Envoyer lien Airtel/Moov')}</button>
            </div>
          ),
        )}
      </div>
      {apiMode && <p className="mt-2 text-[11px] text-muted">{t('Each phone gets its own request; the shares can be paid at the same time.', 'Chaque numéro reçoit sa propre demande ; les parts peuvent être payées en même temps.')}</p>}
    </div>
  );
}
