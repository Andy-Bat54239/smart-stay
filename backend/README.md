# SmartStay API

Spring Boot 4.2 on Java 25 (builds with JDK 25 or newer), PostgreSQL 18, Flyway, Spring Session JDBC.

## Run

```bash
docker compose up -d          # from the repo root: PostgreSQL on 5442, Mailpit on 1025/8025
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

There is no SMS provider yet: codes are written to the API log (`SMS to …`) and to the `outbound_message` table.
Emails (staff invitations) go to Mailpit at http://localhost:8025.

## Sign-in and access

- Call `GET /api/auth/csrf` first: it sets the `XSRF-TOKEN` cookie. Every POST/PUT/PATCH/DELETE sends it back in the `X-XSRF-TOKEN` header.
- `POST /api/auth/login` → `{"status":"signed-in","user":…}` or, for staff with MFA, `{"status":"mfa","challenge":{challengeId, channel, destination}}`, then `POST /api/auth/mfa` with the 6-digit code. Codes expire after 5 min, work once, and burn after 5 wrong tries; `POST /api/auth/resend` sends a new one (30 s cooldown).
- Guests sign up with `POST /api/auth/register` (code by SMS or email) and `POST /api/auth/register/verify`.
- Staff are invited by an admin (`POST /api/staff`, activation code by email) and choose a password with `POST /api/auth/activate`.
- 5 wrong passwords suspend the account. Suspending someone or changing their role signs them out everywhere.
- The session is the `SMARTSTAY_SESSION` cookie (HttpOnly, SameSite=Lax), stored in PostgreSQL by Spring Session.
- `GET /api/auth/me` returns the user and their row of the permission matrix. Endpoints declare the module and level they need with `@RequiresPermission`; the matrix is edited with `PUT /api/permissions/{role}/{module}`.
- Every change and every sign-in is written to the audit log (`GET /api/audit`, filters `cat`, `risk`, `q`, `from`, `to`).

## Rooms, guests and bookings

| Endpoint | Who | What |
|---|---|---|
| `GET /api/availability?from&to` | public | free units, lowest price and capacity per room type |
| `GET /api/add-ons`, `GET /api/quote?roomType&from&to&adults&addOns` | public | add-on catalogue and stay price (room × nights + add-ons + 10 % tax) |
| `GET /api/rooms`, `GET /api/rooms/free?from&to` | rooms: view | rooms; rooms bookable on all those nights |
| `PATCH /api/rooms/{id}/status` | rooms: edit | housekeeping and front-desk status changes ("occupied" only comes from a check-in) |
| `GET/POST /api/guests`, `PATCH /api/guests/{id}` | guests | directory (ID numbers masked), walk-in registration, edits |
| `POST/DELETE /api/guests/{id}/blacklist`, `POST /api/guests/{id}/reveal-id`, `GET /api/guests/export.csv` | guests | audited actions |
| `GET /api/me/guest` | a guest | their own profile |
| `GET/POST /api/reservations`, `POST /api/reservations/{id}/assign`, `POST /api/reservations/{id}/status` | reservations | bookings, room assignment, pending → confirmed → checked-in → checked-out (cancel from pending/confirmed) |
| `GET /api/activity` | staff with dashboard | activity feed |

- A room can never be booked twice for the same night: the service checks first, and a PostgreSQL exclusion
  constraint (`reservation_no_overlap`) rejects any overlap that slips through (answered as `room-unavailable`).
- Guests only see their own bookings, always book for themselves without choosing a room, and can only cancel before arrival.
- Check-in needs an assigned room that is available or reserved; it makes the room occupied. Check-out makes it dirty.
- Prices are worked out on the server; the room rate and add-on prices are kept on the booking as they were when booked.
- "Today" is the auberge's date (`smartstay.timezone`, Africa/Libreville).

## Test

Tests run against a real PostgreSQL 18 started by Testcontainers, so Docker must be running.

```bash
./mvnw test
./mvnw test -Dtest=SmartStayApplicationTests#metaIsPublic   # one test
```

## Conventions

- Schema changes are Flyway migrations in `src/main/resources/db/migration` (`V<n>__<name>.sql`); Hibernate only validates (`ddl-auto: validate`).
- Errors are RFC 9457 problems with a stable `code` property (`ApiException`, `ApiExceptionHandler`); the frontend maps `code` to EN/FR text.
- Code is organised by module under `ga.lephilo.smartstay` (`common`, `meta`, `auth`, `access`, `audit`, `messaging`, `guests`, then `rooms`, `reservations`, `billing`, `payments`).
- Enums implement `WireEnum`: JSON and query parameters use the frontend's lower-case values (`checked-in`, `guest-data`); the database stores the enum name.
- Record changes in the audit log with `AuditService.record(...)` inside the same transaction as the change. Methods that must save a failed attempt (wrong password, wrong code) use `@Transactional(noRollbackFor = ApiException.class)`.
- SMS and email go through `NotificationService` with EN/FR `Template`s; providers are chosen with `smartstay.messaging.sms.provider` / `email.provider`.
