import { useEffect, useMemo, useState } from 'react';
import { api } from '@/api/client';
import { isoDay } from '@/api/mappers';
import { apiMode } from '@/api/mode';
import type { TypeAvailabilityDto } from '@/api/types';
import { DEMO_TAX, ROOM_TYPE_INFO, type RoomType, type TaxRates } from './seed';
import { availableRooms, useStore } from './store';

export interface TypeAvailability {
  /** Free rooms of that type for the whole stay that fit the party (0 if the type is too small). */
  left: number;
  /** Nightly price; undefined while the API answer is on its way. */
  price?: number;
  capacity: number;
}

const TYPES = Object.keys(ROOM_TYPE_INFO) as RoomType[];

/**
 * Free rooms and price per room type for [from, to). Mock mode works it out from the demo rooms;
 * API mode asks the public /api/availability, so it also works for visitors and guests, who can't
 * read the room list.
 */
export function useTypeAvailability(from: Date, to: Date, adults: number): Record<RoomType, TypeAvailability> {
  const { rooms, reservations } = useStore();
  const valid = to > from;
  const key = `${isoDay(from)}_${isoDay(to)}`;
  const [server, setServer] = useState<{ key: string; list: TypeAvailabilityDto[] } | null>(null);

  useEffect(() => {
    if (!apiMode || !valid) return;
    let live = true;
    api<TypeAvailabilityDto[]>('/availability', { query: { from: isoDay(from), to: isoDay(to) } })
      .then((list) => live && setServer({ key, list }))
      .catch(() => live && setServer({ key, list: [] }));
    return () => {
      live = false;
    };
  }, [key, valid, reservations]); // eslint-disable-line -- refetch when bookings change

  return useMemo(() => {
    if (apiMode) {
      const list = server?.key === key ? server.list : [];
      return Object.fromEntries(
        TYPES.map((tp) => {
          const a = list.find((x) => x.type === tp);
          const capacity = a?.capacity ?? ROOM_TYPE_INFO[tp].capacity;
          return [tp, { left: valid && a && capacity >= adults ? a.available : 0, price: a?.price, capacity }];
        }),
      ) as Record<RoomType, TypeAvailability>;
    }
    const free = valid ? availableRooms(rooms, reservations, from, to) : [];
    return Object.fromEntries(
      TYPES.map((tp) => [tp, { left: free.filter((r) => r.type === tp && r.capacity >= adults).length, price: rooms.find((r) => r.type === tp)?.price, capacity: ROOM_TYPE_INFO[tp].capacity }]),
    ) as Record<RoomType, TypeAvailability>;
  }, [server, key, valid, adults, rooms, reservations]); // eslint-disable-line
}

/**
 * The tax rates a new booking of {@code type} would get: the demo's, or in API mode the ones the public
 * /api/quote uses (finance can change them, for new bookings only).
 */
export function useTaxRates(type: RoomType, from: Date, to: Date): TaxRates {
  const [rates, setRates] = useState<TaxRates>(DEMO_TAX);
  const valid = to > from;
  const key = `${type}_${isoDay(from)}_${isoDay(to)}`;
  useEffect(() => {
    if (!apiMode || !valid) return;
    let live = true;
    api<{ taxes: { code: string; rate: number }[] }>('/quote', { query: { roomType: type, from: isoDay(from), to: isoDay(to) } })
      .then((q) => live && setRates({ vat: q.taxes.find((x) => x.code === 'VAT')?.rate ?? 0, service: q.taxes.find((x) => x.code === 'SERVICE')?.rate ?? 0 }))
      .catch(() => {});
    return () => {
      live = false;
    };
  }, [key, valid]); // eslint-disable-line
  return rates;
}
