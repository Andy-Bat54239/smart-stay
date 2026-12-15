import { expect, request, type APIRequestContext, type Browser, type Page } from '@playwright/test';
import { codeFor, DEV_PASSWORD } from './db';

export const API_BASE = 'http://localhost:5176';

/** Demo staff accounts (backend dev/DevDataSeeder). */
export const STAFF = {
  admin: 'admin@lephilo.ga',
  manager: 'sophie@lephilo.ga',
  marc: 'marc@lephilo.ga', // reception, email code
  amina: 'amina@lephilo.ga', // housekeeping, email code
  rodrigue: 'rodrigue@lephilo.ga', // housekeeping
  estelle: 'estelle@lephilo.ga', // housekeeping, no code
  finance: 'pierre@lephilo.ga',
} as const;

/** Signs a staff member in through the login page: password, then the emailed code read from the database. */
export async function signInStaff(page: Page, email: string, password = DEV_PASSWORD) {
  await page.goto('/login');
  await page.getByRole('tab', { name: 'Staff' }).click();
  await page.getByLabel('Email').fill(email);
  await page.getByLabel('Password', { exact: true }).fill(password);
  const since = new Date(Date.now() - 1000);
  await page.getByRole('button', { name: 'Continue' }).click();
  const code = page.getByLabel('6-digit code');
  const dashboard = page.waitForURL('**/dashboard');
  // staff without MFA go straight to the dashboard
  const first = await Promise.race([code.waitFor().then(() => 'code' as const), dashboard.then(() => 'in' as const)]);
  if (first === 'code') {
    await code.fill(await codeFor(email, since));
    await dashboard;
  }
  await expect(page.getByRole('heading', { level: 1 })).toBeVisible();
}

/** A browser of its own (cookies, live stream) for a second person in the same test. */
export async function personPage(browser: Browser, email: string): Promise<Page> {
  const ctx = await browser.newContext({ baseURL: API_BASE, locale: 'en-GB', timezoneId: 'Africa/Libreville' });
  const page = await ctx.newPage();
  await signInStaff(page, email);
  return page;
}

/** An API client signed in as this person, to set data up quickly. Sends the CSRF header on every change. */
export async function apiAs(email: string, password = DEV_PASSWORD) {
  const ctx = await request.newContext({ baseURL: API_BASE });
  await ctx.get('/api/auth/csrf');
  const call = async (method: 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE', url: string, data?: unknown) => {
    const xsrf = (await ctx.storageState()).cookies.find((c) => c.name === 'XSRF-TOKEN')?.value ?? '';
    const r = await ctx.fetch(`/api${url}`, { method, data, headers: { 'X-XSRF-TOKEN': decodeURIComponent(xsrf) } });
    if (!r.ok()) throw new Error(`${method} ${url} → ${r.status()} ${await r.text()}`);
    return r.status() === 204 ? null : r.json();
  };
  const since = new Date(Date.now() - 1000);
  const login = await call('POST', '/auth/login', { email, password });
  if (login.status === 'mfa') {
    await call('POST', '/auth/mfa', { challengeId: login.challenge.challengeId, code: await codeFor(email, since) });
  }
  return {
    ctx,
    get: (url: string) => call('GET', url),
    post: (url: string, data?: unknown) => call('POST', url, data),
    put: (url: string, data?: unknown) => call('PUT', url, data),
    patch: (url: string, data?: unknown) => call('PATCH', url, data),
    del: (url: string) => call('DELETE', url),
  };
}

export type Api = Awaited<ReturnType<typeof apiAs>>;
export type { APIRequestContext };
