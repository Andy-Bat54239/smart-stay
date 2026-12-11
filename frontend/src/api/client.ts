/**
 * Thin fetch wrapper for the SmartStay API (only used when VITE_DATA_SOURCE=api).
 * The session lives in an HttpOnly cookie; writes send the XSRF-TOKEN cookie back as a header.
 * Errors are RFC 9457 problems with a stable `code` (see errors.ts for the EN/FR text).
 */
export class ApiError extends Error {
  constructor(
    readonly status: number,
    readonly code: string,
    message: string,
    readonly fields?: Record<string, string>,
  ) {
    super(message);
  }
}

let onSignedOut: (() => void) | null = null;
/** Called when the server says the session is gone (expired, revoked, signed out elsewhere). */
export function onSessionLost(fn: (() => void) | null) {
  onSignedOut = fn;
}

function xsrf() {
  return document.cookie.split('; ').find((c) => c.startsWith('XSRF-TOKEN='))?.slice('XSRF-TOKEN='.length);
}

/** Makes sure the XSRF-TOKEN cookie is set; the server rotates it at sign-in and sign-out. */
async function freshToken(force = false) {
  if (!force && xsrf()) return xsrf();
  await fetch('/api/auth/csrf', { credentials: 'same-origin', headers: { Accept: 'application/json' } });
  return xsrf();
}

interface Options {
  method?: 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE';
  body?: unknown;
  headers?: Record<string, string>;
  query?: Record<string, string | number | undefined | null>;
}

export async function api<T>(path: string, opts: Options = {}): Promise<T> {
  const method = opts.method ?? 'GET';
  const qs = opts.query
    ? new URLSearchParams(Object.entries(opts.query).filter(([, v]) => v !== undefined && v !== null && v !== '').map(([k, v]) => [k, String(v)])).toString()
    : '';
  const url = `/api${path}${qs ? `?${qs}` : ''}`;
  const write = method !== 'GET';

  const send = async (token?: string) =>
    fetch(url, {
      method,
      credentials: 'same-origin',
      headers: {
        Accept: 'application/json',
        ...(opts.body !== undefined ? { 'Content-Type': 'application/json' } : {}),
        ...(write && token ? { 'X-XSRF-TOKEN': decodeURIComponent(token) } : {}),
        ...opts.headers,
      },
      body: opts.body !== undefined ? JSON.stringify(opts.body) : undefined,
    });

  let token = write ? await freshToken() : undefined;
  let res = await send(token);
  if (write && res.status === 403) {
    // A stale CSRF token is also answered 403: get a new one and try once more.
    const again = await freshToken(true);
    if (again && again !== token) {
      token = again;
      res = await send(token);
    }
  }

  if (res.status === 204) return undefined as T;
  const text = await res.text();
  let data: unknown;
  try {
    data = text ? JSON.parse(text) : undefined;
  } catch {
    data = text;
  }
  if (!res.ok) {
    const p = (data ?? {}) as { code?: string; detail?: string; title?: string; fields?: Record<string, string> };
    const err = new ApiError(res.status, p.code ?? (res.status >= 500 ? 'server-error' : `http-${res.status}`), p.detail ?? p.title ?? res.statusText, p.fields);
    if (res.status === 401 && err.code === 'unauthenticated') onSignedOut?.();
    throw err;
  }
  return data as T;
}

/**
 * A POST whose answer is a stream (Server-Sent Events), e.g. the assistant's reply. Returns the open response;
 * a refused request throws an ApiError like `api()`.
 */
export async function apiStream(path: string, body: unknown, headers: Record<string, string> = {}): Promise<Response> {
  const send = (token?: string) =>
    fetch(`/api${path}`, {
      method: 'POST',
      credentials: 'same-origin',
      headers: { Accept: 'text/event-stream', 'Content-Type': 'application/json', ...(token ? { 'X-XSRF-TOKEN': decodeURIComponent(token) } : {}), ...headers },
      body: JSON.stringify(body),
    });
  let token = await freshToken();
  let res = await send(token);
  if (res.status === 403) {
    const again = await freshToken(true);
    if (again && again !== token) {
      token = again;
      res = await send(token);
    }
  }
  if (!res.ok) {
    let p: { code?: string; detail?: string; title?: string } = {};
    try {
      p = await res.json();
    } catch {
      /* not a problem body */
    }
    throw new ApiError(res.status, p.code ?? (res.status >= 500 ? 'server-error' : `http-${res.status}`), p.detail ?? p.title ?? res.statusText);
  }
  return res;
}

/** Fetches a file (CSV export) and saves it under the server's file name. */
export async function download(path: string, fallbackName: string) {
  const res = await fetch(`/api${path}`, { credentials: 'same-origin' });
  if (!res.ok) throw new ApiError(res.status, res.status === 403 ? 'forbidden' : `http-${res.status}`, res.statusText);
  const name = /filename="?([^";]+)"?/.exec(res.headers.get('Content-Disposition') ?? '')?.[1] ?? fallbackName;
  const a = document.createElement('a');
  a.href = URL.createObjectURL(await res.blob());
  a.download = name;
  a.click();
  setTimeout(() => URL.revokeObjectURL(a.href), 1000);
}
