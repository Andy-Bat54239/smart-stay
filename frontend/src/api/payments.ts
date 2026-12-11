import { useEffect, useRef, useState } from 'react';
import { api } from './client';
import type { IntentDto } from './types';

export interface MobileMoneyRequest {
  reservationId: string;
  method: 'airtel' | 'moov';
  amount: number;
  kind: 'deposit' | 'payment';
  phone?: string;
}

/** Sends an Airtel/Moov push request to the payer's phone. One key per click, so a retry never charges twice. */
export function requestMobileMoney(req: MobileMoneyRequest, key = crypto.randomUUID()) {
  return api<IntentDto>('/payments/mobile-money', { method: 'POST', body: req, headers: { 'Idempotency-Key': key } });
}

/**
 * Follows a mobile-money request until the payer answers (or it expires): polls every 2 s while it is
 * pending, then calls onSettled once.
 */
export function useIntent(initial: IntentDto | null, onSettled?: (i: IntentDto) => void) {
  const [intent, setIntent] = useState<IntentDto | null>(initial);
  const settled = useRef(onSettled);
  settled.current = onSettled;

  useEffect(() => setIntent(initial), [initial?.id]); // eslint-disable-line

  useEffect(() => {
    if (!intent || intent.status !== 'pending') return;
    let live = true;
    const timer = setTimeout(async () => {
      try {
        const next = await api<IntentDto>(`/payments/intents/${intent.id}`);
        if (!live) return;
        setIntent(next);
        if (next.status !== 'pending') settled.current?.(next);
      } catch {
        if (live) setIntent({ ...intent }); // try again on the next tick
      }
    }, 2000);
    return () => {
      live = false;
      clearTimeout(timer);
    };
  }, [intent]);

  return intent;
}
