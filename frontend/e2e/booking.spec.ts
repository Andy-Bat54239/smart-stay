import { expect, test, type Page } from '@playwright/test';
import { signInStaff, STAFF } from './support/auth';
import { codeFor, DEV_PASSWORD } from './support/db';

const iso = (days: number) => {
  const d = new Date();
  d.setDate(d.getDate() + days);
  return d.toISOString().slice(0, 10);
};

/** Signs a new guest up through the register page, with the code sent by email. Returns their email. */
async function signUpGuest(page: Page, phoneEnding: string) {
  const id = `${Date.now()}${Math.floor(Math.random() * 1000)}`;
  const email = `e2e.guest.${id}@example.com`;
  await page.goto('/register');
  await page.getByLabel('Full name').fill('Awa Testeur');
  await page.getByLabel('Email').fill(email);
  await page.getByLabel('Phone').fill(`+241 07 ${id.slice(-4, -2)} ${id.slice(-2)} ${phoneEnding}`);
  await page.getByPlaceholder('GA…').fill(`GA${id.slice(-7)}`);
  await page.getByLabel('Password', { exact: true }).fill(DEV_PASSWORD);
  await page.getByLabel('Confirm password').fill(DEV_PASSWORD);
  await page.getByRole('button', { name: 'Email', exact: true }).click();
  await page.getByRole('checkbox').check();
  const since = new Date(Date.now() - 1000);
  await page.getByRole('button', { name: 'Create account' }).click();
  await page.getByLabel('6-digit code').fill(await codeFor(email, since));
  await page.waitForURL('**/dashboard');
  return email;
}

/** Books a Duo through the wizard and pays the 30% deposit with Airtel Money. */
async function bookWithAirtel(page: Page, from: number, to: number) {
  await page.getByRole('button', { name: 'Book a stay' }).click();
  const wizard = page.getByRole('dialog');
  await wizard.getByLabel('Check-in').fill(iso(from));
  await wizard.getByLabel('Check-out').fill(iso(to));
  await wizard.getByRole('button', { name: /^Duo.*left/ }).click();
  await wizard.getByRole('button', { name: 'Continue' }).click();
  await expect(wizard.getByText('Awa Testeur')).toBeVisible();
  await wizard.getByRole('button', { name: 'Continue' }).click();
  await wizard.getByRole('button', { name: 'Airtel Money' }).click();
  await wizard.getByRole('button', { name: 'Confirm booking' }).click();
  await expect(wizard.getByText(/^LP-\d+$/)).toBeVisible();
  return wizard;
}

/** The guest dashboard's card for this booking under Upcoming stays. */
const upcoming = (page: Page, ref: string) => page.locator('div.rounded-2xl', { has: page.getByText(ref, { exact: true }) }).last();

test('reception signs in with the SMS code', async ({ page }) => {
  await signInStaff(page, STAFF.marc);
  await expect(page.getByRole('heading', { level: 1 })).toContainText('Marc');
});

test('a new guest signs up, books and pays the deposit with Airtel Money', async ({ page }) => {
  await signUpGuest(page, '01');
  await expect(page.getByText('Nothing booked yet.')).toBeVisible();

  const wizard = await bookWithAirtel(page, 20, 22);
  const ref = (await wizard.getByText(/^LP-\d+$/).textContent())!;
  await expect(wizard.getByText(/requested on .* waiting for approval/)).toBeVisible();
  // the sandbox approves after a few seconds; the wizard follows the request
  await expect(wizard.getByText(/Deposit of .* received\./)).toBeVisible({ timeout: 20_000 });
  await wizard.getByRole('button', { name: 'Done' }).click();

  const stay = upcoming(page, ref);
  await expect(stay).toBeVisible();
  await expect(stay).toContainText('2 nights');
});

test('a deposit that fails keeps the booking', async ({ page }) => {
  await signUpGuest(page, '00'); // the sandbox refuses numbers ending in 00 (no funds)
  const wizard = await bookWithAirtel(page, 24, 25);
  const ref = (await wizard.getByText(/^LP-\d+$/).textContent())!;
  await expect(wizard.getByText(/Deposit not paid.*The booking is kept\./)).toBeVisible({ timeout: 20_000 });
  await wizard.getByRole('button', { name: 'Done' }).click();
  await expect(upcoming(page, ref)).toBeVisible();
});
