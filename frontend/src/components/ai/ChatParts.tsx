// Pieces of a chat with Philo in API mode: the tools it is using, the cards under a reply (a booking or
// cancellation to confirm, a "Book a stay" button), errors, lines from the reception and the status banner.
import { useState } from 'react';
import { CalendarCheck, CalendarX, Check, Headset, Loader2, PhoneCall, UserRound, WifiOff, X } from 'lucide-react';
import { useLanguage } from '@/context/LanguageContext';
import { useSession } from '@/context/SessionContext';
import { codeText } from '@/api/errors';
import { TOOL_LABEL, type Card } from '@/api/assistant';
import { cn, fcfa, fmtDate } from '@/lib/utils';
import { useAI, type ChatMsg } from './AIContext';

const day = (iso: string, lang: 'en' | 'fr') => fmtDate(new Date(`${iso}T12:00:00`), lang, 'EEE d MMM');

export function ToolChips({ msg }: { msg: ChatMsg }) {
  const { t } = useLanguage();
  if (!msg.tools?.length) return null;
  // while streaming, show what runs; afterwards a quiet list of what was checked
  return (
    <div className="mb-1.5 flex flex-wrap gap-1">
      {msg.tools.map((x, i) => {
        const label = TOOL_LABEL[x.name] ?? { en: x.name, fr: x.name };
        return (
          <span
            key={`${x.name}-${i}`}
            className={cn(
              'inline-flex items-center gap-1 rounded-full border px-2 py-0.5 text-[10px] font-medium',
              x.state === 'error' ? 'border-warn/30 bg-warn-soft text-warn' : 'border-ai/20 bg-ai-soft text-ai',
            )}
          >
            {x.state === 'running' ? <Loader2 className="size-2.5 animate-spin" /> : x.state === 'error' ? <X className="size-2.5" /> : <Check className="size-2.5" />}
            {t(label.en, label.fr)}
            {x.state === 'running' && '…'}
          </span>
        );
      })}
    </div>
  );
}

function ProposalCard({ card }: { card: Extract<Card, { kind: 'booking' | 'cancellation' }> }) {
  const { t, lang } = useLanguage();
  const { session } = useSession();
  const { chat, confirm } = useAI();
  const [busy, setBusy] = useState(false);
  const st = chat?.proposals[card.id];
  const expired = st ? st.state === 'expired' : new Date(card.expiresAt) < new Date();
  const done = st?.state === 'booked' || st?.state === 'cancelled';
  const booking = card.kind === 'booking';
  const canConfirm = !done && !expired && session?.role === 'guest';

  return (
    <div className={cn('mt-2 rounded-xl border bg-surface p-3 text-[12px]', booking ? 'border-ai/30' : 'border-bad/30')}>
      <div className="flex items-center gap-2 font-semibold text-foreground">
        {booking ? <CalendarCheck className="size-4 text-ai" /> : <CalendarX className="size-4 text-bad" />}
        {booking ? t(`${card.roomType} room · ${card.nights} night(s)`, `Chambre ${card.roomType} · ${card.nights} nuit(s)`) : t(`Cancel ${card.ref}`, `Annuler ${card.ref}`)}
      </div>
      <p className="mt-1 text-muted">
        {day(card.checkIn, lang)} → {day(card.checkOut, lang)}
        {booking && ` · ${card.adults} ${t(card.adults > 1 ? 'adults' : 'adult', card.adults > 1 ? 'adultes' : 'adulte')}`}
      </p>
      {booking && card.addOns.length > 0 && <p className="text-muted">+ {card.addOns.map((a) => t(a.en, a.fr)).join(', ')}</p>}
      {booking && card.note && <p className="italic text-muted">“{card.note}”</p>}
      {booking ? (
        <p className="mt-1.5 text-foreground">
          {t('Total', 'Total')} <strong>{fcfa(card.total)}</strong> · {t('deposit', 'acompte')} {fcfa(card.deposit)}
        </p>
      ) : (
        card.paid > 0 && (
          <p className="mt-1.5 text-foreground">
            {t(`${fcfa(card.paid)} already paid: the reception handles any refund under the cancellation policy.`, `${fcfa(card.paid)} déjà payés : la réception traite un éventuel remboursement selon la politique d’annulation.`)}
          </p>
        )
      )}
      <div className="mt-2.5">
        {done ? (
          <span className="inline-flex items-center gap-1 font-semibold text-ok">
            <Check className="size-3.5" /> {st?.state === 'booked' ? t(`Booked · ${st.ref}`, `Réservé · ${st.ref}`) : t('Cancelled', 'Annulée')}
          </span>
        ) : expired ? (
          <span className="text-muted">{t('Expired — ask Philo again', 'Expirée — redemandez à Philo')}</span>
        ) : canConfirm ? (
          <button
            disabled={busy}
            onClick={async () => {
              setBusy(true);
              await confirm(card.id);
              setBusy(false);
            }}
            className={cn('inline-flex items-center gap-1.5 rounded-lg px-3 py-1.5 text-[12px] font-semibold text-white disabled:opacity-60', booking ? 'bg-primary' : 'bg-bad')}
          >
            {busy && <Loader2 className="size-3.5 animate-spin" />}
            {booking ? t('Confirm booking', 'Confirmer la réservation') : t('Confirm cancellation', 'Confirmer l’annulation')}
          </button>
        ) : (
          <span className="text-muted">{t('Waiting for the guest to confirm', 'En attente de confirmation du client')}</span>
        )}
      </div>
    </div>
  );
}

export function MessageCards({ msg, onBook }: { msg: ChatMsg; onBook: () => void }) {
  const { t } = useLanguage();
  if (!msg.cards?.length) return null;
  return (
    <>
      {msg.cards.map((c, i) =>
        c.kind === 'booking' || c.kind === 'cancellation' ? (
          <ProposalCard key={c.id} card={c} />
        ) : c.kind === 'book' ? (
          <button key={i} onClick={onBook} className="mt-2 rounded-full border border-ai/30 bg-ai-soft px-3 py-1 text-[11px] font-semibold text-ai hover:brightness-95">
            {t('Book a stay', 'Réserver un séjour')} →
          </button>
        ) : null,
      )}
    </>
  );
}

/** Offline, failed or refused: the reply's place shows why, with the reception's phone number. */
export function ChatError({ msg }: { msg: ChatMsg }) {
  const { t } = useLanguage();
  const { askForPerson } = useAI();
  const { session } = useSession();
  if (!msg.error) return null;
  const canEscalate = !session || session.role === 'guest';
  const text = msg.error === 'request' ? msg.text : t(codeText(msg.error).en, codeText(msg.error).fr);
  return (
    <div className="rounded-2xl rounded-tl-md border border-warn/30 bg-warn-soft px-3.5 py-2.5 text-[13px] text-foreground">
      <p className="flex items-start gap-2">
        <WifiOff className="mt-0.5 size-3.5 shrink-0 text-warn" />
        {text}
      </p>
      <div className="mt-2 flex flex-wrap gap-1.5">
        {canEscalate && (
          <button onClick={askForPerson} className="inline-flex items-center gap-1 rounded-full border bg-surface px-2.5 py-1 text-[11px] font-semibold text-foreground">
            <UserRound className="size-3" /> {t('Talk to a person', 'Parler à une personne')}
          </button>
        )}
        <a href="tel:+24107410608" className="inline-flex items-center gap-1 rounded-full border bg-surface px-2.5 py-1 text-[11px] font-semibold text-foreground">
          <PhoneCall className="size-3" /> +241 074 10 60 80
        </a>
      </div>
    </div>
  );
}

/** A line such as "Nadège from the reception joined the chat". */
export function EventLine({ msg }: { msg: ChatMsg }) {
  const { t } = useLanguage();
  const e = msg.cards?.find((c) => c.kind === 'event');
  return (
    <div className="flex items-center gap-2 py-0.5 text-[11px] text-muted">
      <span className="h-px flex-1 bg-line-strong" />
      {e && e.kind === 'event' ? t(e.en, e.fr) : msg.text}
      <span className="h-px flex-1 bg-line-strong" />
    </div>
  );
}

export function StaffBubble({ msg }: { msg: ChatMsg }) {
  const { t } = useLanguage();
  return (
    <div className="flex gap-2.5">
      <div className="mt-0.5 grid size-7 shrink-0 place-items-center rounded-lg bg-gold-500 text-white">
        <Headset className="size-3.5" />
      </div>
      <div className="max-w-[85%] rounded-2xl rounded-tl-md border border-gold-500/40 bg-accent-soft px-3.5 py-2.5 text-[13px] leading-relaxed text-foreground">
        <p className="mb-0.5 text-[10px] font-bold uppercase tracking-wider text-muted">
          {msg.staffName ?? t('Reception', 'Réception')} · {t('reception', 'réception')}
        </p>
        <span className="whitespace-pre-line">{msg.text}</span>
      </div>
    </div>
  );
}

/** Who answers now, when it isn't Philo. */
export function StatusBanner() {
  const { t } = useLanguage();
  const { chat } = useAI();
  if (!chat || chat.status === 'ai') return null;
  const text =
    chat.status === 'waiting'
      ? t('The reception has been told — a receptionist will join this chat shortly. Philo stays quiet meanwhile.', 'La réception est prévenue — un(e) réceptionniste va rejoindre la conversation. Philo reste en retrait en attendant.')
      : chat.status === 'staff'
        ? t(`${chat.assignedName?.split(' ')[0] ?? 'A receptionist'} from the reception is replying.`, `${chat.assignedName?.split(' ')[0] ?? 'Un(e) réceptionniste'} de la réception vous répond.`)
        : t('This conversation was closed. Write again to restart it with Philo.', 'Cette conversation est clôturée. Écrivez à nouveau pour reprendre avec Philo.');
  return (
    <div className={cn('flex items-start gap-2 border-b px-5 py-2 text-[12px]', chat.status === 'closed' ? 'bg-surface-2 text-muted' : 'bg-accent-soft text-foreground')}>
      <Headset className="mt-0.5 size-3.5 shrink-0" /> {text}
    </div>
  );
}
