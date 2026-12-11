import { mkdirSync, rmSync, writeFileSync, existsSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { expect, test, type Page } from '@playwright/test';
import { apiAs, personPage, signInStaff, STAFF } from './support/auth';
import { query } from './support/db';

const iso = (days: number) => {
  const d = new Date();
  d.setDate(d.getDate() + days);
  return d.toISOString().slice(0, 10);
};

/** The sidebar link for a module. */
const navLink = (page: Page, name: string) => page.getByRole('navigation').last().getByRole('link', { name: new RegExp(name) });

test('a housekeeper asks for Reservations, the admin approves it live, then takes it back', async ({ page, browser }) => {
  // Amina's role has no Reservations: she gets the no-access screen and asks.
  await signInStaff(page, STAFF.amina);
  await expect(navLink(page, 'Reservations')).toHaveCount(0);
  await page.goto('/reservations');
  await expect(page.getByRole('heading', { name: 'No access to Reservations' })).toBeVisible();
  await page.getByRole('button', { name: 'Request access' }).click();
  const form = page.getByRole('dialog');
  await form.getByPlaceholder('e.g. evening check-outs this week').fill('Covering the evening arrivals');
  await form.getByRole('button', { name: 'Send request' }).click();
  await expect(page.getByText('Request sent to the administrators')).toBeVisible();
  await page.keyboard.press('Escape');

  // The admin approves it until tomorrow.
  const admin = await personPage(browser, STAFF.admin);
  await admin.goto('/security');
  const request = admin.locator('li, div.rounded-xl', { hasText: 'Covering the evening arrivals' }).last();
  await request.getByLabel('Until').fill(iso(1));
  await request.getByRole('button', { name: 'Approve' }).click();
  await expect(admin.getByText(/can now open Reservations/)).toBeVisible();

  // Amina's menu and page change without a reload.
  await expect(navLink(page, 'Reservations')).toContainText('personal access · until');
  await navLink(page, 'Reservations').click();
  await expect(page.getByRole('heading', { level: 1, name: 'Reservations' })).toBeVisible();

  // Taken back: it disappears for her.
  const grant = admin.locator('li, div.rounded-xl', { hasText: 'Amina' }).filter({ has: admin.getByRole('button', { name: 'Revoke' }) }).last();
  await grant.getByRole('button', { name: 'Revoke' }).click();
  await expect(admin.getByText(/Access taken back from/)).toBeVisible();
  await expect(navLink(page, 'Reservations')).toHaveCount(0);
  await expect(page.getByRole('heading', { name: 'No access to Reservations' })).toBeVisible();

  await admin.context().close();
});

/** Puts the lockout back to 5 and Rodrigue's account back to active (also after a failed run). */
async function resetLockout() {
  const adminApi = await apiAs(STAFF.admin);
  const { settings: s } = await adminApi.get('/security/settings');
  if (s.lockAfter !== 5) {
    const { sessionTimeoutMin, guestRetentionMonths, anonymiseGuests, chatRetentionMonths, newDeviceAlerts } = s;
    await adminApi.put('/security/settings', { sessionTimeoutMin, lockAfter: 5, guestRetentionMonths, anonymiseGuests, chatRetentionMonths, newDeviceAlerts });
  }
  const staff = (await adminApi.get('/staff')) as { id: string; email: string; status: string }[];
  const rodrigue = staff.find((u) => u.email === STAFF.rodrigue)!;
  if (rodrigue.status !== 'active') await adminApi.patch(`/staff/${rodrigue.id}`, { status: 'active' });
  await adminApi.ctx.dispose();
}

test.describe('lockout', () => {
  test.beforeEach(resetLockout);
  test.afterEach(resetLockout);

test('the admin lowers the lockout to 3, and three wrong passwords lock an account with an alert', async ({ page, browser }) => {
  const admin = await personPage(browser, STAFF.admin);
  await admin.goto('/security');
  await admin.getByRole('tab', { name: 'Security' }).click();
  await admin.getByLabel('Lock account after wrong passwords').selectOption('3');
  await admin.getByRole('button', { name: 'Save settings' }).click();
  await expect(admin.getByRole('button', { name: 'Save settings' })).toBeDisabled();

  // Three wrong passwords on Rodrigue's account, through the login page.
  await page.goto('/login');
  await page.getByRole('tab', { name: 'Staff' }).click();
  await page.getByLabel('Email').fill(STAFF.rodrigue);
  for (let i = 0; i < 3; i++) {
    await page.getByLabel('Password', { exact: true }).fill(`wrong-${i}`);
    await page.getByRole('button', { name: 'Continue' }).click();
    // the third wrong password locks the account at once
    if (i < 2) await expect(page.getByText(`${i + 1} failed attempt(s)`)).toBeVisible();
  }
  await expect(page.getByText('This account is suspended. Contact the administrator.')).toBeVisible();
  const [user] = await query<{ status: string }>('SELECT status FROM app_user WHERE email = $1', [STAFF.rodrigue]);
  expect(user.status).toBe('SUSPENDED');

  // The admin's alerts list shows it live, and the change of setting is in the audit log.
  await expect(admin.getByText(/locked after wrong passwords/).first()).toBeVisible();
  await admin.getByRole('tab', { name: 'Audit log' }).click();
  await expect(admin.getByText(/lock.*3/i).first()).toBeVisible();

  await admin.context().close();
});
});

test('Back up now asks the backup service and shows the new backup', async ({ page }) => {
  // The test plays the backup service in the e2e folder (smartstay.backups.dir in application-e2e.yml).
  const dir = fileURLToPath(new URL('./.backups/', import.meta.url));
  mkdirSync(dir, { recursive: true });
  rmSync(`${dir}.request`, { force: true });
  const writeStatus = (file: string) => {
    writeFileSync(`${dir}${file}`, Buffer.alloc(300_000));
    const now = new Date().toISOString();
    writeFileSync(`${dir}status.json`, JSON.stringify({
      heartbeat: now, schedule: '03:00', timezone: 'Africa/Libreville', keepDaily: 14, keepWeekly: 8,
      nextRun: new Date(Date.now() + 6 * 3600_000).toISOString(), busy: false,
      lastAttempt: { at: now, ok: true, error: null, manual: file.includes('manual') },
      lastSuccess: { file, at: now, bytes: 300_000 },
      copy: { enabled: false, dir: null, ok: null, error: null },
    }));
  };
  writeStatus('smartstay-2026-01-01-0300.dump');

  await signInStaff(page, STAFF.admin);
  await page.goto('/security');
  await page.getByRole('tab', { name: 'Security' }).click();
  await expect(page.getByText(/^Last backup/)).toBeVisible();
  await page.getByRole('button', { name: 'Back up now' }).click();
  await expect(page.getByRole('button', { name: 'Backing up…' })).toBeVisible();
  await expect.poll(() => existsSync(`${dir}.request`)).toBe(true);

  // The "service" makes the backup and clears the request.
  rmSync(`${dir}.request`);
  const made = `smartstay-${new Date().toISOString().slice(0, 10)}-${String(Date.now()).slice(-6)}-manual.dump`;
  writeStatus(made);
  // the card follows the request every 3 s, then shows the new backup in its list
  await expect(page.getByRole('button', { name: 'Back up now' })).toBeVisible({ timeout: 15_000 });
  await page.getByRole('button', { name: /backup\(s\) kept/ }).click();
  await expect(page.getByText(made, { exact: true })).toBeVisible();
});
