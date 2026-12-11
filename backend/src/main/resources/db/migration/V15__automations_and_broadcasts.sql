-- Automated guest messages: one row per rule (the texts and timing live in code), on/off and channels in
-- the order they are tried (the first one the guest accepts and has details for is used).
CREATE TABLE auto_rule (
	id          TEXT PRIMARY KEY CHECK (id IN ('R1', 'R2', 'R3', 'R4', 'R5', 'R6')),
	enabled     BOOLEAN NOT NULL,
	channels    TEXT[] NOT NULL CHECK (channels <@ ARRAY['EMAIL', 'SMS', 'WHATSAPP'] AND cardinality(channels) > 0),
	updated_at  TIMESTAMPTZ,
	updated_by  TEXT
);

INSERT INTO auto_rule (id, enabled, channels) VALUES
	('R1', true, ARRAY['EMAIL', 'SMS']),          -- booking confirmation
	('R2', true, ARRAY['WHATSAPP', 'EMAIL']),     -- pre-arrival + directions
	('R3', true, ARRAY['SMS']),                   -- check-in reminder
	('R4', true, ARRAY['SMS']),                   -- check-out reminder
	('R5', true, ARRAY['EMAIL', 'WHATSAPP']),     -- post-stay thank you
	('R6', false, ARRAY['SMS', 'WHATSAPP']);      -- deposit reminder

-- Each rule acts at most once per booking. channel NULL: the guest accepts none of the rule's channels.
CREATE TABLE auto_send (
	rule_id         TEXT NOT NULL REFERENCES auto_rule (id),
	reservation_id  UUID NOT NULL REFERENCES reservation (id) ON DELETE CASCADE,
	at              TIMESTAMPTZ NOT NULL DEFAULT now(),
	channel         TEXT CHECK (channel IN ('EMAIL', 'SMS', 'WHATSAPP')),
	PRIMARY KEY (rule_id, reservation_id)
);

CREATE INDEX auto_send_at_ix ON auto_send (at DESC);

-- Messages to a group of guests (promotions or service notices) or to all staff (a notice in the app).
CREATE TABLE broadcast (
	id            UUID PRIMARY KEY DEFAULT gen_random_uuid(),
	created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
	title         TEXT NOT NULL,
	body          TEXT NOT NULL,
	kind          TEXT NOT NULL CHECK (kind IN ('PROMO', 'NOTICE')),
	audience      TEXT NOT NULL CHECK (audience IN ('ALL', 'PAST', 'UPCOMING', 'INHOUSE', 'STAFF')),
	channels      TEXT[] NOT NULL DEFAULT '{}' CHECK (channels <@ ARRAY['EMAIL', 'SMS', 'WHATSAPP']),
	scheduled_at  TIMESTAMPTZ,
	status        TEXT NOT NULL CHECK (status IN ('SCHEDULED', 'SENDING', 'SENT', 'CANCELLED')),
	sent_at       TIMESTAMPTZ,
	recipients    INTEGER NOT NULL DEFAULT 0,
	delivered     INTEGER NOT NULL DEFAULT 0,
	failed        INTEGER NOT NULL DEFAULT 0,
	by_id         UUID REFERENCES app_user (id) ON DELETE SET NULL,
	by_name       TEXT NOT NULL
);

CREATE INDEX broadcast_created_ix ON broadcast (created_at DESC);
CREATE INDEX broadcast_due_ix ON broadcast (scheduled_at) WHERE status = 'SCHEDULED';
