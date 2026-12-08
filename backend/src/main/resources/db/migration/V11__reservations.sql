-- Reservations (frontend Reservation in seed.ts). Dates are hotel-local calendar days; a stay covers
-- the nights [check_in, check_out).
CREATE SEQUENCE reservation_ref_seq START 4810;

CREATE TABLE reservation (
	id            UUID PRIMARY KEY DEFAULT gen_random_uuid(),
	ref           TEXT NOT NULL UNIQUE,
	guest_id      UUID NOT NULL REFERENCES guest (id),
	room_id       UUID REFERENCES room (id),
	room_type     TEXT NOT NULL CHECK (room_type IN ('SOLO', 'DUO', 'VIP', 'STANDARD')),
	check_in      DATE NOT NULL,
	check_out     DATE NOT NULL,
	adults        INT NOT NULL CHECK (adults BETWEEN 1 AND 10),
	status        TEXT NOT NULL CHECK (status IN ('PENDING', 'CONFIRMED', 'CHECKED_IN', 'CHECKED_OUT', 'CANCELLED')),
	channel       TEXT NOT NULL CHECK (channel IN ('DIRECT', 'WALK_IN', 'PHONE', 'OTA')),
	nightly_rate  BIGINT NOT NULL CHECK (nightly_rate >= 0),   -- room price when booked or assigned
	note          TEXT,
	created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
	CONSTRAINT reservation_dates CHECK (check_out > check_in),
	-- No double bookings: two live reservations can't hold the same room on the same night.
	CONSTRAINT reservation_no_overlap EXCLUDE USING gist (room_id WITH =, daterange(check_in, check_out) WITH &&)
		WHERE (room_id IS NOT NULL AND status IN ('PENDING', 'CONFIRMED', 'CHECKED_IN'))
);

CREATE INDEX reservation_dates_ix ON reservation (check_in, check_out);
CREATE INDEX reservation_guest_ix ON reservation (guest_id);

-- Add-ons booked with a stay, with the price and counting rule at the time of booking.
CREATE TABLE reservation_add_on (
	reservation_id  UUID NOT NULL REFERENCES reservation (id) ON DELETE CASCADE,
	add_on_id       TEXT NOT NULL REFERENCES add_on (id),
	unit_price      BIGINT NOT NULL,
	per             TEXT NOT NULL CHECK (per IN ('STAY', 'PERSON', 'NIGHT')),
	PRIMARY KEY (reservation_id, add_on_id)
);
