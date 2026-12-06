-- Every SMS and email the system sends. The body is kept only where smartstay.messaging.store-body
-- is on (development, tests), because it can contain sign-in codes.
CREATE TABLE outbound_message (
	id            UUID PRIMARY KEY DEFAULT gen_random_uuid(),
	at            TIMESTAMPTZ NOT NULL DEFAULT now(),
	channel       TEXT NOT NULL CHECK (channel IN ('SMS', 'EMAIL')),
	recipient     TEXT NOT NULL,
	template      TEXT NOT NULL,
	lang          TEXT NOT NULL CHECK (lang IN ('EN', 'FR')),
	body          TEXT,
	status        TEXT NOT NULL CHECK (status IN ('SENT', 'FAILED')),
	provider      TEXT NOT NULL,
	provider_ref  TEXT,
	error         TEXT
);

CREATE INDEX outbound_message_at_ix ON outbound_message (at DESC);
