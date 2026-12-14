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
