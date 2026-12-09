-- Reports emailed automatically: daily (yesterday; arrivals: the same day), weekly on Monday (the
-- previous Monday–Sunday) or monthly on the 1st (the previous month), at send_at hotel time.
CREATE TABLE report_schedule (
	id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
	name             TEXT NOT NULL CHECK (length(trim(name)) > 0),
	report           TEXT NOT NULL CHECK (report IN ('PERFORMANCE', 'REVENUE', 'ARRIVALS')),
	frequency        TEXT NOT NULL CHECK (frequency IN ('DAILY', 'WEEKLY', 'MONTHLY')),
	send_at          TIME NOT NULL,
	format           TEXT NOT NULL CHECK (format IN ('PDF', 'XLSX')),
	active           BOOLEAN NOT NULL DEFAULT true,
	next_run_at      TIMESTAMPTZ NOT NULL,
	last_run_at      TIMESTAMPTZ,
	last_sent        INTEGER,
	last_failed      INTEGER,
	created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
	created_by       UUID REFERENCES app_user (id) ON DELETE SET NULL,
	created_by_name  TEXT NOT NULL
);

CREATE INDEX report_schedule_due_ix ON report_schedule (next_run_at) WHERE active;

-- Staff accounts the report goes to (only those still active and allowed to view reports get it).
CREATE TABLE report_recipient (
	schedule_id  UUID NOT NULL REFERENCES report_schedule (id) ON DELETE CASCADE,
	user_id      UUID NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
	PRIMARY KEY (schedule_id, user_id)
);
