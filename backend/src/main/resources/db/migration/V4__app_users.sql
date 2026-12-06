-- Accounts: staff (created by an admin) and guests (self-registration, linked to a guest record).
CREATE TABLE app_user (
	id             UUID PRIMARY KEY DEFAULT gen_random_uuid(),
	name           TEXT NOT NULL,
	email          TEXT NOT NULL,
	phone          TEXT,
	password_hash  TEXT,
	role           TEXT NOT NULL CHECK (role IN ('GUEST', 'RECEPTIONIST', 'HOUSEKEEPING', 'FINANCE', 'MANAGER', 'ADMIN')),
	status         TEXT NOT NULL CHECK (status IN ('ACTIVE', 'SUSPENDED', 'INVITED', 'PENDING')),
	mfa_enabled    BOOLEAN NOT NULL DEFAULT FALSE,
	failed_logins  INT NOT NULL DEFAULT 0,
	last_login     TIMESTAMPTZ,
	shift          TEXT CHECK (shift IN ('MORNING', 'EVENING', 'NIGHT')),
	lang           TEXT NOT NULL DEFAULT 'EN' CHECK (lang IN ('EN', 'FR')),
	guest_id       UUID REFERENCES guest (id),
	created_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
	CONSTRAINT app_user_guest_link CHECK ((role = 'GUEST') = (guest_id IS NOT NULL))
);

CREATE UNIQUE INDEX app_user_email_ux ON app_user (lower(email));
