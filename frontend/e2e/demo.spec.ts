import { expect, test, type Page } from '@playwright/test';

/** Demo mode (the Vercel build): mock data, the role picked in localStorage, no API. */

const ROLES = ['guest', 'receptionist', 'housekeeping', 'finance', 'manager', 'admin'] as const;

/** Fails the test on any console error or uncaught exception on the page. */
function watchErrors(page: Page) {
  const errors: string[] = [];
  page.on('console', (m) => {
    if (m.type() === 'error') errors.push(m.text());
  });
  page.on('pageerror', (e) => errors.push(e.message));
  return errors;
}

test.beforeEach(async ({ page }) => {
  await page.addInitScript(() => localStorage.setItem('smartstay_lang', 'en'));
});

test('the landing page checks availability and opens the booking wizard', async ({ page }) => {
  const errors = watchErrors(page);
  await page.goto('/');
  await expect(page.getByRole('heading', { level: 1 })).toBeVisible();
  await page.getByRole('button', { name: 'Check availability' }).click();
  const room = page.getByRole('button', { name: /left/ }).first();
  await expect(room).toBeVisible();
  await room.click();
  await expect(page.getByRole('dialog')).toBeVisible();
  expect(errors).toEqual([]);
});

for (const role of ROLES) {
  test(`every page in the ${role}'s menu opens`, async ({ page }) => {
    const errors = watchErrors(page);
    await page.addInitScript((r) => localStorage.setItem('smartstay_role', r), role);
    await page.goto('/dashboard');
    const nav = page.getByRole('navigation').last();
    await expect(nav.getByRole('link').first()).toBeVisible();
    const paths = await nav.getByRole('link').evaluateAll((links) => [...new Set(links.map((a) => new URL((a as HTMLAnchorElement).href).pathname))]);
    expect(paths.length).toBeGreaterThan(1);
    for (const path of paths) {
      await page.goto(path);
      await expect(page, `${path} stays open for ${role}`).toHaveURL(new RegExp(`${path}(\\?.*)?$`));
      await expect(page.getByRole('heading', { level: 1 }), `${path} has its title`).toBeVisible();
      await expect(page.getByText('Unexpected Application Error')).toHaveCount(0);
    }
    expect(errors, `console errors for ${role}`).toEqual([]);
  });
}
