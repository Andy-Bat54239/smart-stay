package ga.lephilo.smartstay.reports;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ga.lephilo.smartstay.common.ApiException;
import ga.lephilo.smartstay.reservations.BookingChannel;

/**
 * Hotel performance over a period of days (hotel time), from {@link FactQueries}:
 * <ul>
 * <li>occupancy = nights sold ÷ (rooms × days);
 * <li>ADR = room revenue ÷ nights sold; RevPAR = room revenue ÷ (rooms × days);
 * <li>GOPPAR = all revenue × (1 − cost ratio) ÷ (rooms × days), the cost ratio being an assumption.
 * </ul>
 * Each KPI comes with the previous period of the same length. Amounts are FCFA before tax.
 */
@Service
public class ReportService {

	public static final int MAX_DAYS = 3 * 366;

	public record Kpis(LocalDate from, LocalDate to, int days, int rooms, long nightsSold, long bookings, double occupancy, long roomRevenue,
			long servicesRevenue, long revenue, long adr, long revpar, long goppar) {
	}

	public record KpiReport(Kpis current, Kpis previous, double costRatio) {
	}

	public record Point(LocalDate start, long rooms, long services) {
	}

	/** One slice of a mix: {@code share} is of bookings (percent); {@code commission} only for channels. */
	public record Share(String key, long bookings, double share, long revenue, Double commission) {
	}

	public record Mix(List<Share> channels, List<Share> nationalities, List<Share> lengthOfStay, double averageNights, long bookings) {
	}

	public record Row(String key, long revenue, long nights, long bookings, long adr) {
	}

	private static final String[] STAY_BUCKETS = { "1", "2", "3", "4", "5–6", "7+" };

	private final FactQueries facts;
	private final ReportProperties props;

	public ReportService(FactQueries facts, ReportProperties props) {
		this.facts = facts;
		this.props = props;
	}

	public static void check(LocalDate from, LocalDate to) {
		if (from == null || to == null || to.isBefore(from)) {
			throw ApiException.badRequest("invalid-range", "Choose a start date on or before the end date");
		}
		if (ChronoUnit.DAYS.between(from, to) >= MAX_DAYS) {
			throw ApiException.badRequest("range-too-long", "Reports cover at most 3 years");
		}
	}

	@Transactional(readOnly = true)
	public KpiReport kpis(LocalDate from, LocalDate to) {
		check(from, to);
		int days = (int) ChronoUnit.DAYS.between(from, to) + 1;
		int rooms = facts.rooms();
		return new KpiReport(kpis(from, to, rooms), kpis(from.minusDays(days), from.minusDays(1), rooms), props.costRatio().doubleValue());
	}

	Kpis kpis(LocalDate from, LocalDate to, int rooms) {
		List<Fact> list = facts.facts(from, to);
		int days = (int) ChronoUnit.DAYS.between(from, to) + 1;
		long available = (long) rooms * days;
		long nights = list.stream().filter(Fact::night).count();
		long room = Math.round(list.stream().mapToDouble(Fact::room).sum());
		long services = list.stream().mapToLong(Fact::services).sum();
		long bookings = list.stream().filter(Fact::booking).count();
		double cost = props.costRatio().doubleValue();
		return new Kpis(from, to, days, rooms, nights, bookings, available == 0 ? 0 : 100.0 * nights / available, room, services, room + services,
				nights == 0 ? 0 : Math.round((double) room / nights), available == 0 ? 0 : Math.round((double) room / available),
				available == 0 ? 0 : Math.round((room + services) * (1 - cost) / available));
	}

	/** Room and services revenue per day, week, month or year, empty buckets included. */
	@Transactional(readOnly = true)
	public List<Point> revenue(LocalDate from, LocalDate to, Grain grain) {
		check(from, to);
		Map<LocalDate, double[]> buckets = new LinkedHashMap<>();
		for (LocalDate s = grain.start(from); !s.isAfter(to); s = grain.next(s)) {
			buckets.put(s, new double[2]);
		}
		for (Fact f : facts.facts(from, to)) {
			double[] b = buckets.get(grain.start(f.day()));
			b[0] += f.room();
			b[1] += f.services();
		}
		return buckets.entrySet().stream().map(e -> new Point(e.getKey(), Math.round(e.getValue()[0]), Math.round(e.getValue()[1]))).toList();
	}

	/** Channels, nationalities (top 5 and the rest) and length of stay of the bookings arriving in the period. */
	@Transactional(readOnly = true)
	public Mix mix(LocalDate from, LocalDate to) {
		check(from, to);
		List<Fact> list = facts.facts(from, to);
		List<Fact> bookings = list.stream().filter(Fact::booking).toList();
		long total = bookings.size();
		double commission = props.otaCommission().doubleValue();

		Map<String, Long> revenueByChannel = revenueBy(list, f -> f.channel().wire());
		List<Share> channels = new ArrayList<>();
		for (BookingChannel c : BookingChannel.values()) {
			long n = bookings.stream().filter(f -> f.channel() == c).count();
			channels.add(new Share(c.wire(), n, pct(n, total), revenueByChannel.getOrDefault(c.wire(), 0L), c == BookingChannel.OTA ? commission : 0.0));
		}
		channels.sort(Comparator.comparingLong(Share::bookings).reversed());

		Map<String, Long> byNationality = bookings.stream().collect(Collectors.groupingBy(Fact::nationality, Collectors.counting()));
		Map<String, Long> revenueByNationality = revenueBy(list, Fact::nationality);
		List<Map.Entry<String, Long>> ranked = byNationality.entrySet().stream()
				.sorted(Map.Entry.<String, Long>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey())).toList();
		List<Share> nationalities = new ArrayList<>();
		long otherBookings = 0;
		long otherRevenue = 0;
		for (int i = 0; i < ranked.size(); i++) {
			var e = ranked.get(i);
			if (i < 5) {
				nationalities.add(new Share(e.getKey(), e.getValue(), pct(e.getValue(), total), revenueByNationality.getOrDefault(e.getKey(), 0L), null));
			}
			else {
				otherBookings += e.getValue();
				otherRevenue += revenueByNationality.getOrDefault(e.getKey(), 0L);
			}
		}
		if (otherBookings > 0) {
			nationalities.add(new Share("Other", otherBookings, pct(otherBookings, total), otherRevenue, null));
		}

		Map<String, Long> byStay = bookings.stream().collect(Collectors.groupingBy(f -> stayBucket(f.stayNights()), Collectors.counting()));
		List<Share> stays = new ArrayList<>();
		for (String b : STAY_BUCKETS) {
			long n = byStay.getOrDefault(b, 0L);
			stays.add(new Share(b, n, pct(n, total), 0, null));
		}
		double avg = bookings.stream().mapToInt(Fact::stayNights).average().orElse(0);
		return new Mix(channels, nationalities, stays, Math.round(avg * 10) / 10.0, total);
	}

	/** The report builder: revenue, nights, bookings and ADR per month, channel, room type or nationality. */
	@Transactional(readOnly = true)
	public List<Row> breakdown(LocalDate from, LocalDate to, Dimension dim) {
		check(from, to);
		List<Fact> list = facts.facts(from, to);
		Map<String, double[]> acc = dim == Dimension.MONTH ? new TreeMap<>() : new LinkedHashMap<>();
		if (dim == Dimension.MONTH) {
			for (LocalDate m = from.withDayOfMonth(1); !m.isAfter(to); m = m.plusMonths(1)) {
				acc.put(m.toString().substring(0, 7), new double[4]);
			}
		}
		for (Fact f : list) {
			double[] a = acc.computeIfAbsent(dim.key(f), k -> new double[4]);
			a[0] += f.room();
			a[1] += f.services();
			a[2] += f.night() ? 1 : 0;
			a[3] += f.booking() ? 1 : 0;
		}
		List<Row> rows = acc.entrySet().stream().map(e -> {
			double[] a = e.getValue();
			long nights = (long) a[2];
			return new Row(e.getKey(), Math.round(a[0] + a[1]), nights, (long) a[3], nights == 0 ? 0 : Math.round(a[0] / nights));
		}).collect(Collectors.toCollection(ArrayList::new));
		if (dim != Dimension.MONTH) {
			rows.sort(Comparator.comparingLong(Row::revenue).reversed());
		}
		return rows;
	}

	private static Map<String, Long> revenueBy(List<Fact> list, Function<Fact, String> key) {
		Map<String, Double> sums = list.stream().collect(Collectors.groupingBy(key, Collectors.summingDouble(f -> f.room() + f.services())));
		Map<String, Long> out = new LinkedHashMap<>();
		sums.forEach((k, v) -> out.put(k, Math.round(v)));
		return out;
	}

	static String stayBucket(int nights) {
		return nights >= 7 ? "7+" : nights >= 5 ? "5–6" : Integer.toString(Math.max(1, nights));
	}

	private static double pct(long n, long total) {
		return total == 0 ? 0 : Math.round(1000.0 * n / total) / 10.0;
	}
}
