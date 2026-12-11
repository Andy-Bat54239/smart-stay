import { expect, test, type Page } from '@playwright/test';
import { apiAs, personPage, signInStaff, STAFF } from './support/auth';

const iso = (days: number) => {
  const d = new Date();
  d.setDate(d.getDate() + days);
  return d.toISOString().slice(0, 10);
};

type Room = { id: string; number: string; type: string; status: string };

/** A room's card on the housekeeping board. */
const boardCard = (page: Page, number: string) => page.locator('div.shadow-sm', { has: page.getByText(number, { exact: true }) });

test('check-in, cash payment and check-out send the room to housekeeping, and back to reception when ready', async ({ page, browser }) => {
  // Setup through the API: a booking arriving today in a free, clean room.
  const marcApi = await apiAs(STAFF.marc);
  const free = (await marcApi.get(`/rooms/free?from=${iso(0)}&to=${iso(1)}`)) as Room[];
  const room = free.find((r) => r.status === 'available');
  expect(room, 'a clean room free tonight in the seed').toBeTruthy();
  const res = await marcApi.post('/reservations', {
    guest: { name: 'Jules Endtoend', phone: '+241 07 55 44 33' },
    roomType: room!.type,
    roomId: room!.id,
    checkIn: iso(0),
    checkOut: iso(1),
    adults: 1,
    channel: 'walk-in',
  });
  expect(res.status).toBe('confirmed');

  // Housekeeping (Amina) keeps her board open in her own browser.
  const amina = await personPage(browser, STAFF.amina);
  await amina.goto('/housekeeping');
  await expect(amina.getByText('Start').first()).toBeVisible();
  await expect(boardCard(amina, room!.number).getByRole('button', { name: 'Start' })).toHaveCount(0);

  // Reception (Marc): check in from the reservations list.
  await signInStaff(page, STAFF.marc);
  await page.goto('/reservations');
  await page.getByRole('tab', { name: 'List' }).click();
  await page.getByPlaceholder('Guest, ref or room…').fill(res.ref);
  await page.getByRole('row', { name: new RegExp(res.ref) }).click();
  const detail = page.getByRole('dialog');
  await detail.getByRole('button', { name: 'Check in' }).click();
  await expect(detail.getByRole('button', { name: 'Check out' })).toBeVisible();
  await page.keyboard.press('Escape');

  // Take the balance in cash on the folio, then settle and check out.
  await page.goto(`/billing?folio=${res.id}`);
  await page.getByRole('button', { name: 'Take payment' }).click();
  await page.getByRole('button', { name: 'Cash' }).click();
  await page.getByRole('button', { name: 'Record' }).click();
  await page.getByRole('button', { name: 'Settle & check out' }).click();
  await expect(page.getByText('Settled & checked out')).toBeVisible();
  const after = await marcApi.get(`/reservations/${res.id}`);
  expect(after.status).toBe('checked-out');
  expect(after.balance).toBe(0);

  // The room appears on Amina's board without a reload; she cleans and inspects it.
  const card = boardCard(amina, room!.number);
  await expect(card.getByRole('button', { name: 'Start' }), 'the room appears on the housekeeping board without a reload').toBeVisible({ timeout: 15_000 });
  await card.getByRole('button', { name: 'Start' }).click();
  await card.getByRole('button', { name: 'Done' }).click();
  await card.getByRole('button', { name: 'Pass inspection' }).click();
  await expect(card.getByText('Clean · ready to sell')).toBeVisible();

  // Reception is told live, and the room is for sale again.
  await expect(page.getByText(`Room ${room!.number} is clean and ready`)).toBeVisible();
  const rooms = (await marcApi.get('/rooms')) as Room[];
  expect(rooms.find((r) => r.id === room!.id)?.status).toBe('available');

  await amina.context().close();
});
