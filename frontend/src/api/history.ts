// Finding bookings and guests outside the store's working set (src/api/sync.ts): the ⌘K palette's search,
// and one old folio for the billing page.
import { useEffect, useState } from 'react';
import { canView } from '@/components/layout/nav';
import { useSession } from '@/context/SessionContext';
import { useStore } from '@/data/store';
import type { Charge, Payment } from '@/data/seed2';
import type { Guest, Reservation } from '@/data/seed';
import { api } from './client';
import { useApiError } from './errors';
import { toCharge, toGuest, toPayment, toReservation } from './mappers';
import { apiMode } from './mode';
import type { FolioRecordDto, GuestDto, Page, ReservationDto } from './types';

export interface Found {
  /** The text these results answer. */
  q: string;
  bookings: Reservation[];
  guests: Guest[];
}

/**
 * Bookings and guests matching {@code text} in the whole history, as far as the role may see them. Null in
 * demo mode, for guests, under two letters, and until the first answer: show the store's own rows then.
 */
export function useHistorySearch(text: string): Found | null {
  const { session } = useSession();
  const { permissions } = useStore();
  const fail = useApiError();
  const [found, setFound] = useState<Found | null>(null);
  const q = text.trim();
  const role = session?.role;
  const staff = !!role && role !== 'guest';
  const can = (m: 'reservations' | 'billing' | 'guests') => staff && canView(permissions, role, m);
  // Finance sees billing but not reservations: the folio list has the same bookings.
  const bookingsPath = can('reservations') ? '/reservations/page' : can('billing') ? '/billing/folios/page' : null;
  const seesGuests = can('guests');
  useEffect(() => {
    if (!apiMode || q.length < 2 || (!bookingsPath && !seesGuests)) {
      setFound(null);
      return;
    }
    let alive = true;
    const timer = setTimeout(() => {
      Promise.all([
        bookingsPath ? api<Page<ReservationDto>>(bookingsPath, { query: { q, size: 8 } }).then((p) => p.items.map(toReservation)) : [],
        seesGuests ? api<GuestDto[]>('/guests', { query: { q, limit: 6 } }).then((rows) => rows.map(toGuest)) : [],
      ])
        .then(([bookings, guests]) => alive && setFound({ q, bookings, guests }))
        .catch((err) => alive && fail(err));
    }, 200);
    return () => {
      alive = false;
      clearTimeout(timer);
    };
  }, [q, bookingsPath, seesGuests]); // eslint-disable-line react-hooks/exhaustive-deps
  return found;
}

export interface FolioRecord {
  r: Reservation;
  charges: Charge[];
  payments: Payment[];
}

/**
 * One folio the store doesn't hold, from the server (API mode); null id: nothing. Fetched again when the store
 * reloads, so a charge or payment on it shows. {@code failed}: the server refused it or has no such booking.
 */
export function useOldFolio(id: string | null): { record: FolioRecord | null; failed: boolean } {
  const store = useStore();
  const fail = useApiError();
  const [got, setGot] = useState<{ id: string; record: FolioRecord | null } | null>(null);
  useEffect(() => {
    if (!apiMode || !id) return;
    let alive = true;
    api<FolioRecordDto>(`/billing/folios/${id}`)
      .then((d) => alive && setGot({ id, record: { r: toReservation(d.reservation), charges: d.charges.map(toCharge), payments: d.payments.map(toPayment) } }))
      .catch((err) => {
        if (!alive) return;
        setGot({ id, record: null });
        fail(err);
      });
    return () => {
      alive = false;
    };
  }, [id, store.reservations, store.payments, store.charges]); // eslint-disable-line react-hooks/exhaustive-deps
  if (!id) return { record: null, failed: false };
  if (!apiMode) return { record: null, failed: true };
  return got?.id === id ? { record: got.record, failed: !got.record } : { record: null, failed: false };
}
