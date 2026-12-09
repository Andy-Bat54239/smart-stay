-- Occupancy forecasting: local events a manager adds, each forecast run from the Python service
-- (kept 90 days), the forecast per night and room type, price suggestions accepted or dismissed,
-- and the overbooking-risk notices already posted.

CREATE TABLE forecast_event (
	id              UUID PRIMARY KEY,
	name            TEXT NOT NULL,
	start_day       DATE NOT NULL,
	end_day         DATE NOT NULL,
	points          INT NOT NULL CHECK (points BETWEEN 1 AND 40),  -- occupancy points added each night
	created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
	created_by      UUID,
	created_by_name TEXT NOT NULL,
	CHECK (end_day >= start_day)
);

CREATE TABLE forecast_run (
	id           UUID PRIMARY KEY,
	ran_at       TIMESTAMPTZ NOT NULL,
	today        DATE NOT NULL,          -- hotel date the forecast starts from
	trigger      VARCHAR(10) NOT NULL CHECK (trigger IN ('NIGHTLY', 'CATCH_UP', 'EVENT', 'MANUAL')),
	ok           BOOLEAN NOT NULL,
	method       TEXT,
	history_days INT,
	stays        INT,
	mape         NUMERIC(6, 1),
	accuracy     NUMERIC(6, 1),
	model        JSONB,                  -- backtest weeks, last 14 nights, factors, holidays
	error        TEXT
);
CREATE INDEX forecast_run_recent ON forecast_run (ran_at DESC);

CREATE TABLE forecast_day (
	run_id     UUID NOT NULL REFERENCES forecast_run (id) ON DELETE CASCADE,
	day        DATE NOT NULL,
	room_type  VARCHAR(10) NOT NULL,    -- SOLO, DUO, VIP, STANDARD, or ALL for the hotel
	expected   NUMERIC(7, 2) NOT NULL,  -- rooms
	low        NUMERIC(7, 2) NOT NULL,
	high       NUMERIC(7, 2) NOT NULL,
	on_books   INT NOT NULL,
	capacity   INT NOT NULL,
	holiday_en TEXT,
	holiday_fr TEXT,
	event_points INT NOT NULL DEFAULT 0,
	PRIMARY KEY (run_id, day, room_type)
);

CREATE TABLE price_decision (
	day             DATE NOT NULL,
	room_type       VARCHAR(10) NOT NULL CHECK (room_type IN ('SOLO', 'DUO', 'VIP', 'STANDARD')),
	change_pct      INT NOT NULL,
	accepted        BOOLEAN NOT NULL,
	decided_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
	decided_by      UUID,
	decided_by_name TEXT NOT NULL,
	PRIMARY KEY (day, room_type)
);

CREATE TABLE forecast_risk_notice (
	day       DATE NOT NULL,
	room_type VARCHAR(10) NOT NULL,
	posted_at TIMESTAMPTZ NOT NULL DEFAULT now(),
	PRIMARY KEY (day, room_type)
);
