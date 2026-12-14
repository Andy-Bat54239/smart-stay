-- Notification centre: alerts for staff roles (or one user), read state per user.
CREATE TABLE notice (
	id       UUID PRIMARY KEY DEFAULT gen_random_uuid(),
	at       TIMESTAMPTZ NOT NULL DEFAULT now(),
	kind     TEXT NOT NULL CHECK (kind IN ('BOOKING', 'CHECKIN', 'HOUSEKEEPING', 'MAINTENANCE', 'PAYMENT', 'PROMO', 'SYSTEM', 'AI')),
	high     BOOLEAN NOT NULL DEFAULT false,
	en       TEXT NOT NULL,
	fr       TEXT NOT NULL,
	link     TEXT,
	roles    TEXT[] NOT NULL DEFAULT '{}',
	user_id  UUID REFERENCES app_user (id) ON DELETE CASCADE
);

CREATE INDEX notice_at_ix ON notice (at DESC);
CREATE INDEX notice_roles_ix ON notice USING gin (roles);

CREATE TABLE notice_read (
	notice_id  UUID NOT NULL REFERENCES notice (id) ON DELETE CASCADE,
	user_id    UUID NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
	at         TIMESTAMPTZ NOT NULL DEFAULT now(),
	PRIMARY KEY (notice_id, user_id)
);

-- How each guest wants to be contacted, per kind of message. No row = the default for that pair.
CREATE TABLE contact_pref (
	guest_id  UUID NOT NULL REFERENCES guest (id) ON DELETE CASCADE,
	category  TEXT NOT NULL CHECK (category IN ('BOOKING', 'REMINDERS', 'PROMOS')),
	channel   TEXT NOT NULL CHECK (channel IN ('EMAIL', 'SMS', 'WHATSAPP')),
	enabled   BOOLEAN NOT NULL,
	PRIMARY KEY (guest_id, category, channel)
);

-- WhatsApp joins SMS and email; messages to a guest are linked to them for the communication history.
ALTER TABLE outbound_message DROP CONSTRAINT outbound_message_channel_check;
ALTER TABLE outbound_message ADD CONSTRAINT outbound_message_channel_check CHECK (channel IN ('SMS', 'EMAIL', 'WHATSAPP'));
ALTER TABLE outbound_message ADD COLUMN guest_id UUID REFERENCES guest (id) ON DELETE SET NULL;
CREATE INDEX outbound_message_guest_ix ON outbound_message (guest_id, at DESC);
