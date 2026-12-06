-- Audit trail: every change and every sensitive read (ID reveals, exports, sign-ins).
CREATE TABLE audit_entry (
	id        UUID PRIMARY KEY DEFAULT gen_random_uuid(),
	at        TIMESTAMPTZ NOT NULL DEFAULT now(),
	actor     TEXT NOT NULL,
	actor_id  UUID,
	role      TEXT NOT NULL,                 -- frontend wire value, including 'system'
	cat       TEXT NOT NULL CHECK (cat IN ('AUTH', 'RESERVATION', 'BILLING', 'ROOM', 'GUEST_DATA', 'USER', 'SETTINGS')),
	action    TEXT NOT NULL,                 -- stable code, e.g. auth.login, user.suspend
	target    TEXT,                          -- id or ref of what was changed
	en        TEXT NOT NULL,
	fr        TEXT NOT NULL,
	ip        TEXT,
	risk      TEXT CHECK (risk IN ('LOW', 'MEDIUM', 'HIGH'))
);

CREATE INDEX audit_entry_at_ix ON audit_entry (at DESC);
CREATE INDEX audit_entry_cat_ix ON audit_entry (cat, at DESC);
CREATE INDEX audit_entry_risk_ix ON audit_entry (risk, at DESC) WHERE risk IS NOT NULL;
