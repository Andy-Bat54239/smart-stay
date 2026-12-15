import { readFileSync } from 'node:fs';
import { expect, test } from '@playwright/test';
import { signInStaff, STAFF } from './support/auth';
import { one } from './support/db';

// The store keeps the working set only (recent and live stays); older history is paged by the server.
// The dev profile seeds a year of past stays (DevHistorySeeder), so the lists are long enough to page.

/** A stay that ended long ago and is paid up: outside the store's working set. */
async function oldPaidStay() {
  return one<{ id: string; ref: string; name: string }>(
    `SELECT r.id, r.ref, g.name FROM reservation r JOIN guest g ON g.id = r.guest_id JOIN folio_balance f ON f.reservation_id = r.id
      WHERE r.status = 'CHECKED_OUT' AND r.check_out < current_date - 200 AND f.balance <= 0 ORDER BY r.check_in LIMIT 1`,
  );
}

test('reception pages through the booking history and opens a stay from last year', async ({ page }) => {
  const old = await oldPaidStay();
  await signInStaff(page, STAFF.marc);
  await page.goto('/reservations');
  await page.getByRole('tab', { name: 'List' }).click();

  // The whole history is counted, one page of 10 at a time.
  const position = page.getByText(/^1–10 of \d+$/);
  await expect(position).toBeVisible();
  const total = Number((await position.textContent())!.split(' of ')[1]);
  expect(total).toBeGreaterThan(100);
  await page.getByRole('button', { name: 'Next page' }).click();
  await expect(page.getByText(`11–20 of ${total}`)).toBeVisible();

  // Search reaches bookings the store doesn't hold, and the drawer opens them.
  await page.getByPlaceholder('Guest, ref or room…').fill(old.ref);
  await page.getByRole('row', { name: new RegExp(old.ref) }).click();
  const detail = page.getByRole('dialog');
  await expect(detail.getByText(old.name)).toBeVisible();
  await expect(detail.getByText('Checked out')).toBeVisible();

  // A deep link to it works after a reload too.
  await page.reload();
  await expect(page.getByRole('dialog').getByText(old.name)).toBeVisible();
});

test('the guest directory pages, sorts and opens an older guest by link', async ({ page }) => {
  const old = await oldPaidStay();
  const guest = await one<{ id: string }>(`SELECT guest_id AS id FROM reservation WHERE id = $1`, [old.id]);
  await signInStaff(page, STAFF.marc);

  await page.goto('/guests');
  await expect(page.getByText(/^1–10 of \d+$/)).toBeVisible();
  await page.getByRole('combobox', { name: 'Sort' }).selectOption('name');
  await expect(page.getByRole('button', { name: 'Next page' })).toBeEnabled();

  await page.goto(`/guests?guest=${guest.id}`);
  const profile = page.getByRole('dialog');
  await expect(profile.getByText(old.ref)).toBeVisible(); // the stay history comes from the server
});

test('finance pages through the whole payment ledger', async ({ page }) => {
  await signInStaff(page, STAFF.finance);
  await page.goto('/billing');
  await page.getByRole('tab', { name: 'Reconciliation' }).click();
  const position = page.getByText(/^1–10 of \d+$/);
  await expect(position).toBeVisible();
  const total = Number((await position.textContent())!.split(' of ')[1]);
  const { n } = await one<{ n: string }>('SELECT count(*) AS n FROM payment');
  expect(total).toBe(Number(n));
  await page.getByRole('button', { name: 'Next page' }).click();
  await expect(page.getByText(`11–20 of ${total}`)).toBeVisible();
});

test('a link to an old folio opens that folio, not another guest\'s', async ({ page }) => {
  const old = await oldPaidStay();
  await signInStaff(page, STAFF.finance);
  await page.goto(`/billing?folio=${old.id}`);
  const invoice = page.locator('.print-area');
  await expect(invoice.getByText(old.ref, { exact: true })).toBeVisible();
  await expect(invoice.getByText(old.name, { exact: true })).toBeVisible();
  await expect(invoice.getByText('No payments yet.')).toBeHidden(); // its payments came with it
  await expect(invoice.getByText('Paid', { exact: true }).first()).toBeVisible();

  // An unknown folio says so instead of showing the first open one.
  await page.goto('/billing?folio=00000000-0000-0000-0000-000000000000');
  await expect(page.getByText('This folio couldn’t be opened.')).toBeVisible();
  await expect(invoice).toBeHidden();
});

test('the billing search finds a paid folio from last year', async ({ page }) => {
  const old = await oldPaidStay();
  await signInStaff(page, STAFF.finance);
  await page.goto('/billing');
  const search = page.getByRole('textbox', { name: 'Search folios' });
  await search.fill(old.ref);
  await page.getByRole('button', { name: new RegExp(`${old.name}.*${old.ref}`) }).click();
  await expect(page).toHaveURL(new RegExp(`folio=${old.id}`));
  await expect(page.locator('.print-area').getByText(old.ref, { exact: true })).toBeVisible();

  // The chips still narrow the results, and the Paid list is the whole history.
  await page.getByRole('button', { name: 'Balance due' }).click();
  await expect(page.getByText('No folios.')).toBeVisible();
  await search.fill('');
  await page.getByRole('button', { name: 'Paid', exact: true }).click();
  const { n } = await one<{ n: string }>(
    `SELECT count(*) AS n FROM reservation r JOIN folio_balance f ON f.reservation_id = r.id WHERE r.status <> 'CANCELLED' AND f.balance <= 0`,
  );
  await expect(page.getByText(`1–10 of ${n}`)).toBeVisible();
});

test('the billing export holds folios and payments from last year', async ({ page }) => {
  const old = await oldPaidStay();
  await signInStaff(page, STAFF.finance);
  await page.goto('/billing');
  const { n } = await one<{ n: string }>(`SELECT count(*) AS n FROM reservation WHERE status <> 'CANCELLED'`);
  const saved = page.waitForEvent('download');
  await page.getByRole('button', { name: 'Export', exact: true }).click();
  const file = await saved;
  expect(file.suggestedFilename()).toMatch(/^financial-report-\d{4}-\d{2}-\d{2}\.csv$/);
  const [folios, payments] = readFileSync(await file.path(), 'utf8').split('Date,Ref,Method');
  expect(folios).toContain(`"${old.ref}","${old.name}"`);
  expect(payments).toContain(`"${old.ref}"`);
  // Every folio and the header; other tests may add a booking meanwhile.
  expect(folios.trim().split('\n').length).toBeGreaterThan(Number(n));
});

test('the command palette finds bookings and guests from last year', async ({ page }) => {
  const old = await oldPaidStay();
  await signInStaff(page, STAFF.marc);
  const search = page.getByPlaceholder('Search or ask Philo AI anything…');

  await page.keyboard.press('ControlOrMeta+k');
  await search.fill(old.ref);
  await page.getByRole('option', { name: new RegExp(`${old.name}.*${old.ref}`) }).click();
  await expect(page).toHaveURL(new RegExp(`/reservations\\?res=${old.id}`));
  await expect(page.getByRole('dialog').getByText(old.name)).toBeVisible();

  await page.goto('/dashboard');
  await page.keyboard.press('ControlOrMeta+k');
  await search.fill(old.name);
  await page.getByRole('group', { name: 'Guests' }).getByRole('option', { name: old.name }).first().click();
  await expect(page).toHaveURL(/\/guests\?guest=/);
});

test('finance opens an old booking from the palette as a folio', async ({ page }) => {
  const old = await oldPaidStay();
  await signInStaff(page, STAFF.finance);
  await page.keyboard.press('ControlOrMeta+k');
  await page.getByPlaceholder('Search or ask Philo AI anything…').fill(old.ref);
  await page.getByRole('option', { name: new RegExp(old.ref) }).filter({ hasText: old.name }).click();
  await expect(page).toHaveURL(new RegExp(`/billing\\?folio=${old.id}`));
  await expect(page.locator('.print-area').getByText(old.ref, { exact: true })).toBeVisible();
});
