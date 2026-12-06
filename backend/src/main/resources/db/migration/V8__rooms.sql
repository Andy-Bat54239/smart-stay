-- Rooms (frontend Room in seed.ts). Prices are per night in FCFA.
CREATE TABLE room (
	id         UUID PRIMARY KEY DEFAULT gen_random_uuid(),
	number     TEXT NOT NULL UNIQUE,
	type       TEXT NOT NULL CHECK (type IN ('SOLO', 'DUO', 'VIP', 'STANDARD')),
	floor      INT NOT NULL,
	price      BIGINT NOT NULL CHECK (price >= 0),
	capacity   INT NOT NULL CHECK (capacity > 0),
	status     TEXT NOT NULL CHECK (status IN ('AVAILABLE', 'OCCUPIED', 'RESERVED', 'DIRTY', 'MAINTENANCE')),
	amenities  TEXT[] NOT NULL DEFAULT '{}',
	view_en    TEXT,
	view_fr    TEXT
);
