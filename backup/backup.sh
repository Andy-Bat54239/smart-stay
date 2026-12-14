#!/usr/bin/env bash
# SmartStay database backups: the `backup` service in docker-compose.yml runs this loop.
#
# - Every night at BACKUP_AT (hotel time, TZ) it dumps the database with pg_dump (custom format), checks that the
#   dump reads back, copies it to the second folder when one is set, prunes old ones and writes status.json.
#   If the machine was off at that time, the night's backup runs as soon as the service starts again (once a day).
# - The API asks for an extra backup by creating /backups/.request (Security → Back up now).
# - status.json carries a heartbeat (every loop) so the API can tell when this service isn't running.
set -u
export LC_ALL=C   # plain byte order when sorting file names

DIR=/backups
COPY_DIR=/copy
AT=${BACKUP_AT:-03:00}
KEEP_DAILY=${BACKUP_KEEP_DAILY:-14}
KEEP_WEEKLY=${BACKUP_KEEP_WEEKLY:-8}
COPY_HOST=${BACKUP_COPY:-}          # the second folder as seen on the host (empty: no second copy)
STATUS=$DIR/status.json
REQUEST=$DIR/.request
LAST_NIGHTLY=$DIR/.last-nightly    # date of the last scheduled run, so a restart doesn't run it twice

mkdir -p "$DIR"

now() { date -Iseconds; }

# JSON string, or null when empty
js() {
	if [ -z "${1-}" ]; then printf 'null'; return; fi
	printf '"%s"' "$(printf '%s' "$1" | sed -e 's/\\/\\\\/g' -e 's/"/\\"/g' | tr '\n\r\t' '   ')"
}

busy=false
attempt_at="" attempt_ok="" attempt_error="" attempt_manual=""
copy_ok="" copy_error=""

# The last good backup is the newest dump in the folder (survives restarts).
last_success() {
	local f
	f=$(ls -1t "$DIR"/smartstay-*.dump 2>/dev/null | head -n 1)
	if [ -z "$f" ]; then printf 'null'; return; fi
	printf '{"file":%s,"at":%s,"bytes":%s}' "$(js "$(basename "$f")")" "$(js "$(date -Iseconds -r "$f")")" "$(stat -c %s "$f")"
}

next_run() {
	local today
	today=$(date +%F)
	if [ "$(cat "$LAST_NIGHTLY" 2>/dev/null)" = "$today" ]; then
		date -Iseconds -d "tomorrow $AT"
	elif [[ "$(date +%H:%M)" < "$AT" ]]; then
		date -Iseconds -d "today $AT"
	else
		now   # missed tonight's run: it starts now
	fi
}

write_status() {
	local attempt=null copy
	if [ -n "$attempt_at" ]; then
		attempt=$(printf '{"at":%s,"ok":%s,"error":%s,"manual":%s}' "$(js "$attempt_at")" "$attempt_ok" "$(js "$attempt_error")" "$attempt_manual")
	fi
	if [ -n "$COPY_HOST" ]; then
		copy=$(printf '{"enabled":true,"dir":%s,"ok":%s,"error":%s}' "$(js "$COPY_HOST")" "${copy_ok:-null}" "$(js "$copy_error")")
	else
		copy='{"enabled":false,"dir":null,"ok":null,"error":null}'
	fi
	printf '{"heartbeat":%s,"schedule":%s,"timezone":%s,"keepDaily":%s,"keepWeekly":%s,"nextRun":%s,"busy":%s,"lastAttempt":%s,"lastSuccess":%s,"copy":%s}\n' \
		"$(js "$(now)")" "$(js "$AT")" "$(js "${TZ:-UTC}")" "$KEEP_DAILY" "$KEEP_WEEKLY" "$(js "$(next_run)")" "$busy" \
		"$attempt" "$(last_success)" "$copy" > "$DIR/.status.tmp" && mv -f "$DIR/.status.tmp" "$STATUS"
}

# Keep the newest KEEP_DAILY dumps, plus the newest dump of each of the last KEEP_WEEKLY weeks.
prune() {
	local folder=$1 keep weeks f week i
	keep=$(ls -1t "$folder"/smartstay-*.dump 2>/dev/null | head -n "$KEEP_DAILY")
	weeks=""
	for i in $(seq 0 $((KEEP_WEEKLY - 1))); do
		weeks="$weeks $(date -d "-$((i * 7)) days" +%G-W%V)"
	done
	for week in $weeks; do
		for f in $(ls -1 "$folder"/smartstay-*.dump 2>/dev/null | sort -r); do
			if [ "$(date -d "$(basename "$f" | cut -c11-20)" +%G-W%V 2>/dev/null)" = "$week" ]; then
				keep="$keep
$f"
				break
			fi
		done
	done
	for f in "$folder"/smartstay-*.dump; do
		[ -e "$f" ] || continue
		printf '%s\n' "$keep" | grep -qxF "$f" || rm -f "$f"
	done
}

run_backup() {
	local manual=$1 name tmp err
	busy=true
	write_status
	# nightly: smartstay-2026-12-11-0300.dump; on request (seconds, so two in a minute don't collide): …-072734-manual.dump
	if [ "$manual" = true ]; then name="smartstay-$(date +%Y-%m-%d-%H%M%S)-manual.dump"; else name="smartstay-$(date +%Y-%m-%d-%H%M).dump"; fi
	tmp="$DIR/.$name.partial"
	err=$(mktemp)
	attempt_at=$(now) attempt_manual=$manual attempt_error="" copy_ok="" copy_error=""
	if pg_dump -Fc -f "$tmp" 2>"$err" && pg_restore --list "$tmp" >/dev/null 2>>"$err"; then
		mv -f "$tmp" "$DIR/$name"
		attempt_ok=true
		echo "$(now) backup $name ($(stat -c %s "$DIR/$name") bytes)"
		prune "$DIR"
		if [ -n "$COPY_HOST" ]; then
			if cp "$DIR/$name" "$COPY_DIR/$name" 2>"$err"; then
				copy_ok=true
				prune "$COPY_DIR"
			else
				copy_ok=false copy_error=$(tail -n 1 "$err")
				echo "$(now) copy failed: $copy_error"
			fi
		fi
	else
		rm -f "$tmp"
		attempt_ok=false attempt_error=$(grep -v '^$' "$err" | tail -n 1)
		[ -n "$attempt_error" ] || attempt_error="pg_dump failed"
		echo "$(now) backup failed: $attempt_error"
	fi
	rm -f "$err"
	busy=false
}

echo "$(now) backups every day at $AT ($TZ) into $DIR${COPY_HOST:+, copied to $COPY_HOST}"
rm -f "$DIR"/.*.partial
# docker compose stop: end at once (a sleep in the background so the signal isn't held until it ends)
trap 'echo "$(now) stopping"; exit 0' TERM INT
while true; do
	if [ -e "$REQUEST" ]; then
		run_backup true
		rm -f "$REQUEST"
	fi
	today=$(date +%F)
	if [ "$(cat "$LAST_NIGHTLY" 2>/dev/null)" != "$today" ] && ! [[ "$(date +%H:%M)" < "$AT" ]]; then
		run_backup false
		echo "$today" > "$LAST_NIGHTLY"
	fi
	write_status
	sleep "${BACKUP_POLL_SECONDS:-15}" &
	wait $!
done
