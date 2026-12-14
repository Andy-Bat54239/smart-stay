// History lists one page at a time. In API mode the server filters, sorts and pages
// (/api/reservations/page, /api/guests/page, /api/payments/page); in demo mode the same hook pages the
// store's data in memory, so a page has one code path. The store itself only holds the working set in API
// mode (src/api/sync.ts, scope=current).
import { useEffect, useMemo, useState } from 'react';
import { useStore } from '@/data/store';
import { api } from './client';
import { useApiError } from './errors';
import { apiMode } from './mode';

export const PAGE_SIZE = 10;

type Params = Record<string, string | number | undefined | null>;

export interface Paged<T> {
  items: T[];
  total: number;
  page: number;
  size: number;
  /** Rows per status (reservations), ignoring the status filter. */
  counts?: Record<string, number>;
  loading: boolean;
  setPage: (page: number) => void;
}

interface Opts<Dto, T> {
  /** Turns a server row into what the page shows. */
  map: (row: Dto) => T;
  /** Demo mode: every matching row, sorted, and the per-status counts if any. */
  mock: () => { items: T[]; counts?: Record<string, number> };
  size?: number;
  /** False skips the request (e.g. no permission). */
  enabled?: boolean;
}

export function usePaged<Dto, T>(path: string, params: Params, { map, mock, size = PAGE_SIZE, enabled = true }: Opts<Dto, T>): Paged<T> {
  const store = useStore();
  const fail = useApiError();
  const key = JSON.stringify(params);
  const [page, setPage] = useState(0);
  // A new search or filter starts again from the first page.
  useEffect(() => setPage(0), [key]);

  const [server, setServer] = useState<{ items: T[]; total: number; counts?: Record<string, number>; loading: boolean }>({ items: [], total: 0, loading: apiMode });
  // Each store reload (after our own changes or a live event) gives new arrays here.
  const version = [store.reservations, store.guests, store.payments, store.charges];
  useEffect(() => {
    if (!apiMode || !enabled) return;
    let alive = true;
    setServer((s) => ({ ...s, loading: true }));
    api<{ items: Dto[]; total: number; counts?: Record<string, number> }>(path, { query: { ...params, page, size } })
      .then((r) => alive && setServer({ items: r.items.map(map), total: r.total, counts: r.counts, loading: false }))
      .catch((err) => {
        if (!alive) return;
        setServer((s) => ({ ...s, loading: false }));
        fail(err);
      });
    return () => {
      alive = false;
    };
  }, [path, key, page, size, enabled, ...version]); // eslint-disable-line react-hooks/exhaustive-deps

  const local = useMemo(() => (apiMode ? null : mock()), [apiMode, key, ...version]); // eslint-disable-line react-hooks/exhaustive-deps
  if (local) {
    const last = Math.max(0, Math.ceil(local.items.length / size) - 1);
    const p = Math.min(page, last);
    return { items: local.items.slice(p * size, p * size + size), total: local.items.length, page: p, size, counts: local.counts, loading: false, setPage };
  }
  return { ...server, page, size, setPage };
}

/** Pages a list the browser already holds (folios, audit trail, broadcasts…). Back to page 1 when `reset` changes. */
export function useLocalPage<T>(all: T[], reset: unknown = null, size = PAGE_SIZE): Paged<T> {
  const [page, setPage] = useState(0);
  const key = JSON.stringify(reset);
  useEffect(() => setPage(0), [key]);
  const last = Math.max(0, Math.ceil(all.length / size) - 1);
  const p = Math.min(page, last);
  return { items: all.slice(p * size, p * size + size), total: all.length, page: p, size, loading: false, setPage };
}

/** A JSON GET (API mode) that runs again when its path changes or the store reloads. Null path: nothing. */
export function useApiGet<T>(path: string | null): T | undefined {
  const store = useStore();
  const fail = useApiError();
  const [data, setData] = useState<T>();
  const version = [store.reservations, store.guests, store.payments, store.charges];
  useEffect(() => {
    if (!apiMode || !path) {
      setData(undefined);
      return;
    }
    let alive = true;
    api<T>(path)
      .then((d) => alive && setData(d))
      .catch((err) => alive && fail(err));
    return () => {
      alive = false;
    };
  }, [path, ...version]); // eslint-disable-line react-hooks/exhaustive-deps
  return data;
}
