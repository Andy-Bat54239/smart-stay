package ga.lephilo.smartstay.reports;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import ga.lephilo.smartstay.common.HotelClock;
import ga.lephilo.smartstay.reservations.BookingChannel;
import ga.lephilo.smartstay.rooms.RoomType;

/**
 * Reads the {@link Fact}s of the days [from, to] (hotel time). Revenue counts when it is earned, before tax:
 * <ul>
 * <li>a sold night is a night of a checked-in or checked-out stay; its room revenue is the stay's room
 * total (rate × nights, less the stay's discounts) divided by its nights;
 * <li>add-ons count on the arrival day; other charges (bar, services, damage) on the day they are charged.
 * </ul>
 */
@Repository
class FactQueries {

	private static final String SOLD = "r.status IN ('CHECKED_IN', 'CHECKED_OUT')";
	private static final String COLUMNS = "r.id, r.channel, r.room_type, g.nationality, (r.check_out - r.check_in) AS stay";

	private final JdbcClient jdbc;
	private final HotelClock clock;

	FactQueries(JdbcClient jdbc, HotelClock clock) {
		this.jdbc = jdbc;
		this.clock = clock;
	}

	List<Fact> facts(LocalDate from, LocalDate to) {
		List<Fact> out = new ArrayList<>();
		// Nights sold, each with its share of the stay's room revenue.
		jdbc.sql("SELECT d::date AS day, " + COLUMNS + """
				, (r.nightly_rate * (r.check_out - r.check_in) + coalesce(disc.amount, 0))::float8 / (r.check_out - r.check_in) AS room
				FROM reservation r
				JOIN guest g ON g.id = r.guest_id
				LEFT JOIN (SELECT reservation_id, sum(amount) AS amount FROM charge WHERE kind = 'DISCOUNT' GROUP BY reservation_id) disc
					ON disc.reservation_id = r.id
				CROSS JOIN generate_series(greatest(r.check_in, :from), least(r.check_out - 1, :to), interval '1 day') AS d
				WHERE""" + " " + SOLD + " AND r.check_in <= :to AND r.check_out > :from")
			.param("from", from).param("to", to)
			.query((rs, n) -> fact(rs, true, rs.getDouble("room"), 0, false)).list().forEach(out::add);
		// Bookings on their arrival day, with their add-ons.
		jdbc.sql("SELECT r.check_in AS day, " + COLUMNS + """
				, coalesce((SELECT sum(a.unit_price * CASE a.per WHEN 'PERSON' THEN r.adults WHEN 'NIGHT' THEN r.check_out - r.check_in ELSE 1 END)
					FROM reservation_add_on a WHERE a.reservation_id = r.id), 0) AS services
				FROM reservation r JOIN guest g ON g.id = r.guest_id
				WHERE""" + " " + SOLD + " AND r.check_in BETWEEN :from AND :to")
			.param("from", from).param("to", to)
			.query((rs, n) -> fact(rs, false, 0, rs.getLong("services"), true)).list().forEach(out::add);
		// Charges (not discounts) on the day they were made.
		jdbc.sql("SELECT (c.at AT TIME ZONE :zone)::date AS day, " + COLUMNS + """
				, c.amount AS services
				FROM charge c JOIN reservation r ON r.id = c.reservation_id JOIN guest g ON g.id = r.guest_id
				WHERE c.kind <> 'DISCOUNT' AND (c.at AT TIME ZONE :zone)::date BETWEEN :from AND :to""")
			.param("zone", clock.zone().getId()).param("from", from).param("to", to)
			.query((rs, n) -> fact(rs, false, 0, rs.getLong("services"), false)).list().forEach(out::add);
		return out;
	}

	int rooms() {
		return jdbc.sql("SELECT count(*) FROM room").query(Integer.class).single();
	}

	private static Fact fact(ResultSet rs, boolean night, double room, long services, boolean booking) throws SQLException {
		return new Fact(rs.getDate("day").toLocalDate(), rs.getObject("id", UUID.class), BookingChannel.valueOf(rs.getString("channel")),
				RoomType.valueOf(rs.getString("room_type")), rs.getString("nationality"), rs.getInt("stay"), night, room, services, booking);
	}
}
