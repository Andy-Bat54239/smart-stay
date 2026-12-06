-- Live activity feed on the dashboards (check-ins, check-outs, bookings, room changes, payments).
CREATE TABLE activity_event (
	id    UUID PRIMARY KEY DEFAULT gen_random_uuid(),
	at    TIMESTAMPTZ NOT NULL DEFAULT now(),
	kind  TEXT NOT NULL CHECK (kind IN ('CHECKIN', 'CHECKOUT', 'BOOKING', 'ROOM', 'PAYMENT', 'AI')),
	en    TEXT NOT NULL,
	fr    TEXT NOT NULL
);

CREATE INDEX activity_event_at_ix ON activity_event (at DESC);
