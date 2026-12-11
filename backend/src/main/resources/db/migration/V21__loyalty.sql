-- Loyalty points history. guest.loyalty stays the balance and always equals the sum of a guest's entries.
-- welcome: the sign-up bonus; stay: earned at check-out from what the stay cost (once per booking);
-- goodwill: added by staff with a reason; opening: the balance before this history existed.
CREATE TABLE loyalty_entry (
	id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
	guest_id        UUID NOT NULL REFERENCES guest (id) ON DELETE CASCADE,
	points          INT NOT NULL CHECK (points <> 0),
	kind            TEXT NOT NULL CHECK (kind IN ('WELCOME', 'STAY', 'GOODWILL', 'OPENING')),
	reservation_id  UUID REFERENCES reservation (id),
	note            TEXT,
	by_name         TEXT,
	at              TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX loyalty_entry_guest_ix ON loyalty_entry (guest_id, at DESC);
CREATE UNIQUE INDEX loyalty_entry_stay_ux ON loyalty_entry (reservation_id) WHERE kind = 'STAY';

INSERT INTO loyalty_entry (guest_id, points, kind, note)
SELECT id, loyalty, 'OPENING', 'Balance before the points history' FROM guest WHERE loyalty <> 0;
