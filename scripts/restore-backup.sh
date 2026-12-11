#!/usr/bin/env bash
# Restore a SmartStay database backup (a .dump file from backups/).
#
#   scripts/restore-backup.sh backups/smartstay-2026-12-11-0300.dump
#       Replaces ALL current data with the backup. Stop the API first. Takes a safety backup of the current data
#       (…-before-restore.dump) before restoring.
#
#   scripts/restore-backup.sh --into smartstay_restore_test backups/smartstay-2026-12-11-0300.dump
#       Rehearsal: restores into a separate scratch database and compares row counts with the live one.
#       The real database is not touched.
#
# Runs pg_restore inside the `backup` docker compose service (`docker compose up -d` first).
set -euo pipefail
cd "$(dirname "$0")/.."

into=""
if [ "${1:-}" = "--into" ]; then
	into=${2:?"--into needs a database name"}
	shift 2
fi
file=${1:?"usage: scripts/restore-backup.sh [--into scratch_db] backups/<file>.dump"}
name=$(basename "$file")
if [ ! -f "backups/$name" ]; then
	echo "Not found in backups/: $name (copy it into the backups folder first)" >&2
	exit 1
fi
if ! docker compose ps --status running --services | grep -qx backup; then
	echo "The backup service isn't running: docker compose up -d" >&2
	exit 1
fi
in_backup() { docker compose exec -T backup "$@"; }

counts() {
	in_backup psql -d "$1" -tA -c "SELECT 'rooms ' || (SELECT count(*) FROM room) || ' · guests ' || (SELECT count(*) FROM guest)
		|| ' · bookings ' || (SELECT count(*) FROM reservation) || ' · charges ' || (SELECT count(*) FROM charge)
		|| ' · payments ' || (SELECT count(*) FROM payment) || ' · audit ' || (SELECT count(*) FROM audit_entry)"
}

if [ -n "$into" ]; then
	if [ "$into" = "smartstay" ]; then
		echo "--into is for a scratch database; to restore the real one, leave --into out." >&2
		exit 1
	fi
	echo "Restoring $name into the scratch database $into…"
	in_backup dropdb --if-exists "$into"
	in_backup createdb "$into"
	in_backup pg_restore --no-owner --exit-on-error -d "$into" "/backups/$name"
	echo "backup ($into):  $(counts "$into")"
	echo "live (smartstay): $(counts smartstay)"
	echo "Done. Remove it with: docker compose exec backup dropdb $into"
	exit 0
fi

if curl -s -o /dev/null -m 2 http://localhost:8088/api/meta; then
	echo "The API is running on :8088. Stop it before restoring, then run this again." >&2
	exit 1
fi
echo "This replaces ALL current SmartStay data with $name."
printf 'Type restore to continue: '
read -r answer
if [ "$answer" != "restore" ]; then
	echo "Nothing changed."
	exit 1
fi
safety="smartstay-$(date +%Y-%m-%d-%H%M%S)-before-restore.dump"
echo "Saving the current data first: backups/$safety"
in_backup pg_dump -Fc -f "/backups/$safety"
echo "Restoring $name…"
in_backup pg_restore --clean --if-exists --no-owner --single-transaction --exit-on-error -d smartstay "/backups/$name"
echo "Restored: $(counts smartstay)"
echo "Start the API again. If it doesn't look right, restore backups/$safety the same way."
