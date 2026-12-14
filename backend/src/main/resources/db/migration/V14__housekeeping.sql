-- Housekeeping: one cleaning task per dirty room, lost & found, linen and supplies.

-- Why a room is out of order, shown on the housekeeping board and the room map.
ALTER TABLE room ADD COLUMN maintenance_note TEXT;

-- A room that becomes dirty gets a task; inspection (DONE) makes the room available again.
-- CANCELLED: the room left "dirty" another way (made available from the room map, say).
CREATE TABLE housekeeping_task (
	id            UUID PRIMARY KEY DEFAULT gen_random_uuid(),
	room_id       UUID NOT NULL REFERENCES room (id) ON DELETE CASCADE,
	stage         TEXT NOT NULL CHECK (stage IN ('TODO', 'IN_PROGRESS', 'INSPECTION', 'DONE', 'CANCELLED')),
	assignee_id   UUID REFERENCES app_user (id) ON DELETE SET NULL,
	created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
	started_at    TIMESTAMPTZ,
	cleaned_at    TIMESTAMPTZ,
	done_at       TIMESTAMPTZ,
	inspected_by  UUID REFERENCES app_user (id) ON DELETE SET NULL
);

-- At most one open task per room.
CREATE UNIQUE INDEX housekeeping_task_open_ux ON housekeeping_task (room_id) WHERE stage NOT IN ('DONE', 'CANCELLED');
CREATE INDEX housekeeping_task_done_ix ON housekeeping_task (done_at) WHERE stage = 'DONE';

-- Rooms already dirty when this runs get their task.
INSERT INTO housekeeping_task (room_id, stage) SELECT id, 'TODO' FROM room WHERE status = 'DIRTY';

CREATE TABLE lost_item (
	id        UUID PRIMARY KEY DEFAULT gen_random_uuid(),
	found_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
	place     TEXT NOT NULL,
	en        TEXT NOT NULL,
	fr        TEXT NOT NULL,
	by_id     UUID REFERENCES app_user (id) ON DELETE SET NULL,
	by_name   TEXT NOT NULL,
	status    TEXT NOT NULL CHECK (status IN ('STORED', 'CLAIMED', 'DISPOSED'))
);

CREATE INDEX lost_item_found_ix ON lost_item (found_at DESC);

CREATE TABLE stock_item (
	id            UUID PRIMARY KEY DEFAULT gen_random_uuid(),
	en            TEXT NOT NULL,
	fr            TEXT NOT NULL,
	unit          TEXT NOT NULL,
	qty           INTEGER NOT NULL CHECK (qty >= 0),
	par           INTEGER NOT NULL CHECK (par > 0),
	-- Expected daily use until there are 14 days of recorded use to average.
	use_per_day   NUMERIC(8, 2) NOT NULL CHECK (use_per_day >= 0),
	position      INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE stock_movement (
	id        UUID PRIMARY KEY DEFAULT gen_random_uuid(),
	item_id   UUID NOT NULL REFERENCES stock_item (id) ON DELETE CASCADE,
	delta     INTEGER NOT NULL CHECK (delta <> 0),
	reason    TEXT NOT NULL CHECK (reason IN ('RESTOCK', 'USE', 'ADJUST')),
	by_id     UUID REFERENCES app_user (id) ON DELETE SET NULL,
	by_name   TEXT NOT NULL,
	at        TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX stock_movement_item_ix ON stock_movement (item_id, at DESC);
