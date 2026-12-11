import { defineConfig, devices } from '@playwright/test';

/**
 * End-to-end tests: `npm run e2e` (Docker must be running: Postgres on 5442).
 *
 * - `api`: the app on its own API (:8089) and a fresh `smartstay_e2e` database with the dev demo data, through Vite
 *   on :5176. One worker: the flows share that database.
 * - `demo`: the Vercel build's mock data through Vite on :5177.
 *
 * Your dev servers (8088, 5174/5175) and dev database are never used. E2E_REUSE=1 keeps servers that are already
 * running on these ports (faster while writing tests; the database is then not reset).
 */
const reuse = !!process.env.E2E_REUSE;

export default defineConfig({
  testDir: './e2e',
  timeout: 60_000,
  expect: { timeout: 10_000 },
  fullyParallel: false,
  reporter: [['list'], ['html', { open: 'never' }]],
  use: {
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
    locale: 'en-GB',
    timezoneId: 'Africa/Libreville',
  },
  projects: [
    {
      name: 'demo',
      testMatch: /demo\.spec\.ts/,
      fullyParallel: true,
      use: { ...devices['Desktop Chrome'], baseURL: 'http://localhost:5177' },
    },
    {
      name: 'api',
      testIgnore: /demo\.spec\.ts/,
      workers: 1,
      use: { ...devices['Desktop Chrome'], baseURL: 'http://localhost:5176' },
    },
  ],
  webServer: [
    {
      command: 'e2e/start-api.sh',
      url: 'http://localhost:8089/api/meta',
      timeout: 180_000,
      reuseExistingServer: reuse,
      stdout: 'ignore',
      stderr: 'pipe',
    },
    {
      command: 'npx vite --mode api --port 5176 --strictPort',
      url: 'http://localhost:5176',
      env: { VITE_API_TARGET: 'http://localhost:8089' },
      reuseExistingServer: reuse,
    },
    {
      command: 'npx vite --port 5177 --strictPort',
      url: 'http://localhost:5177',
      reuseExistingServer: reuse,
    },
  ],
});
