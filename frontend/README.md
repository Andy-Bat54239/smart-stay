# SmartStay · Auberge Le Philo — frontend

React frontend for the AI-Based Hostel Management System, rebuilt from the Figma prototype in
`../../AI Hostel Management Prototype` with the same brand (green, gold and cream; EN/FR; FCFA).

## Run

```bash
npm install
npm run dev
```

Build with `npm run build`; type-check with `npm run typecheck`; end-to-end tests with `npm run e2e` (see
[End-to-end tests](#end-to-end-tests)).

## Demo data or the real API

`VITE_DATA_SOURCE` picks where the data comes from:

| Command | Data | Sign-in |
|---|---|---|
| `npm run dev` (and the Vercel build) | `mock`: demo data in `src/data/seed.ts` / `seed2.ts`, in memory; a reload resets it | pick a role, any 6-digit code |
| `npm run dev:api` (loads `.env.api`) | `api`: the Spring Boot backend, through the `/api` proxy to `http://localhost:8088` (`VITE_API_TARGET` to change it) | real accounts; staff get an SMS code |

For API mode, start the backend first (see `../backend/README.md`). The demo accounts use the dev password from
`backend/src/main/resources/application-dev.yml`; with no SMS provider yet, codes are in the API log and in the
`outbound_message` table.

In API mode:

- `src/api/` holds the client (session cookie, CSRF header, error codes → EN/FR text in `errors.ts`), the API types
  and mappers, and `sync.ts`, which loads what the signed-in role may see and sends store actions to the API.
- The store keeps its shape: after sign-in it loads rooms, guests, bookings, charges, payments, staff, the
  permission matrix, the audit log and the activity feed, and reloads them after each change. `dispatch` resolves
  `false` (and shows the server's message) when the API refuses a change.
- Airtel and Moov payments send a push request and follow it until the payer answers (billing page and the 30 %
  deposit in the booking wizard). Availability and prices come from the public `/api/availability`.
- Pages follow `/api/events` (`src/api/live.ts`): when someone else changes data the store reloads, and new
  notices for the user pop up as toasts. The notification centre, guests' contact preferences, the messages
  sent to a guest and the channel status come from the API.
- Housekeeping runs on the API: the board moves cleaning tasks (to clean → in progress → inspection → ready, a
  reason for maintenance), the team, stock, lost & found and team performance come from the server, and the CSV
  is the server's report. The housekeeper's dashboard queue uses the same tasks. In demo mode the store mirrors
  the same rules (`followRooms` in `store.tsx`).
- Automated messages and broadcasts run on the API for managers and admins: rule switches and channel order,
  the composer (promotion or notice, real recipient counts, a set time, cancel) and the history with delivered
  counts. "Best time (AI)" only exists in demo mode.
- Reports run on the API: a period (this month, last month, the last 30 days, this year or any dates), KPIs
  against the previous period of the same length, revenue by day/week/month/year, channels, nationalities,
  length of stay and the builder, all computed by the server (`src/api/reports.ts`). PDF and Excel files come
  from the server, and scheduled reports are emailed to staff accounts (managers and admins set them up). The
  executive summary is still scripted, but written from the period's real figures; the forecast accuracy card
  shows the real backtest, and the forecast can be scheduled too.
- Forecasting runs on the API (`store.forecast`, from `/api/forecast`): the forecast learnt from the hotel's own
  bookings by the Python service in `ai/`, made every night and kept on the server. The page shows its time and
  a banner when it is out of date or the service can't be reached; managers and admins refresh it, add local
  events (the forecast updates), and accept or dismiss the price suggestions, which are recorded and audited
  but never change the room prices. The what-if simulator, the assistant's forecast answers, the copilot and
  the admin dashboard read the same forecast (`forecastSeries` in `src/data/forecast.ts`). PDF and Excel come
  from the server. In demo mode the page keeps its scripted curve.
- The assistant runs on the API: the copilot (⌘J), the landing page's "Ask" box and the Assistant page talk to
  Philo through `/api/assistant` (`src/api/assistant.ts`, `components/ai/AIContext.tsx`). Replies stream in with
  the tools Philo is using; signed-in guests confirm the bookings and cancellations it proposes on a card,
  visitors get a "Book a stay" button, ratings are saved, and "Talk to a person" hands the chat to the reception,
  whose replies appear in the chat. Staff get read-only answers from what their role can see. On the Assistant
  page the reception takes chats over, replies, hands them back or closes them (live), edits the FAQ Philo
  answers from and the questions it couldn't answer, and sees the week's numbers
  (`components/assistant/LiveAssistant.tsx`). The per-page copilot insights stay computed in the browser.
- Security on the API: the Users tab lists access requests (approve with an end date, or refuse) and the
  personal grants (revoke) (`components/security/AccessAdmin.tsx`); the Security tab shows the alerts (mark as
  expected), the signed-in staff devices (sign one out), the timeout, lockout, new-device and retention settings,
  honest data-protection indicators (`components/security/SecurityOverview.tsx`) and the database backups with
  Back up now (`components/security/Backups.tsx`); the audit export
  downloads the server's CSV. Staff who open a page their access doesn't include get a "No access" screen with
  "Request access", also in the user menu (`components/security/RequestAccess.tsx`). A decision reaches the
  person live (`permissions` event → `/auth/me`), and the sidebar marks personal access with its end date.
- Billing on the API: the folio's Email sends the invoice PDF to the guest and PDF downloads the server's file;
  the split bill gives each share (2–4, adding up to the balance) its own Airtel/Moov request and status
  (`components/billing/SplitBill.tsx`); the settings tab saves the tax lines and adds, edits and turns off promo
  codes (`components/billing/BillingSettings.tsx`). Folios and quotes use each booking's own tax rates
  (`taxLines`, `ratesOf` in `store.tsx`); the booking wizard gets the current ones from `/api/quote`. Guests get
  goodwill points with a reason and a points history (`components/LoyaltyHistory.tsx`); the guest dashboard
  shows their history and their invoices to download. Roles that see billing but not reservations (finance) load the
  bookings from `/api/billing/folios`.

## End-to-end tests

Playwright runs the main journeys in Chromium. Docker must be running (`docker compose up -d` for Postgres on
5442); nothing else needs to be started.

```bash
npm run e2e            # everything, about a minute
npm run e2e:ui         # Playwright's UI mode: pick a test, watch it, step through it
npm run e2e:report     # the HTML report of the last run
npm run e2e:typecheck  # type-check the tests
npx playwright test e2e/front-desk.spec.ts   # one file
```

The first time, download the browser with `npx playwright install chromium`.

- **Its own servers and data:** each run recreates a `smartstay_e2e` database in the same Postgres container and
  starts its own API on **8089** (profiles `dev,e2e`: the dev demo data, timed jobs off; `backend/src/main/
  resources/application-e2e.yml`), Vite on **5176** (API mode) and **5177** (demo data). Your dev servers and
  dev database are never used, and the test servers stop when the run ends. `E2E_REUSE=1` keeps test servers that
  are already running (faster while writing a test, but the database is then not reset).
- **What's covered:**

  | File | What it checks |
  |---|---|
  | `demo.spec.ts` | Demo data (the Vercel build): the landing page's availability check and wizard; every page in each role's menu opens without console errors |
  | `booking.spec.ts` | Staff sign-in with the SMS code; a guest signs up with the code sent by email, books in the wizard and pays the deposit with Airtel (sandbox); a failed deposit keeps the booking |
  | `front-desk.spec.ts` | Check-in, cash payment and check-out; the room appears live on the housekeeping board (second browser), is cleaned and inspected; reception gets "clean and ready" |
  | `security.spec.ts` | An access request from the no-access screen, approved and revoked live; lockout after wrong passwords with an alert and an audit entry; Back up now |

- **How they work:** tests find things by role, label and text in English (no test ids), so an input without a
  label is also a test failure. Codes are read from `outbound_message` (`e2e/support/db.ts`); the demo password is
  read from `application-dev.yml`. Two people at once use two browser contexts (`personPage`). Back up now is
  checked by playing the backup service in `e2e/.backups/`.
- **Not covered:** the assistant (real Claude calls cost money) and the forecast (needs the Python service); their
  own test suites cover them.
- **A failure** keeps a screenshot and a trace in `test-results/` (`npx playwright show-trace …/trace.zip`:
  every step, the page, the network and the console). Nothing is uploaded.

## Stack

Vite 6 · React 18 · TypeScript · Tailwind CSS 4 · Radix UI · cmdk · Recharts · Motion · date-fns.
The store (`src/data/store.tsx`) holds the data in memory, from the demo seed or from the API (see above).

## Pages

| Area | Route | Highlights |
|---|---|---|
| Landing | `/` | Live availability search, ask-the-AI box, 2-night packages, experiences, events, getting there |
| Login / Register | `/login`, `/register` | Guest/staff login, SMS 2-step code for staff; guest sign-up with password strength meter, ID details, preferences and SMS/email verification |
| Dashboards | `/dashboard` | A separate view for each of the 6 roles, including the what-if forecast simulator |
| Reservations | `/reservations` | 14-day room timeline, list view, filters, detail drawer with AI room match, CSV export |
| Rooms | `/rooms` | Floor plan for floors 1–4, drag or tap to assign, 30-day heat map, 3D stack view |
| Guests | `/guests` | Directory with filters, profile drawer (stays, spend, loyalty, preferences, notes, messages, blacklist), ID reveal recorded in the audit log, walk-in registration, CSV export |
| Housekeeping | `/housekeeping` | Drag-and-drop status board (to clean → in progress → inspection → ready, plus maintenance), cleaner assignment, lost & found, linen stock, team performance |
| Billing | `/billing` | Printable invoices (PDF via print; a server PDF and email in API mode), charges, discounts and promo codes, split bill, deposits and refunds, simulated Airtel/Moov payments, reconciliation, tax settings |
| AI Forecasting | `/forecasting` | What-if simulator, demand heat map by room type, dynamic pricing recommendations, local events that update the forecast, staffing plan, overbooking alerts, accuracy tracking |
| Reports & BI | `/reports` | Occupancy, ADR, RevPAR and GOPPAR; revenue by day/week/month/year; channels; nationalities; length of stay; custom report builder; scheduled reports; AI executive summary |
| Assistant | `/assistant` | Guests: full-page chat (EN/FR). Staff: inbox for chats handed to a person (take over, reply, hand back, close), a chat with Philo, the FAQ it answers from and its unanswered questions |
| Notifications | `/notifications` | Notification center, broadcast composer with WhatsApp preview and AI draft, automated messages, integration status; guests set their contact preferences here |
| Security & Access | `/security` | Staff accounts (create, change role, suspend), access requests, guest CSV import/export, editable permission matrix, audit log with filters and export, sessions, anomaly alerts, MFA and data-retention settings |

On every page:
- **⌘K / Ctrl+K**: command bar to search rooms, guests and bookings, run actions, or ask the AI.
- **⌘J / Ctrl+J**: Philo AI copilot panel, with insights for the current page, voice input and answer rating.
- A light/dark toggle, an EN/FR toggle, a notification bell, and a booking wizard.
- The avatar menu switches the demo role.

The sidebar follows the permission matrix in Security → Permissions: changing a cell changes what that role can open.
Every action (bookings, payments, discounts, ID reveals, permission changes…) is written to the audit log.

In demo mode the AI gives scripted answers (`src/components/ai/brain.ts`), worked out from the live mock data, and
makes no network calls. In API mode Philo is Claude (Anthropic), through the backend and the `ai/` service: chat
messages are sent to Anthropic to be answered.

## Values to confirm with the client

- Add-on prices for boat (20 000), quad (15 000) and late checkout (10 000) are placeholders. Transport
  (5 000) and buffet (10 000) come from Le Philo's flyers.
- The 10% VAT comes from the prototype's invoices; the 5% service charge (off) is a placeholder. Both are
  editable in API mode (Billing → Tax & promos).
- Loyalty: 1 point per 1 000 FCFA of a stay before tax, 100 welcome points, tiers at 500 / 2 000 / 5 000
  points (`src/lib/loyalty.ts`) and goodwill of up to 1 000 points at a time are demo values.
- The demo forecast model and its accuracy (94.3%) are invented; in API mode the accuracy is measured. Gabon's
  public holidays (`ai/forecast/holidays.py`, Eid dates for 2025–2028 only), the price suggestion rules
  (≥ 92 % → +15 %, ≥ 82 % → +10 %, ≤ 50 % → −10 %, ≤ 40 % → −15 %), the overbooking threshold (95 %), the
  staffing ratios and the price elasticity (−0.9) are demo values (`smartstay.forecast.*` in the backend).
- GOPPAR assumes operating costs of 58% of revenue, and OTA bookings a 15% commission (demo values, also
  `smartstay.reports.*` in the backend).
- The hotel phone (+241 074 10 60 80), the directions in the pre-arrival message (Ozouri, 37 km from Port-Gentil,
  shuttle from CECADO Matanda) and the 30% deposit come from the prototype.
- The assistant's FAQ (check-in and check-out times, directions and shuttle, payment, the 48-hour cancellation
  policy, package prices, activities) comes from the prototype and the hotel's site; its limits (1 000
  characters a message, 20 visitor messages an hour, 500 replies a day, proposals valid 30 minutes, chats kept
  30 days for visitors) are demo values (`smartstay.assistant.*` in the backend).
- Security: the 30-minute idle timeout, the lock after 5 wrong passwords, keeping guest profiles 36 months and
  signed-in chats 6 months, and the alert thresholds (3 wrong codes in 15 min, sign-ins 00:00–05:00, guest
  exports outside 07:00–21:00 or twice a day, more than 5 ID reveals an hour, 5 discounts or 3 refunds a day)
  are demo values. Anonymising old guests stays off until the hotel confirms it.
- Promo codes (PHILO10, FIDELE15, TOMBOLA), staff names other than the prototype's, and linen stock levels are demo data.
