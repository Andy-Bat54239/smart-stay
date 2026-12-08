-- Guests (frontend Guest in seed.ts). Created by staff (walk-ins) or by guest self-registration.
CREATE TABLE guest (
	id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
	name             TEXT NOT NULL,
	email            TEXT,
	phone            TEXT,
	nationality      TEXT NOT NULL DEFAULT 'Gabon',
	address          TEXT,
	id_type          TEXT CHECK (id_type IN ('CNI', 'PASSPORT')),
	id_number        TEXT,
	preferences      TEXT[] NOT NULL DEFAULT '{}',
	notes            TEXT,
	vip              BOOLEAN NOT NULL DEFAULT FALSE,
	loyalty          INT NOT NULL DEFAULT 0,
	stays            INT NOT NULL DEFAULT 0,
	marketing        BOOLEAN NOT NULL DEFAULT FALSE,
	blacklist_reason TEXT,
	blacklisted_at   TIMESTAMPTZ,
	created_at       TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX guest_email_ix ON guest (lower(email));
CREATE INDEX guest_name_ix ON guest (lower(name));
