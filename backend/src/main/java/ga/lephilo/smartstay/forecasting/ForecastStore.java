package ga.lephilo.smartstay.forecasting;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import ga.lephilo.smartstay.common.HotelClock;
import ga.lephilo.smartstay.forecasting.ForecastClient.Cell;
import ga.lephilo.smartstay.forecasting.ForecastClient.Response;
import ga.lephilo.smartstay.reservations.ResStatus;
import ga.lephilo.smartstay.rooms.RoomType;
import tools.jackson.databind.json.JsonMapper;

/** The forecast tables (V17): runs, their nights, events, price decisions and risk notices. */
@Component
class ForecastStore {

	/** Runs (and their nights) are kept this long. */
	static final int KEEP_DAYS = 90;
	static final String HOTEL = "ALL";

	/** What the model learnt and how it scored, kept with each run. */
	record Model(List<ForecastClient.Week> weeks, List<ForecastClient.Recent> recent, ForecastClient.Factors factors,
			List<ForecastClient.Holiday> holidays) {
	}

	record Run(UUID id, Instant ranAt, LocalDate today, boolean ok, String method, Integer historyDays, Integer stays, Double mape,
			Double accuracy, Model model, String error) {
	}

	/** A night of a run for the hotel ({@link #HOTEL}) or a room type (enum name). */
	record Night(LocalDate day, String roomType, double expected, double low, double high, int onBooks, int capacity, String holidayEn,
			String holidayFr, int eventPoints) {
	}

	record Event(UUID id, String name, LocalDate start, LocalDate end, int points, Instant createdAt, String createdBy) {
	}

	record Decision(LocalDate day, RoomType roomType, int change, boolean accepted, Instant decidedAt, String decidedBy) {
	}

	private final JdbcClient jdbc;
	private final JdbcTemplate template;
	private final JsonMapper json;
	private final HotelClock clock;

	ForecastStore(JdbcClient jdbc, JdbcTemplate template, JsonMapper json, HotelClock clock) {
		this.jdbc = jdbc;
		this.template = template;
		this.json = json;
		this.clock = clock;
	}

	// ── What is sent to the model ───────────────────────────────────────────

	/** Rooms per type, in the enum's order (types without rooms are left out). */
	List<Object[]> roomTypes() {
		List<Object[]> rows = jdbc.sql("SELECT type, count(*) AS n, max(price) AS price FROM room GROUP BY type")
			.query((rs, i) -> new Object[] { RoomType.valueOf(rs.getString("type")), rs.getInt("n"), rs.getLong("price") })
			.list();
		return rows.stream().sorted((a, b) -> ((RoomType) a[0]).compareTo((RoomType) b[0])).toList();
	}

	/** Bookings not cancelled that leave after {@code since}, with the hotel date each was made. */
	List<ForecastClient.Stay> stays(LocalDate since) {
		return jdbc.sql("""
				SELECT room_type, check_in, check_out, (created_at AT TIME ZONE :zone)::date AS created, status
				FROM reservation WHERE check_out > :since AND status <> 'CANCELLED'""")
			.param("zone", clock.zone().getId())
			.param("since", since)
			.query((rs, i) -> new ForecastClient.Stay(RoomType.valueOf(rs.getString(1)).wire(), rs.getDate(2).toLocalDate(),
					rs.getDate(3).toLocalDate(), rs.getDate(4).toLocalDate(), ResStatus.valueOf(rs.getString(5)).wire()))
			.list();
	}

	// ── Runs ────────────────────────────────────────────────────────────────

	UUID saveOk(Trigger trigger, LocalDate today, Response r) {
		UUID id = UUID.randomUUID();
		Model model = new Model(r.backtest().weeks(), r.backtest().recent(), r.factors(), r.holidays());
		jdbc.sql("""
				INSERT INTO forecast_run (id, ran_at, today, trigger, ok, method, history_days, stays, mape, accuracy, model)
				VALUES (:id, now(), :today, :trigger, true, :method, :days, :stays, :mape, :accuracy, CAST(:model AS jsonb))""")
			.param("id", id)
			.param("today", today)
			.param("trigger", trigger.name())
			.param("method", r.method())
			.param("days", r.historyDays())
			.param("stays", r.stays())
			.param("mape", r.backtest().mape())
			.param("accuracy", r.backtest().accuracy())
			.param("model", json.writeValueAsString(model))
			.update();
		List<Object[]> rows = new ArrayList<>();
		for (ForecastClient.Day d : r.days()) {
			String en = d.holiday() == null ? null : d.holiday().en();
			String fr = d.holiday() == null ? null : d.holiday().fr();
			int points = d.eventPoints() == null ? 0 : (int) Math.round(d.eventPoints());
			rows.add(row(id, d.date(), HOTEL, d.total(), en, fr, points));
			d.types().forEach((type, cell) -> rows.add(row(id, d.date(), typeOf(type).name(), cell, en, fr, points)));
		}
		template.batchUpdate("""
				INSERT INTO forecast_day (run_id, day, room_type, expected, low, high, on_books, capacity, holiday_en, holiday_fr, event_points)
				VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""", rows);
		return id;
	}

	void saveFailed(Trigger trigger, LocalDate today, String error) {
		jdbc.sql("INSERT INTO forecast_run (id, ran_at, today, trigger, ok, error) VALUES (:id, now(), :today, :trigger, false, :error)")
			.param("id", UUID.randomUUID())
			.param("today", today)
			.param("trigger", trigger.name())
			.param("error", error)
			.update();
	}

	/** Runs older than {@link #KEEP_DAYS}, except the latest one that worked. */
	int prune() {
		return jdbc.sql("""
				DELETE FROM forecast_run WHERE ran_at < now() - make_interval(days => :keep)
				AND id <> coalesce((SELECT id FROM forecast_run WHERE ok ORDER BY ran_at DESC LIMIT 1), gen_random_uuid())""")
			.param("keep", KEEP_DAYS)
			.update();
	}

	Optional<Run> latest(boolean okOnly) {
		return jdbc.sql("SELECT * FROM forecast_run" + (okOnly ? " WHERE ok" : "") + " ORDER BY ran_at DESC LIMIT 1")
			.query((rs, i) -> new Run(rs.getObject("id", UUID.class), rs.getTimestamp("ran_at").toInstant(), rs.getDate("today").toLocalDate(),
					rs.getBoolean("ok"), rs.getString("method"), (Integer) rs.getObject("history_days"), (Integer) rs.getObject("stays"),
					rs.getObject("mape") == null ? null : rs.getDouble("mape"), rs.getObject("accuracy") == null ? null : rs.getDouble("accuracy"),
					rs.getString("model") == null ? null : json.readValue(rs.getString("model"), Model.class), rs.getString("error")))
			.optional();
	}

	List<Night> nights(UUID run, LocalDate from, LocalDate to) {
		return jdbc.sql("SELECT * FROM forecast_day WHERE run_id = :run AND day BETWEEN :from AND :to ORDER BY day")
			.param("run", run)
			.param("from", from)
			.param("to", to)
			.query((rs, i) -> new Night(rs.getDate("day").toLocalDate(), rs.getString("room_type"), rs.getDouble("expected"), rs.getDouble("low"),
					rs.getDouble("high"), rs.getInt("on_books"), rs.getInt("capacity"), rs.getString("holiday_en"), rs.getString("holiday_fr"),
					rs.getInt("event_points")))
			.list();
	}

	// ── Events ──────────────────────────────────────────────────────────────

	List<Event> events(LocalDate endingFrom) {
		return jdbc.sql("SELECT * FROM forecast_event WHERE end_day >= :from ORDER BY start_day, name")
			.param("from", endingFrom)
			.query(ForecastStore::event)
			.list();
	}

	Optional<Event> event(UUID id) {
		return jdbc.sql("SELECT * FROM forecast_event WHERE id = :id").param("id", id).query(ForecastStore::event).optional();
	}

	private static Event event(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
		return new Event(rs.getObject("id", UUID.class), rs.getString("name"), rs.getDate("start_day").toLocalDate(), rs.getDate("end_day").toLocalDate(),
				rs.getInt("points"), rs.getTimestamp("created_at").toInstant(), rs.getString("created_by_name"));
	}

	void addEvent(UUID id, String name, LocalDate start, LocalDate end, int points, UUID by, String byName) {
		jdbc.sql("""
				INSERT INTO forecast_event (id, name, start_day, end_day, points, created_by, created_by_name)
				VALUES (:id, :name, :start, :end, :points, :by, :byName)""")
			.param("id", id)
			.param("name", name)
			.param("start", start)
			.param("end", end)
			.param("points", points)
			.param("by", by)
			.param("byName", byName)
			.update();
	}

	void deleteEvent(UUID id) {
		jdbc.sql("DELETE FROM forecast_event WHERE id = :id").param("id", id).update();
	}

	// ── Price decisions ─────────────────────────────────────────────────────

	List<Decision> decisions(LocalDate from, LocalDate to) {
		return jdbc.sql("SELECT * FROM price_decision WHERE day BETWEEN :from AND :to")
			.param("from", from)
			.param("to", to)
			.query((rs, i) -> new Decision(rs.getDate("day").toLocalDate(), RoomType.valueOf(rs.getString("room_type")), rs.getInt("change_pct"),
					rs.getBoolean("accepted"), rs.getTimestamp("decided_at").toInstant(), rs.getString("decided_by_name")))
			.list();
	}

	void decide(LocalDate day, RoomType type, int change, boolean accepted, UUID by, String byName) {
		jdbc.sql("""
				INSERT INTO price_decision (day, room_type, change_pct, accepted, decided_at, decided_by, decided_by_name)
				VALUES (:day, :type, :change, :accepted, :at, :by, :byName)
				ON CONFLICT (day, room_type) DO UPDATE SET change_pct = EXCLUDED.change_pct, accepted = EXCLUDED.accepted,
					decided_at = EXCLUDED.decided_at, decided_by = EXCLUDED.decided_by, decided_by_name = EXCLUDED.decided_by_name""")
			.param("day", day)
			.param("type", type.name())
			.param("change", change)
			.param("accepted", accepted)
			.param("at", Timestamp.from(Instant.now()))
			.param("by", by)
			.param("byName", byName)
			.update();
	}

	// ── Risk notices ────────────────────────────────────────────────────────

	/** Records that the risk notice for this night and room type is posted; false when it already was. */
	boolean claimRiskNotice(LocalDate day, RoomType type) {
		return jdbc.sql("INSERT INTO forecast_risk_notice (day, room_type) VALUES (:day, :type) ON CONFLICT DO NOTHING")
			.param("day", day)
			.param("type", type.name())
			.update() == 1;
	}

	// ── Helpers ─────────────────────────────────────────────────────────────

	static RoomType typeOf(String wire) {
		for (RoomType t : RoomType.values()) {
			if (t.wire().equals(wire)) {
				return t;
			}
		}
		throw new IllegalArgumentException("Unknown room type " + wire);
	}

	private static Object[] row(UUID run, LocalDate day, String type, Cell c, String en, String fr, int points) {
		return new Object[] { run, day, type, c.expected(), c.low(), c.high(), c.onBooks(), c.capacity(), en, fr, points };
	}
}
