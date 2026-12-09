package ga.lephilo.smartstay.dev;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.Month;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import ga.lephilo.smartstay.pricing.PricingService;
import ga.lephilo.smartstay.common.HotelClock;

/**
 * About 12 months of past stays so reports have something to show (dev profile only): checked-out
 * bookings on every room with weekend and holiday peaks, the demo's channel, nationality and
 * length-of-stay mixes, some add-ons, bar and service charges, a few discounts, and the payments
 * that settled them. Written straight to the tables, so history writes no audit, activity or notices.
 * History guests have no email or phone, so they are never messaged. Runs once; after the other seeders.
 */
@Component
@Profile("dev")
@Order(5)
public class DevHistorySeeder implements ApplicationRunner {

	private static final Logger log = LoggerFactory.getLogger(DevHistorySeeder.class);
	static final String MARK = "Demo history";

	private record RoomRow(UUID id, String type, long price) {
	}

	private record AddOnRow(String id, long price, String per) {
	}

	/** Nationality, share (%), first names, last names. */
	private record Origin(String nationality, int share, String[] first, String[] last) {
	}

	private static final List<Origin> ORIGINS = List.of(
			new Origin("Gabon", 71, new String[] { "Aimé", "Brice", "Carine", "Davy", "Estelle", "Fabrice", "Gisèle", "Hervé", "Inès", "Joël", "Laure", "Michel", "Nadège", "Patrice", "Rosine", "Serge", "Ulrich", "Yannick" },
					new String[] { "Moussavou", "Nguema", "Obiang", "Mintsa", "Ndong", "Mba", "Boussougou", "Ella", "Mouketou", "Nzigou", "Bekale", "Ondo", "Koumba", "Mabika", "Nkoghe" }),
			new Origin("Cameroon", 8, new String[] { "Arnaud", "Blaise", "Chantal", "Dieudonné", "Odile", "Sandrine" }, new String[] { "Fotso", "Kamga", "Tchoupo", "Nkeng", "Mbarga" }),
			new Origin("France", 7, new String[] { "Camille", "Julien", "Manon", "Nicolas", "Sophie", "Thomas" }, new String[] { "Martin", "Bernard", "Durand", "Lefèvre", "Moreau" }),
			new Origin("Congo", 5, new String[] { "Bienvenu", "Grâce", "Merveille", "Prince" }, new String[] { "Mabiala", "Nkounkou", "Okemba", "Samba" }),
			new Origin("Equatorial Guinea", 4, new String[] { "Bonifacio", "Esperanza", "Teodoro" }, new String[] { "Esono", "Nsue", "Obama" }),
			new Origin("Other", 5, new String[] { "Amara", "Daniel", "Kwame", "Lucia", "Sarah" }, new String[] { "Diallo", "Mensah", "Okafor", "Rossi", "Smith" }));

	private static final String[] OTHER_NATIONALITIES = { "Senegal", "Nigeria", "Ghana", "Belgium", "Italy", "Côte d’Ivoire" };

	/** Length of stay: nights → weight (demo LOS_DIST). */
	private static final int[][] LOS = { { 1, 18 }, { 2, 46 }, { 3, 17 }, { 4, 9 }, { 5, 3 }, { 6, 3 }, { 7, 2 }, { 9, 2 } };
	private static final String[][] CHANNELS = { { "DIRECT", "46" }, { "PHONE", "24" }, { "OTA", "19" }, { "WALK_IN", "11" } };
	private static final String[] METHODS = { "AIRTEL", "AIRTEL", "MOOV", "CASH", "CASH", "CARD", "BANK" };

	private final JdbcTemplate jdbc;
	private final HotelClock clock;
	private final PricingService pricing;

	public DevHistorySeeder(JdbcTemplate jdbc, HotelClock clock, PricingService pricing) {
		this.jdbc = jdbc;
		this.clock = clock;
		this.pricing = pricing;
	}

	@Override
	@Transactional
	public void run(ApplicationArguments args) {
		if (jdbc.queryForObject("SELECT count(*) FROM guest WHERE notes = ?", Integer.class, MARK) > 0) {
			return;
		}
		Random rnd = new Random(2026);
		ZoneId zone = clock.zone();
		LocalDate today = clock.today();
		LocalDate start = today.minusDays(365);
		LocalDate end = today; // last check-out today at the latest

		List<RoomRow> rooms = jdbc.query("SELECT id, type, price FROM room ORDER BY number",
				(rs, n) -> new RoomRow(rs.getObject(1, UUID.class), rs.getString(2), rs.getLong(3)));
		List<AddOnRow> addOns = jdbc.query("SELECT id, price, per FROM add_on WHERE active",
				(rs, n) -> new AddOnRow(rs.getString(1), rs.getLong(2), rs.getString(3)));
		// Nights already held by the dev bookings, per room: history stays clear of them.
		Map<UUID, List<LocalDate[]>> held = new HashMap<>();
		jdbc.query("SELECT room_id, check_in, check_out FROM reservation WHERE room_id IS NOT NULL", rs -> {
			held.computeIfAbsent(rs.getObject(1, UUID.class), k -> new ArrayList<>())
				.add(new LocalDate[] { rs.getDate(2).toLocalDate(), rs.getDate(3).toLocalDate() });
		});

		List<UUID> guests = guests(rnd);
		List<Object[]> resRows = new ArrayList<>();
		List<Object[]> addOnRows = new ArrayList<>();
		List<Object[]> chargeRows = new ArrayList<>();
		List<Object[]> payRows = new ArrayList<>();
		double tax = pricing.taxRate();

		for (RoomRow room : rooms) {
			LocalDate day = start;
			while (day.isBefore(end)) {
				if (rnd.nextDouble() >= demand(day)) {
					day = day.plusDays(1);
					continue;
				}
				int nights = pick(LOS, rnd);
				LocalDate out = day.plusDays(nights);
				if (out.isAfter(end) || clashes(held.get(room.id()), day, out)) {
					day = day.plusDays(1);
					continue;
				}
				String channel = pickChannel(rnd);
				int lead = channel.equals("WALK_IN") ? 0 : 1 + rnd.nextInt(30);
				UUID id = UUID.randomUUID();
				int adults = switch (room.type()) { case "SOLO" -> 1; case "STANDARD" -> 2 + rnd.nextInt(2); default -> rnd.nextInt(5) == 0 ? 1 : 2; };
				long ref = jdbc.queryForObject("SELECT nextval('reservation_ref_seq')", Long.class);
				resRows.add(new Object[] { id, "LP-" + ref, guests.get(rnd.nextInt(guests.size())), room.id(), room.type(), Date.valueOf(day),
						Date.valueOf(out), adults, channel, room.price(), MARK, ts(day.minusDays(lead), LocalTime.of(9 + rnd.nextInt(10), rnd.nextInt(60)), zone) });

				long subtotal = room.price() * nights;
				if (rnd.nextInt(4) == 0 && !addOns.isEmpty()) {
					AddOnRow a = addOns.get(rnd.nextInt(addOns.size()));
					int qty = switch (a.per()) { case "PERSON" -> adults; case "NIGHT" -> nights; default -> 1; };
					addOnRows.add(new Object[] { id, a.id(), a.price(), a.per() });
					subtotal += a.price() * qty;
				}
				if (rnd.nextInt(10) < 4) {
					long amount = 1000L * (5 + rnd.nextInt(21));
					chargeRows.add(new Object[] { UUID.randomUUID(), id, ts(day.plusDays(rnd.nextInt(nights)), LocalTime.of(20, 15), zone), "Bar & restaurant", "Bar & restaurant", amount, "FNB" });
					subtotal += amount;
				}
				if (rnd.nextInt(100) < 15) {
					long amount = 1000L * (3 + rnd.nextInt(13));
					chargeRows.add(new Object[] { UUID.randomUUID(), id, ts(day, LocalTime.of(16, 0), zone), "Laundry", "Blanchisserie", amount, "SERVICE" });
					subtotal += amount;
				}
				if (rnd.nextInt(100) < 7) {
					long amount = -Math.round(room.price() * nights * 0.10);
					chargeRows.add(new Object[] { UUID.randomUUID(), id, ts(day, LocalTime.of(14, 30), zone), "Promo PHILO10", "Promo PHILO10", amount, "DISCOUNT" });
					subtotal += amount;
				}
				long total = subtotal + Math.round(subtotal * tax);
				long deposit = channel.equals("WALK_IN") || rnd.nextBoolean() ? 0 : Math.round(total * 0.3);
				if (deposit > 0) {
					payRows.add(payment(id, ts(day.minusDays(lead), LocalTime.of(11, 0), zone), METHODS[rnd.nextInt(METHODS.length)], deposit, "DEPOSIT"));
				}
				payRows.add(payment(id, ts(out, LocalTime.of(10, 30), zone), METHODS[rnd.nextInt(METHODS.length)], total - deposit, "PAYMENT"));

				day = rnd.nextInt(3) == 0 ? out : out.plusDays(1 + rnd.nextInt(2));
			}
		}

		jdbc.batchUpdate("""
				INSERT INTO reservation (id, ref, guest_id, room_id, room_type, check_in, check_out, adults, status, channel, nightly_rate, note, created_at)
				VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'CHECKED_OUT', ?, ?, ?, ?)""", resRows);
		jdbc.batchUpdate("INSERT INTO reservation_add_on (reservation_id, add_on_id, unit_price, per) VALUES (?, ?, ?, ?)", addOnRows);
		jdbc.batchUpdate("INSERT INTO charge (id, reservation_id, at, en, fr, amount, kind) VALUES (?, ?, ?, ?, ?, ?, ?)", chargeRows);
		jdbc.batchUpdate("INSERT INTO payment (id, reservation_id, at, method, amount, ref, kind) VALUES (?, ?, ?, ?, ?, ?, ?)", payRows);
		log.info("Dev history: {} past stays, {} charges, {} payments from {} to {}", resRows.size(), chargeRows.size(), payRows.size(), start, end);
	}

	/** Chance a free room is taken on a night: weekends and holidays are busier. */
	private static double demand(LocalDate d) {
		double p = d.getDayOfWeek() == DayOfWeek.FRIDAY || d.getDayOfWeek() == DayOfWeek.SATURDAY ? 0.75 : 0.32;
		Month m = d.getMonth();
		if (m == Month.DECEMBER || m == Month.JULY || m == Month.AUGUST) {
			p += 0.12;
		}
		else if (m == Month.FEBRUARY || m == Month.MARCH) {
			p -= 0.08;
		}
		return p;
	}

	private static boolean clashes(List<LocalDate[]> held, LocalDate in, LocalDate out) {
		return held != null && held.stream().anyMatch(h -> in.isBefore(h[1]) && out.isAfter(h[0]));
	}

	private List<UUID> guests(Random rnd) {
		List<Object[]> rows = new ArrayList<>();
		List<UUID> ids = new ArrayList<>();
		for (Origin o : ORIGINS) {
			for (int i = 0; i < o.share() * 3; i++) {
				UUID id = UUID.randomUUID();
				String nationality = o.nationality().equals("Other") ? OTHER_NATIONALITIES[rnd.nextInt(OTHER_NATIONALITIES.length)] : o.nationality();
				rows.add(new Object[] { id, o.first()[rnd.nextInt(o.first().length)] + " " + o.last()[rnd.nextInt(o.last().length)], nationality, MARK });
				ids.add(id);
			}
		}
		jdbc.batchUpdate("INSERT INTO guest (id, name, nationality, notes) VALUES (?, ?, ?, ?)", rows);
		return ids;
	}

	private Object[] payment(UUID resId, Timestamp at, String method, long amount, String kind) {
		long ref = jdbc.queryForObject("SELECT nextval('payment_ref_seq')", Long.class);
		return new Object[] { UUID.randomUUID(), resId, at, method, amount, "TX" + ref, kind };
	}

	private static Timestamp ts(LocalDate d, LocalTime t, ZoneId zone) {
		return Timestamp.from(d.atTime(t).atZone(zone).toInstant());
	}

	private static int pick(int[][] weighted, Random rnd) {
		int total = 0;
		for (int[] w : weighted) {
			total += w[1];
		}
		int x = rnd.nextInt(total);
		for (int[] w : weighted) {
			if ((x -= w[1]) < 0) {
				return w[0];
			}
		}
		return weighted[0][0];
	}

	private static String pickChannel(Random rnd) {
		int x = rnd.nextInt(100);
		for (String[] c : CHANNELS) {
			if ((x -= Integer.parseInt(c[1])) < 0) {
				return c[0];
			}
		}
		return "DIRECT";
	}
}
