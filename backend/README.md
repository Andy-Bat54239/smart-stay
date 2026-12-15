# SmartStay API

Spring Boot 4.2 on Java 25 (builds with JDK 25 or newer), PostgreSQL 18, Flyway, Spring Session JDBC.

## Run

```bash
docker compose up -d          # from the repo root: PostgreSQL on 5442, Mailpit on 1025/8025, the AI service on 8090, nightly backups
./mvnw spring-boot:run -Dspring-boot.run.profiles=dev
```

- API: http://localhost:8088 (`GET /api/meta` is public; everything else under `/api` needs a session)
- Swagger UI: http://localhost:8088/swagger-ui.html
- Health: http://localhost:8088/actuator/health
- Mailpit inbox (emails sent in dev): http://localhost:8025

## Demo accounts (dev profile)

On an empty database the `dev` profile creates the frontend's demo users (`DevDataSeeder`) and its demo hotel
(`DevHotelSeeder`: 12 rooms, 10 guests, 16 bookings dated relative to today, refs LP-4810…). They all use the
password in `smartstay.dev.password` (`application-dev.yml`).

| Email | Role | Notes |
|---|---|---|
| admin@lephilo.ga | admin | SMS code at sign-in |
| sophie@lephilo.ga | manager | SMS code |
| marc@lephilo.ga, nadege@lephilo.ga | receptionist | SMS code |
| amina@lephilo.ga, rodrigue@lephilo.ga | housekeeping | SMS code |
| estelle@lephilo.ga | housekeeping | no MFA |
| pierre@lephilo.ga | finance | SMS code |
| herve@lephilo.ga | receptionist | suspended |
| client@lephilo.ga | guest (Jean Amvam) | no code |

There is no SMS provider yet. With the `dev` profile every SMS (sign-in codes) arrives as an email in Mailpit at
http://localhost:8025, subject `SMS to <phone>` (`MailpitSmsSender`, `smartstay.messaging.sms.provider: mailpit`), and
emails (staff invitations, guest codes) go there too. Without `dev` the SMS is only written to the API log (`SMS to …`).

## Sign-in and access

- Call `GET /api/auth/csrf` first: it sets the `XSRF-TOKEN` cookie. Every POST/PUT/PATCH/DELETE sends it back in the `X-XSRF-TOKEN` header.
- `POST /api/auth/login` → `{"status":"signed-in","user":…}` or, for staff with MFA, `{"status":"mfa","challenge":{challengeId, channel, destination}}`, then `POST /api/auth/mfa` with the 6-digit code. Codes expire after 5 min, work once, and burn after 5 wrong tries; `POST /api/auth/resend` sends a new one (30 s cooldown).
- Guests sign up with `POST /api/auth/register` (code by SMS or email) and `POST /api/auth/register/verify`.
- Staff are invited by an admin (`POST /api/staff`, activation code by email) and choose a password with `POST /api/auth/activate`.
- Wrong passwords suspend the account after the number set in Security → settings (default 5). Suspending someone or changing their role signs them out everywhere.
- The session is the `SMARTSTAY_SESSION` cookie (HttpOnly, SameSite=Lax), stored in PostgreSQL by Spring Session.
- `GET /api/auth/me` returns the user, their effective permissions (role + personal grants, see Security) and their active `grants`. Endpoints declare the module and level they need with `@RequiresPermission`; the matrix is edited with `PUT /api/permissions/{role}/{module}`.
- Every change and every sign-in is written to the audit log (`GET /api/audit`, filters `cat`, `risk`, `flagged`, `q`, `from`, `to`; `GET /api/audit/export.csv` with the same filters, up to 50 000 rows, audited). The audit log is never deleted automatically.

## Rooms, guests and bookings

| Endpoint | Who | What |
|---|---|---|
| `GET /api/availability?from&to` | public | free units, lowest price and capacity per room type |
| `GET /api/add-ons`, `GET /api/quote?roomType&from&to&adults&addOns` | public | add-on catalogue and stay price (room × nights + add-ons + the current tax lines, `taxes` one per line) |
| `GET /api/rooms`, `GET /api/rooms/free?from&to` | rooms: view | rooms; rooms bookable on all those nights |
| `PATCH /api/rooms/{id}/status` | rooms: edit | housekeeping and front-desk status changes ("occupied" only comes from a check-in); `note` says why a room goes into maintenance |
| `GET/POST /api/guests`, `PATCH /api/guests/{id}` | guests | directory (ID numbers masked), walk-in registration, edits |
| `POST/DELETE /api/guests/{id}/blacklist`, `POST /api/guests/{id}/reveal-id`, `GET /api/guests/export.csv` | guests | audited actions |
| `GET /api/guests/page?q&nationality&filter&sort&page&size` | guests | the directory one page at a time; each row is `{guest, spent, nights, inHouse, next, last}` (non-cancelled stays); `filter` all/inhouse/vip/upcoming/blacklist, `sort` spent/name/loyalty |
| `GET /api/guests/summary`, `GET /api/guests/{id}/row`, `GET /api/guests/nationalities` | guests | header figures (total, in house, repeat, points); one guest's row (the profile); the nationality filter |
| `GET /api/me/guest` | a guest | their own profile |
| `GET/POST /api/reservations`, `POST /api/reservations/{id}/assign`, `POST /api/reservations/{id}/status` | reservations | bookings, room assignment, pending → confirmed → checked-in → checked-out (cancel from pending/confirmed) |
| `GET /api/reservations/page?q&status&from&to&guestId&sort&page&size`, `GET /api/reservations/export.csv` | reservations (export: staff) | booking history one page at a time, newest first (`sort=checkIn` oldest first), with `counts` per status ignoring the status filter; `q` matches ref, guest name and room number; the CSV is audited |
| `GET /api/activity` | staff with dashboard | activity feed |

- A room can never be booked twice for the same night: the service checks first, and a PostgreSQL exclusion
  constraint (`reservation_no_overlap`) rejects any overlap that slips through (answered as `room-unavailable`).
- Guests only see their own bookings, always book for themselves without choosing a room, and can only cancel before arrival.
- Check-in needs an assigned room that is available or reserved; it makes the room occupied. Check-out makes it dirty.
- Prices are worked out on the server; the room rate and add-on prices are kept on the booking as they were when booked.
- "Today" is the auberge's date (`smartstay.timezone`, Africa/Libreville).
- **Working set and paging.** `scope=current` on `/api/reservations`, `/api/guests`, `/api/billing/folios`,
  `/api/payments` and `/api/charges` returns only what the frontend keeps in its store: stays that ended in the last
  90 days or later (`ReservationService.WINDOW_DAYS`), bookings still pending/confirmed/in house, older stays that
  still owe money, their guests plus VIPs, blacklisted and recently added guests, and those bookings' money. History
  is read through the `/page` endpoints, which answer `{items, total, page, size}` (`common/PageOf`, size 1–100,
  default 25). The `folio_balance` view (V23) gives each booking's subtotal, total, paid and balance in SQL with
  `FolioService`'s maths (`ReservationPagingTest` compares the two).

## Billing and mobile money

A folio is computed on the server the same way as `folio()` in the frontend: room × nights at the rate kept on
the booking, add-ons, extra charges and discounts, then the tax lines, minus payments. Bookings carry `total`,
`paid`, `balance` and the tax rates they were made with (`vatRate`, `serviceRate`). Amounts sent by the client
are always checked against it.

**Tax lines** (`tax_line`, V20): VAT (10 %, on) and a service charge (5 %, off), both on the subtotal (rooms,
add-ons, charges, discounts); the service charge isn't taxed itself. Each line is `round(subtotal × rate)`. A
booking keeps the rates in force when it was made (`reservation.vat_bp`/`service_bp`), so changing a rate never
changes an existing invoice. Finance, managers and admins change them (`billing-settings-not-allowed` for
others); each change is audited (settings, medium).

**Promo codes** (`promo_code`): `CODE` of 3–20 letters/digits, 1–50 %, EN/FR labels. They are never deleted
(discounts point to them), only turned off; a discount already given keeps its amount.

**Invoices** are made on request from the folio, not stored: an A4 PDF (`billing/InvoicePdf`, OpenPDF) in the
guest's language, numbered `FAC-` + the booking number. Emailing one sends the `INVOICE` template with the PDF
attached, whatever the guest's contact preferences say (staff asked for it); it shows in the guest's message
history and is audited (guest data).

| Endpoint | Who | Notes |
|---|---|---|
| `GET /api/reservations/{id}/folio` | billing view; guests for their own bookings | lines, tax, payments, balance, `paid`/`partial`/`unpaid` |
| `POST /api/reservations/{id}/charges` | billing edit | `service`, `fnb` or `damage` |
| `POST /api/reservations/{id}/discounts` | billing edit | promo `code` or `pct` (1–50) of the subtotal; audited medium, high above 15 % |
| `POST /api/reservations/{id}/payments` | billing edit | cash, card, bank; at most the balance |
| `POST /api/reservations/{id}/refunds` | finance, manager, admin | at most what was paid; audited medium |
| `POST /api/payments/mobile-money` | billing edit; guests for their own bookings | Airtel/Moov push request; optional `Idempotency-Key` header |
| `GET /api/payments/intents/{id}` | same | poll until `succeeded`, `failed` or `expired` |
| `POST /api/payments/callback/{provider}` | public, signed | provider callback; no session or CSRF |
| `GET /api/billing/folios` | billing view (staff) | every booking with its folio totals, as `/api/reservations` but without notes: finance sees billing, not reservations; the `reservations` live topic also goes to billing viewers |
| `GET /api/billing/folios/page` | billing view (staff) | the same, one page at a time over the whole history; `q` matches ref, guest name and room number; `filter` (`open`, `due`, `paid`, `all`) gives the billing page's list: no cancelled bookings, largest balance first. Without it, newest first |
| `GET /api/billing/export.csv` | billing view (staff) | the financial report: every folio not cancelled (largest balance first), then the whole payment ledger; audited |
| `GET /api/billing/folios/{id}` | billing view (staff) | one booking (no note) with its charges and payments, also when it is outside `scope=current` |
| `GET /api/payments`, `GET /api/charges`, `GET /api/billing/reconciliation` | billing view | ledger, extra charges and discounts (`reservationId` optional), totals by method; `scope=current` for the working set |
| `GET /api/payments/page?method&from&to&page&size` | billing view | the ledger one page at a time, newest first |
| `GET /api/reservations/{id}/invoice.pdf?lang=en\|fr` | billing view; guests for their own bookings | the invoice PDF (the guest's language by default) |
| `POST /api/reservations/{id}/invoice/email` | billing edit | emails the PDF to the guest → `{to, invoiceNo}`; `guest-no-email` |
| `GET /api/tax-lines`, `PUT /api/tax-lines/{code}` | billing view; edit: finance, manager, admin | `{rate 0–0.30, active}`; `invalid-tax` |
| `GET /api/promo-codes` | billing view | active codes (all codes for finance, managers, admins) |
| `POST /api/promo-codes`, `PATCH /api/promo-codes/{code}` | billing edit: finance, manager, admin | `{code, pct, en, fr}` / `{pct, en, fr, active}`; `promo-exists`, `invalid-promo` |

Mobile money goes through the `MobileMoneyGateway` interface (`payments/`). Each succeeded request becomes exactly
one payment: settling locks the request row and only acts while it is pending, and `payment.intent_id` is unique.
A booking may have several requests waiting at once (a split bill): each to a different phone
(`payment-in-progress` for the same phone twice), and together at most the balance (`pending-exceeds-balance`).
Requests are settled by whichever comes first: a poll, the provider's callback, or the background sweep
(every 15 s), which also expires requests nobody answered within `intent-ttl` (2 min).

Until a provider is chosen, `smartstay.payments.mobile-money.provider: sandbox` simulates the guest's answer
after 4 s, by the phone number's last two digits:

| Phone ends in | Result |
|---|---|
| 00 | fails, `insufficient-funds` |
| 98 | fails, `cancelled-by-user` |
| 99 | never answers (expires) |
| anything else | succeeds |

Sandbox callbacks are signed: header `X-Sandbox-Signature` = hex HMAC-SHA256 of the body with
`smartstay.payments.sandbox.secret`. Body: `{"providerRef":"…","status":"succeeded|failed","reason":"…","operatorRef":"…"}`.
A real provider's callbacks need a public URL, so testing one locally will need a tunnel.

Guests get a booking confirmation and a receipt for each payment, sent once after the change commits, on the
first channel (email, SMS, WhatsApp) their contact preferences allow and they have details for; a failed send
never undoes the change. The language is the guest's account language, or French without an account.

In dev, `DevBillingSeeder` adds the frontend's demo payments and charges to bookings LP-4810…LP-4825.

## Loyalty points

`guest.loyalty` is the balance; every change to it is a `loyalty_entry` (V21) written in the same transaction
through the `Guest` entity, so the history always adds up to the balance. Kinds: `welcome` (100 points at
sign-up), `stay` (at check-out, 1 point per 1 000 FCFA of the stay before tax, once per booking;
`smartstay.loyalty.points-per-thousand`, a demo value), `goodwill` (staff, with a reason) and `opening` (the
balance a guest had before the history existed; `DevLoyaltySeeder` adds it for the demo guests). Guests get no
message when they earn points, and points can't be redeemed or removed yet.

| Endpoint | Who | Notes |
|---|---|---|
| `GET /api/guests/{id}/loyalty` | guests view | `{balance, entries: [{points, kind, ref, note, by, at}]}` |
| `POST /api/guests/{id}/loyalty` | guests edit | `{points 1–1 000, note}`; audited (guest data, medium); `invalid-points`, `points-reason-required` |
| `GET /api/me/loyalty` | the signed-in guest | their own history |

## Housekeeping

| Endpoint | Who | What |
|---|---|---|
| `GET /api/housekeeping/tasks` | housekeeping: view | open cleaning tasks, one per dirty room, with the room, assignee and priority |
| `POST /api/housekeeping/tasks/{id}/stage` | housekeeping: edit | `todo`, `in-progress`, `inspection`, `done` (inspected: the room becomes available) |
| `POST /api/housekeeping/tasks/{id}/assign` | housekeeping: edit | `{assigneeId}` (an active housekeeper) or `null` |
| `GET /api/housekeeping/team` | housekeeping: view | active housekeeping staff (that role can't read `/api/staff`) |
| `GET /api/housekeeping/performance?days=7` | housekeeping: view | rooms inspected per cleaner per day, average minutes from start to "cleaned" |
| `GET /api/housekeeping/report.csv?days=7` | housekeeping: view | rooms and their cleaning stage, stock, rooms inspected in the period; audited |
| `GET/POST /api/lost-found`, `PATCH /api/lost-found/{id}` | housekeeping (view / edit) | found items; `stored` → `claimed` or `disposed`; audited |
| `GET/POST /api/stock`, `POST /api/stock/{id}/movements` | housekeeping (view / edit) | linen and supplies; `{delta, reason: restock\|use\|adjust}`; audited |

- A task follows the room, whoever changes it (`RoomStatusChanged`, published by `RoomService` and by check-outs
  and room moves): the room becomes dirty → a `todo` task; maintenance keeps it; available, reserved or occupied
  without an inspection → the task is `cancelled` (not counted as cleaned).
- Stages can move back and forth, but `done` only comes after `inspection` (`inspect-first`), and nothing moves
  while the room is in maintenance. Starting a task gives it to the housekeeper who starts it if nobody has it.
- Priority: `high` if a guest arrives in that room today, `medium` if an arrival of that type still has no room.
- Stock: quantities only change through movements. Daily use is the average of the last 14 days of recorded
  use once an item has a week of it, the item's configured figure before that. Dropping under 3 days left posts
  one notice to housekeeping. `POST /api/stock` adds an item (there is no screen for it yet).
- The dev profile seeds the demo stock, lost & found and a week of inspected rooms (`DevHousekeepingSeeder`).

## Notifications and live updates

| Endpoint | Who | Notes |
|---|---|---|
| `GET /api/events` | signed in | Server-Sent Events: `ready`, `change` (`{topics}`), `notice` (`{notice, mine}`), a comment every 25 s |
| `GET /api/notices` | signed in | notices for my role (or me), last 30 days, newest first, with `read` per person |
| `POST /api/notices/{id}/read`, `POST /api/notices/read-all` | signed in | |
| `GET`/`PUT /api/me/notification-prefs` | guests | `{booking, reminders, promos} × {email, sms, whatsapp}` |
| `GET`/`PUT /api/guests/{id}/notification-prefs` | guests view / edit (staff) | same; audited |
| `GET /api/messaging/status` | notifications view (staff) | provider per channel, sent/failed in 30 days, open live streams |
| `GET /api/messages` | notifications edit (staff) | messages sent, `guestId`/`channel` filters, paged; sign-in codes never shown |

Live updates: services call `Live.changed(Topic…)` inside the change's transaction; after the commit
`LiveHub` sends each open stream the topics its role can view (guests also get `reservations` and `billing`
for their own data). Pages then reload through the normal endpoints, so the stream carries no data a role
couldn't read. Notices (`NoticeService.post`) are pushed the same way to the roles they're for. An open stream
keeps the session alive (it is a request), so an idle tab stays signed in until it is closed or the 8 h session ends.

Notices posted today: web bookings and guest cancellations (front desk), check-ins (manager), check-outs (room to
clean, housekeeping), room ready / back in service (front desk), maintenance with its reason (front desk and
housekeeping, urgent), low stock (housekeeping), mobile-money requests that failed or expired (front desk and finance), gateway payments received
(finance), accounts locked after 5 wrong passwords (admins, urgent).

Contact preferences: unset pairs default to booking messages on every channel, reminders by SMS and WhatsApp,
offers by email. Offers also need marketing consent: saving any offer channel on gives it, all off withdraws it.
WhatsApp goes through `WhatsappSender`; `smartstay.messaging.whatsapp.provider: log` (the default) only writes it
to the log.

## Automated messages and broadcasts

| Endpoint | Who | Notes |
|---|---|---|
| `GET /api/automations` | notifications view (staff) | rules R1–R6: `on`, `channels` in the order they are tried, `sent30` |
| `PATCH /api/automations/{id}` | managers and admins | `{on?, channels?}`; audited |
| `GET /api/broadcasts` | notifications view (staff) | last 100, newest first: `kind`, `audience`, `status`, `sent` (recipients), `delivered`, `failed` |
| `GET /api/broadcasts/reach?kind&channels` | managers and admins | recipients per audience for that kind and those channels |
| `POST /api/broadcasts` | managers and admins | `{title, body, kind: promo\|notice, audience, channels, scheduledAt?}`; audited |
| `DELETE /api/broadcasts/{id}` | managers and admins | cancels a scheduled broadcast; audited |

Automated messages (`automations/`): each rule sends at most once per booking (`auto_send`), one message on the
first of its channels the guest accepts for that kind of message and has details for, in the guest's language.
A guest who accepts none of them is marked done for that rule and isn't asked again. R1 (booking confirmation) goes out with the
booking. `Reminders` runs the others every 15 minutes (`MessagingSchedule`), only between 07:00 and 21:00 hotel
time, and each sends only while it is still useful, so a missed run catches up but nothing goes out late:

| Rule | Sent |
|---|---|
| R2 pre-arrival + directions | arriving in 1 or 2 days (pending or confirmed) |
| R3 check-in reminder | on the arrival day |
| R4 check-out reminder | on the departure day from 08:00, while checked in |
| R5 thank-you | 1 to 3 days after check-out |
| R6 deposit reminder (off by default) | booked 24 h ago or more, nothing paid, before the arrival day |

The hotel phone, the directions and the 30 % deposit are `smartstay.hotel.*` in `application.yml` (to confirm
with the client). `smartstay.automations.enabled: false` stops both schedules (tests call the passes directly).

Broadcasts (`broadcasts/`): a `promo` goes only to guests who accept offers (marketing consent) on their offer
channels; a `notice` to everyone in the audience on their booking-message channels. Audiences: `all`, `past`
(checked out in the last 12 months), `upcoming` (arriving in the next 7 days), `inhouse`, `staff` (a notice in
the app for every staff role). Blacklisted guests are never included. Sent now, a broadcast comes back `sending`
with the expected recipients and goes out in the background; scheduled ones are sent by a check every minute
(taken `SCHEDULED` → `SENDING` first, so never twice). Opens can't be tracked with SMS/SMTP senders, so the
history shows delivered (accepted by the provider) and failed.

## Reports

| Endpoint | Who | Notes |
|---|---|---|
| `GET /api/reports/kpis?from&to` | reports view | `current` and `previous` (the same number of days just before): occupancy (%), nights sold, arrivals, room/services/total revenue, ADR, RevPAR, GOPPAR; `costRatio` |
| `GET /api/reports/revenue?from&to&grain=day\|week\|month\|year` | reports view | room and services revenue per day, week (from Monday), month or year |
| `GET /api/reports/mix?from&to` | reports view | channels (with commission), top 5 nationalities + "Other", length of stay (1, 2, 3, 4, 5–6, 7+), average nights |
| `GET /api/reports/breakdown?from&to&dim=month\|channel\|type\|nationality` | reports view | the report builder: revenue, nights, bookings, ADR per row |
| `GET /api/reports/export?report&from&to&format=pdf\|xlsx&lang?` | reports view | a file: `performance`, `revenue` (day by day), `arrivals` (arrivals and departures of `from`), `forecast` (the stored forecast for `from`–`to`), `custom` (+ `dim`, `metrics`); in the user's language by default; audited |
| `GET /api/report-schedules` | reports view | scheduled reports with recipients (`eligible` false: skipped), next and last run |
| `GET /api/report-schedules/recipients` | reports view | staff a report can go to |
| `POST /api/report-schedules` | managers and admins | `{name, report: performance\|revenue\|arrivals\|forecast, frequency: daily\|weekly\|monthly, time: "HH:mm", format, recipients: [userId]}`; audited |
| `PATCH /api/report-schedules/{id}` | managers and admins | any of those fields and `active`; audited |
| `DELETE /api/report-schedules/{id}` | managers and admins | audited |

Ranges are whole days in hotel time, `from` ≤ `to`, three years at most. Definitions (`reports/FactQueries`):

- Amounts are FCFA before tax, counted when earned. Room revenue counts on each night stayed: the stay's
  rate × nights, less its discounts, spread evenly over its nights. Add-ons count on the arrival day; other
  charges (bar, services, damage) on the day they are charged, in hotel time, whatever the booking's status.
- A night sold is a night of a checked-in or checked-out stay. Occupancy = nights sold ÷ (rooms × days), counting
  every room, those in maintenance included. ADR = room revenue ÷ nights sold; RevPAR = room revenue ÷ (rooms ×
  days); GOPPAR = total revenue × (1 − cost ratio) ÷ (rooms × days).
- Arrivals and the mixes count the checked-in and checked-out bookings that arrive in the period.
- `smartstay.reports.cost-ratio` (0.58) and `ota-commission` (0.15) are demo assumptions to confirm with the client.

Files are A4 PDFs in the hotel's colours (OpenPDF) or Excel workbooks with one sheet per table and numbers kept as
numbers (Apache POI). Scheduled reports go out by email with the file attached, at their time in hotel time: daily
(covering the day before), on Mondays (the previous Monday–Sunday) or on the 1st (the previous month); the arrivals
report always covers the day it is sent, and the forecast looks ahead from it (7 nights daily, 28 weekly, 90 monthly). Recipients are staff accounts; when it is sent, a report only goes to
those still active and allowed to view reports, each in their language. The check runs every minute with the
other schedules (`MessagingSchedule`); a run is taken by moving `next_run_at` first, so it is never sent twice,
and a run missed while the server was down is sent once, late, for the period it should have covered. Each run is
audited as a system action. In the dev profile, `DevHistorySeeder` adds a year of past stays (guests marked "Demo
history", no contact details) and `DevReportSeeder` three demo schedules.

## Forecasting

The occupancy forecast is computed by the Python service in [`ai/`](../ai/README.md) and stored here. Spring sends
it the rooms per type, the bookings of the last two years (not cancelled) and the manager's events; Python never
touches the database.

| Endpoint | Who | Notes |
|---|---|---|
| `GET /api/forecast?days=` (1–90, default 90) | forecasting view | the latest forecast: per night the hotel and each type (expected, occupancy, low–high, on the books, capacity), holiday, event points; `asOf`, `stale`, `lastAttemptFailed`; method, history days, MAPE, accuracy, the 8 weekly errors and the last 14 nights; events and holidays; price suggestions with their decisions; risk days; staffing; elasticity and prices |
| `POST /api/forecast/refresh` | forecasting edit | runs it now; `503 forecast-unavailable` if the service can't be reached |
| `POST /api/forecast/events` | forecasting edit | `{name, start, end, points 1–40}`, from today within the horizon; audited; refreshes the forecast |
| `DELETE /api/forecast/events/{id}` | forecasting edit | audited; refreshes the forecast |
| `POST /api/forecast/recommendations` | forecasting edit | `{date, roomType, change, decision: accepted\|dismissed}` for a suggestion currently offered; audited; **room prices never change** |

- **When it runs** (`ForecastSchedule`, off with `smartstay.forecast.scheduled: false`, as in tests): every night at
  02:00 hotel time, and every 10 minutes if there is no forecast from today yet (retrying a failure after 30
  minutes); after an event is added or removed; on Refresh. Runs are kept 90 days (the last good one always).
- **When the service is down** the failed run is recorded, the last good forecast stays (`stale`, with its time),
  and managers and admins get one notice per outage, not one per attempt.
- **Derived here, from the stored nights** (`smartstay.forecast.*`, demo values to confirm with the client):
  price suggestions for the next 14 nights per room type (≥ 92 % → +15 %, ≥ 82 % → +10 %, ≤ 50 % → −10 %,
  ≤ 40 % → −15 %, on the type's price; none for a type already sold out); overbooking risk over the next 30
  nights (a type forecast at 95 % or more with rooms left, or already more than full), posted once per night and
  type to the front desk, managers and admins; staffing for the next 7 nights (1 housekeeper per 5 rooms, at
  least 2; front desk 2, 3 above 9 rooms; kitchen 1 per 4 rooms, at least 2); the what-if elasticity (−0.9).
- Tests replace the service with `StubForecastClient` (`TestcontainersConfiguration`).

## The assistant

Philo answers on the website and in the staff copilot. Claude runs in the Python service ([`ai/`](../ai/README.md)),
whose tools call back here as the person chatting, so the permission matrix still applies. Conversations,
messages (with the Claude blocks, for the history), proposals, the FAQ and unanswered questions are stored here
(V19).

| Endpoint | Who | Notes |
|---|---|---|
| `POST /api/assistant/conversations` | anyone | `{lang}` → `{id, key}`; visitors get a secret `key` to send as `X-Visitor-Key` (only its hash is stored) |
| `GET /api/assistant/conversations/current` | signed in | the person's open conversation, or 204 |
| `GET /api/assistant/conversations/{id}` | its owner, or staff with assistant view (not other staff's chats) | messages, status (`ai`, `waiting`, `staff`, `closed`), the state of each proposal |
| `POST /api/assistant/conversations/{id}/messages` | its owner | `{text, lang}` → `text/event-stream`: `text`, `tool`, `card`, `escalate`, `reset`, then `done {messageId, status}` or `error {code}`; while the reception holds the chat, `queued` and no AI reply |
| `POST /api/assistant/conversations/{id}/escalate` | its owner (not staff chats) | Talk to a person |
| `POST /api/assistant/messages/{id}/rating` | its owner | `{value: 1, -1 or 0}` |
| `POST /api/assistant/proposals/{id}/confirm` | the guest it was made for | books through `ReservationService` or cancels; once only (`proposal-used`), within 30 minutes (`proposal-expired`) |
| `GET /api/assistant/inbox` | assistant view | guests' and visitors' chats active in the last 7 days plus any still waiting or held, waiting first |
| `POST /api/assistant/conversations/{id}/take` \| `reply {text}` \| `release` \| `close` | assistant edit | audited; replying takes the chat over; `conversation-taken` if another receptionist has it |
| `GET/POST /api/assistant/faq`, `PATCH/DELETE /api/assistant/faq/{id}` | view / edit | EN and FR; audited; sent to Claude with every turn |
| `GET /api/assistant/unanswered`, `POST …/{id}/resolve` | view / edit | questions Philo noted it couldn't answer |
| `GET /api/assistant/stats?days=7` | assistant view | conversations, escalation rate, AI replies, ratings, top topics, tokens |
| `POST /internal/assistant/tools/{name}` | the Python service only | from this machine or a private network, with the turn's token (5 minutes, one conversation); runs the tool as that person |

- **Who gets which tools:** visitors can ask about availability, prices, rooms and extras; signed-in guests also
  see their bookings and get booking or cancellation **proposals** they confirm with a button (Philo never books
  or cancels itself); staff get read-only answers from the modules their role can view, without ID numbers or
  contact details. Cancelling follows the usual rules and never refunds: if money was paid, finance gets a notice.
- **Takeover:** asking for a person (the button, or Philo deciding to) sets the chat to `waiting` and posts a
  high-priority notice to the front desk; a receptionist takes it over, and Philo stays quiet until it is handed
  back or closed. Signed-in guests get the reception's replies live (`chat` event on `/api/events`); visitors'
  pages check every 5 seconds. The inbox follows the `assistant` live topic.
- **Limits** (`smartstay.assistant.*`, demo values to confirm): 1 000 characters a message, 20 messages an hour
  per IP for visitors, 500 AI replies a day for the hotel (past that Philo says it is offline), visitor chats
  deleted after 30 days and the others after the period set in Security → settings (nightly, see Security).
- **When the service is down or has no API key** the chat answers `assistant-offline` and offers the reception.
- Tests replace the service with `StubAssistantClient` (`TestcontainersConfiguration`).

## Security

Module `security/` (V22). Everything here needs the Security module: view to read, edit (admins) to change.

- **Settings** (`GET`/`PUT /api/security/settings`, one row in `security_setting`, audited old → new):
  - idle timeout 15 / 30 / 60 / 120 / 480 min (default 30; the dev profile sets 480 once). Applied to every
    open session (`SPRING_SESSION.MAX_INACTIVE_INTERVAL`) and to new ones at sign-in;
  - lock after 3 / 5 / 10 wrong passwords (default 5);
  - alert on a sign-in from a new device (default on);
  - guest profiles kept 12 / 24 / 36 / 60 months after the last stay, and whether to anonymise them then
    (default **off** until the hotel confirms); signed-in assistant chats kept 3 / 6 / 12 months (visitor chats:
    `smartstay.assistant.visitor-retention`).
- **Signed-in devices:** `SessionManager.start` records each staff sign-in in `user_session` (IP, user agent,
  "Chrome · macOS"). `GET /api/security/sessions` lists open staff sessions (id = `SPRING_SESSION.PRIMARY_ID`,
  never the cookie value); `DELETE /api/security/sessions/{id}` ends one and closes its live stream (not your
  own: `own-session`). A sign-in whose IP + user agent the person hasn't used in 90 days raises a new-device
  alert (not on their first sign-in).
- **Access requests and personal grants:** staff ask for more than their role gives with
  `POST /api/access-requests` `{module, level, reason, until?}` (never Security; one pending per module;
  `GET …/mine`, `DELETE …/{id}` withdraws). Admins list (`GET /api/access-requests?status=`), approve
  (`POST …/{id}/approve {until?}`) or refuse (`…/deny {note?}`); grants are listed and revoked at
  `/api/access-grants`. A grant gives that person the module at that level on top of their role until the end
  of its `until` day (hotel time) or until revoked; the role matrix doesn't change. `PermissionService.allows(user,
  …)` is what every check uses. Each step is audited, posts a notice and sends the person's streams a
  `permissions` event so the app reloads `/me`. A 15-minute job tells people when a grant has ended.
- **Alerts** (`AnomalyService`, fixed rules on the audit log, thresholds in `smartstay.security.*`, demo values):
  3 wrong sign-in codes in 15 min, an account locked, a staff sign-in between 00:00 and 05:00, a new device, a
  guest list export outside 07:00–21:00 or twice in a day, more than 5 ID reveals in an hour, 5 discounts or 3
  refunds in a day. Each fires once per person and window (`dedup_key`), posts a high-priority notice to admins
  and pushes the `security` topic. `GET /api/security/alerts?status=open|expected`,
  `POST /api/security/alerts/{id}/expected {note?}` (audited).
- **Retention** (`RetentionService`, nightly at 03:30 hotel time with the device clean-up, `smartstay.security.jobs`):
  deletes signed-in chats past their period and, when switched on, anonymises guests with no stay ending inside
  the period, no future or open booking and no balance: name "Anonymised guest", contact details, ID, notes and
  preferences cleared, account suspended with an `@invalid` email, message recipients blanked, chats deleted,
  sessions ended. Bookings, folios, payments and loyalty stay. One audit entry per run (guest data, high).
- **Encrypted ID numbers:** `Guest.idNumber` is AES-256-GCM (`common/DataCipher`, stored as `v1:` + base64,
  random IV). The key is `SMARTSTAY_DATA_KEY` (base64 of 32 bytes, e.g. `openssl rand -base64 32`); outside the
  dev and test profiles the API refuses to start without it. Plain values left from before are encrypted at
  startup (`IdNumberEncryptor`). Search never used ID numbers; the masked value and the audited reveal work as before.
- `GET /api/security/status` gives the page's indicators, only what is true: bcrypt cost 10, ID numbers
  encrypted (and whether with the dev key), no card data stored, plain HTTP on this computer, the backup state,
  staff without MFA.

## Backups

Everything runs on this computer, so the database is backed up here (`backup/backup.sh`, the `backup` service in
`docker-compose.yml`, started by `docker compose up -d`).

- **When:** every night at 03:00 hotel time. If the computer was off then, the night's backup runs as soon as the
  service starts again (once a day). Security → settings → **Back up now** (admins) makes an extra one (audited).
- **Where:** `backups/` at the repo root (gitignored), as `smartstay-YYYY-MM-DD-HHMM.dump` (`pg_dump` custom
  format; `-manual` for Back up now). Each dump is checked with `pg_restore --list` before it is kept.
- **Second copy:** set `SMARTSTAY_BACKUP_COPY_DIR` in `.env` to a folder on an external drive or a synced folder,
  then `docker compose up -d` again. A failed copy never removes the local backup.
- **Kept:** the 14 newest, plus the newest of each of the last 8 weeks, in both folders.
- **Watched:** `backups/status.json` holds the last attempt, the last success, the copy and a heartbeat. The API
  reads it (`GET /api/security/backups`, `POST /api/security/backups/run`, `smartstay.backups.dir`, default
  `../backups`) and, every 15 minutes, raises one alert per cause and day when no backup succeeded in 26 hours,
  a run or copy failed, or the service stopped (`docker compose ps backup`).
- **Restore:** stop the API, then

  ```bash
  scripts/restore-backup.sh backups/smartstay-2026-12-11-0300.dump
  ```

  It asks you to type `restore`, saves the current data first (`…-before-restore.dump`) and replaces everything
  with the backup. To rehearse without touching the real data:

  ```bash
  scripts/restore-backup.sh --into smartstay_restore_test backups/smartstay-2026-12-11-0300.dump
  ```

  It restores into a scratch database and prints its row counts next to the live ones.
- **The data key:** guest ID numbers are encrypted inside the backups too. On another computer they can only be
  read with the same `SMARTSTAY_DATA_KEY`, so keep that key somewhere safe (a password manager), not in the
  backup folder.

## Test

Tests run against a real PostgreSQL 18 started by Testcontainers, so Docker must be running.

```bash
./mvnw test
./mvnw test -Dtest=SmartStayApplicationTests#metaIsPublic   # one test
```

## Conventions

- Schema changes are Flyway migrations in `src/main/resources/db/migration` (`V<n>__<name>.sql`); Hibernate only validates (`ddl-auto: validate`).
- Errors are RFC 9457 problems with a stable `code` property (`ApiException`, `ApiExceptionHandler`); the frontend maps `code` to EN/FR text.
- Code is organised by module under `ga.lephilo.smartstay` (`common`, `meta`, `auth`, `access`, `audit`, `messaging`, `events`, `notifications`, `guests`, then `rooms`, `reservations`, `billing`, `payments`, `housekeeping`, `automations`, `broadcasts`, `reports`, `forecasting`, `assistant`).
- A change other pages show calls `Live.changed(...)` (and `NoticeService.post(...)` if someone should be told) inside its transaction.
- Enums implement `WireEnum`: JSON and query parameters use the frontend's lower-case values (`checked-in`, `guest-data`); the database stores the enum name.
- Record changes in the audit log with `AuditService.record(...)` inside the same transaction as the change. Methods that must save a failed attempt (wrong password, wrong code) use `@Transactional(noRollbackFor = ApiException.class)`.
- SMS and email go through `NotificationService` with EN/FR `Template`s; providers are chosen with `smartstay.messaging.sms.provider` (`log`, `mailpit` in dev) / `email.provider`.
