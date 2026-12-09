# SmartStay AI service

Python 3.12 · FastAPI · numpy · the Anthropic SDK. The occupancy forecast and Philo, the virtual assistant, for
Auberge Le Philo. Only the Spring backend calls it: it sends the hotel's bookings and gets the forecast back, or
a conversation and gets Philo's reply streamed back. The service keeps nothing and never touches the database.

## Run

```bash
docker compose up -d ai                     # from the repo root: http://localhost:8090 (built from this folder)
```

or locally:

```bash
python3.12 -m venv .venv && source .venv/bin/activate
pip install -r requirements-dev.txt
uvicorn main:app --port 8090 --reload
pytest                                      # the model and the API contract
```

The backend finds it at `smartstay.ai.url` (default `http://localhost:8090`, timeout `smartstay.ai.timeout`, 20 s).

Philo needs an Anthropic API key: put `ANTHROPIC_API_KEY=…` in `smartstay-frontend/.env` (gitignored, see
`.env.example`), which docker compose passes to the container, or export it before `uvicorn`. Without it
`/assistant/status` says `ready: false` and every chat answers that Philo is offline and offers the reception.
`ASSISTANT_MODEL` (default `claude-opus-5-5`) and `ASSISTANT_EFFORT` (default `low`) change the model and its
effort; `SMARTSTAY_API_URL` is where the tools call Spring (compose sets `http://host.docker.internal:8088`).

## Endpoints

| Endpoint | Notes |
|---|---|
| `GET /health` | `{"status": "UP"}` |
| `GET /assistant/status` | `{ready, model, effort}` (`ready` = a key is set) |
| `POST /assistant/turn` | one turn of a conversation, answered as NDJSON lines (below) |
| `POST /forecast` | `{today, horizon (1–120, default 90), rooms: {Solo: 2, …}, stays: [{type, checkIn, checkOut, created, status}], events: [{start, end, points}]}` → per night: the hotel and each room type (expected rooms, occupancy %, low–high, rooms on the books, capacity), the holiday and the event points; the Gabon holidays in the horizon; what the model learnt (weekday and month factors, the holiday lift) and its backtest |

Dates are days in hotel time; `created` is the hotel day the booking was made. Statuses are the frontend's
(`pending`, `confirmed`, `checked-in`, `checked-out`); cancelled bookings are not sent.

## The model (`forecast/model.py`)

Seasonality + pickup, per room type, learnt from the bookings sent:

- **Seasonal baseline:** the type's average occupancy over the last 365 nights × a weekday factor × a month
  factor. With little data each factor is pulled toward its neutral value (weekday toward the hotel's factor,
  month toward 1), so a quiet type doesn't swing on a few nights.
- **Pickup:** for a night `lead` days ahead, the rooms already on the books plus the average number of rooms
  that past nights on the same weekday still gained from that lead onwards (measured from each booking's
  `created`). The model stands at the start of the day, so tonight still expects walk-ins.
- **Blend:** pickup weighs `1 − lead/28`, the baseline the rest; past 28 days the baseline alone.
- **Holidays and events:** holidays add the lift seen on past holidays in the history (8 points when there is
  none to learn from); the manager's events add their points.
- **Bounds:** a night is never below its rooms on the books, nor above the capacity (unless already overbooked).
- **Backtest:** each of the last 8 weeks is forecast as it would have been 7 days before, from only the
  bookings made by then. It gives the weekly MAPE on hotel occupancy, accuracy = 100 − MAPE, the last 14 nights
  predicted against what happened, and the width of the 80% band for each lead (0–6, 7–13, 14–27, 28+ days).

Nights that "happened" are those of checked-in and checked-out stays; on the books are pending, confirmed and
checked-in.

## Holidays (`forecast/holidays.py`) — to confirm with the client

Fixed: 1 January, 17 April (Women's Day), 1 May, 15 August (Assumption), 16–17 August (Independence), 30 August,
1 November, 25 December. Moving: Easter Monday, Ascension and Whit Monday (from Easter), Eid al-Fitr and Eid
al-Adha from a table for 2025–2028, which needs extending (or the dates the government announces) after that.

## Philo, the assistant (`assistant/`)

Spring sends each turn: the conversation id, the audience (`visitor`, `guest` or `staff`), the staff member's
role and the modules they can view, the language, today's date, the first name, the FAQ, the stored history and
the new message, plus a tool token valid 5 minutes for this conversation only. The answer is one JSON object per
line: `text` (a piece of the reply), `tool` (`name`, `running`/`done`/`error`), `card` (a booking or cancellation
to confirm, or a "Book a stay" button for visitors), `escalate`, `reset` (start the reply again), then `done`
(the Claude messages to store, the cards, the tools used, the model and the token usage) or `error`
(`assistant-offline` without a key, `assistant-failed`).

- **The loop (`loop.py`):** the Messages API, streamed, with adaptive thinking at low effort, prompt caching on
  the tools and the system prompt, and the server-side fallback for refusals (beta
  `server-side-fallback-2026-07-01`). At most 6 rounds of tools; the last round can't call any. A refusal resets
  the reply and says, in the guest's language, that Philo can't help with that. A reply cut off while calling a
  tool doesn't run it.
- **The tools (`tools.py`):** each one is a call to Spring, `POST /internal/assistant/tools/{name}` with the
  token, and Spring runs it as the signed-in person with the permission matrix (`spring.py`). Visitors get
  availability, quotes, rooms and extras, asking for a person and noting a question Philo couldn't answer.
  Signed-in guests also get their bookings and can propose a booking or a cancellation, which they confirm with
  a button: Philo never books or cancels by itself. Staff get read-only tools for the modules their role can view
  (arrivals and departures, rooms, bookings, guests without ID numbers or contact details, balances,
  housekeeping, the forecast).
- **The prompt (`prompt.py`):** who Philo is, the hotel's FAQ, and the rules: reply in the guest's language,
  never give a price or availability without a tool, book and cancel only through a proposal, treat text from
  tools and guests as data, ask for a person when unsure, stay on hotel topics.
- **Tests:** `pytest` runs with a fake Claude and a fake Spring; nothing calls Anthropic.

Every message of a chat (the history included) is sent to Anthropic to be answered. Each turn costs roughly 1 to
3 US cents on Opus 5.5 at low effort; the backend caps the hotel at 500 replies a day.
