-- Security module: settings the server enforces, signed-in devices, access requests and personal grants,
-- anomaly alerts.

-- One row. Timeout and lockout apply at once; retention is applied by the nightly job.
CREATE TABLE security_setting (
	id                      INT PRIMARY KEY DEFAULT 1 CHECK (id = 1),
	session_timeout_min     INT NOT NULL DEFAULT 30 CHECK (session_timeout_min IN (15, 30, 60, 120, 480)),
	lock_after              INT NOT NULL DEFAULT 5 CHECK (lock_after IN (3, 5, 10)),
	guest_retention_months  INT NOT NULL DEFAULT 36 CHECK (guest_retention_months IN (12, 24, 36, 60)),
	anonymise_guests        BOOLEAN NOT NULL DEFAULT false,
	chat_retention_months   INT NOT NULL DEFAULT 6 CHECK (chat_retention_months IN (3, 6, 12)),
	new_device_alerts       BOOLEAN NOT NULL DEFAULT true,
	updated_by              TEXT,
	updated_at              TIMESTAMPTZ
);
INSERT INTO security_setting DEFAULT VALUES;

-- Each sign-in: the device behind a Spring session. Rows outlive the session (90 days) so a new device can be told
-- from a known one.
CREATE TABLE user_session (
	session_id  TEXT PRIMARY KEY,           -- SPRING_SESSION.SESSION_ID at sign-in
	user_id     UUID NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
	ip          TEXT,
	user_agent  TEXT,
	device      TEXT NOT NULL,
	created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX user_session_user_ix ON user_session (user_id, created_at DESC);

-- Staff asking for more than their role gives. One pending request per person and module.
CREATE TABLE access_request (
	id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
	user_id     UUID NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
	module      TEXT NOT NULL,
	level       TEXT NOT NULL CHECK (level IN ('VIEW', 'EDIT')),
	reason      TEXT NOT NULL,
	until       DATE,
	status      TEXT NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'APPROVED', 'DENIED', 'WITHDRAWN')),
	created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
	decided_by  TEXT,
	decided_at  TIMESTAMPTZ,
	note        TEXT
);
CREATE UNIQUE INDEX access_request_pending_ux ON access_request (user_id, module) WHERE status = 'PENDING';
CREATE INDEX access_request_status_ix ON access_request (status, created_at DESC);

-- Extra access for one person on top of their role, until the end of "until" (hotel time) or until revoked.
CREATE TABLE access_grant (
	id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
	user_id         UUID NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
	module          TEXT NOT NULL,
	level           TEXT NOT NULL CHECK (level IN ('VIEW', 'EDIT')),
	until           DATE,
	granted_by      TEXT NOT NULL,
	request_id      UUID REFERENCES access_request (id),
	created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
	revoked_by      TEXT,
	revoked_at      TIMESTAMPTZ,
	ended_notified  BOOLEAN NOT NULL DEFAULT false
);
CREATE INDEX access_grant_open_ix ON access_grant (user_id) WHERE revoked_at IS NULL;

-- Raised by the anomaly rules; dedup_key makes each rule fire once per person and window.
CREATE TABLE security_alert (
	id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
	kind        TEXT NOT NULL,
	user_id     UUID REFERENCES app_user (id) ON DELETE SET NULL,
	user_name   TEXT,
	en          TEXT NOT NULL,
	fr          TEXT NOT NULL,
	dedup_key   TEXT NOT NULL UNIQUE,
	at          TIMESTAMPTZ NOT NULL DEFAULT now(),
	status      TEXT NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'EXPECTED')),
	handled_by  TEXT,
	handled_at  TIMESTAMPTZ,
	note        TEXT
);
CREATE INDEX security_alert_at_ix ON security_alert (at DESC);

-- The rules count recent entries per action and person.
CREATE INDEX audit_entry_action_ix ON audit_entry (action, at DESC);

-- Set when the retention job anonymises a guest (bookings and money stay, the person's details go).
ALTER TABLE guest ADD COLUMN anonymised_at TIMESTAMPTZ;
