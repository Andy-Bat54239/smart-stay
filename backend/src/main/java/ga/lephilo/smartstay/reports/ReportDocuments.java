package ga.lephilo.smartstay.reports;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import ga.lephilo.smartstay.auth.Lang;
import ga.lephilo.smartstay.billing.FolioService;
import ga.lephilo.smartstay.common.HotelClock;
import ga.lephilo.smartstay.forecasting.ForecastService;
import ga.lephilo.smartstay.guests.Guest;
import ga.lephilo.smartstay.guests.GuestRepository;
import ga.lephilo.smartstay.reports.ReportDoc.Cell;
import ga.lephilo.smartstay.reports.ReportDoc.Table;
import ga.lephilo.smartstay.reservations.ResStatus;
import ga.lephilo.smartstay.reservations.Reservation;
import ga.lephilo.smartstay.reservations.ReservationRepository;
import ga.lephilo.smartstay.rooms.Room;
import ga.lephilo.smartstay.rooms.RoomRepository;

/** Builds each {@link ReportKind} as a {@link ReportDoc} in English or French. */
@Component
class ReportDocuments {

	static final List<String> METRICS = List.of("revenue", "nights", "bookings", "adr");

	private static final Map<String, String[]> CHANNEL = Map.of(
			"direct", new String[] { "Direct (web & app)", "Direct (site & app)" },
			"phone", new String[] { "Phone / WhatsApp", "Téléphone / WhatsApp" },
			"ota", new String[] { "OTA", "OTA" },
			"walk-in", new String[] { "Walk-in", "Sans réservation" });
	private static final Map<String, String> NATIONALITY_FR = Map.ofEntries(Map.entry("Cameroon", "Cameroun"),
			Map.entry("Equatorial Guinea", "Guinée équatoriale"), Map.entry("Other", "Autres"), Map.entry("Senegal", "Sénégal"),
			Map.entry("Nigeria", "Nigéria"), Map.entry("Belgium", "Belgique"), Map.entry("Italy", "Italie"), Map.entry("Morocco", "Maroc"),
			Map.entry("Germany", "Allemagne"), Map.entry("Spain", "Espagne"), Map.entry("United States", "États-Unis"));

	private final ReportService reports;
	private final FactQueries facts;
	private final ReservationRepository reservations;
	private final GuestRepository guests;
	private final RoomRepository rooms;
	private final FolioService folios;
	private final ForecastService forecasts;
	private final HotelClock clock;

	ReportDocuments(ReportService reports, FactQueries facts, ReservationRepository reservations, GuestRepository guests, RoomRepository rooms,
			FolioService folios, ForecastService forecasts, HotelClock clock) {
		this.reports = reports;
		this.facts = facts;
		this.reservations = reservations;
		this.guests = guests;
		this.rooms = rooms;
		this.folios = folios;
		this.forecasts = forecasts;
		this.clock = clock;
	}

	@Transactional(readOnly = true)
	ReportDoc build(ReportKind kind, LocalDate from, LocalDate to, Dimension dim, List<String> metrics, Lang lang) {
		return switch (kind) {
			case PERFORMANCE -> performance(from, to, lang);
			case REVENUE -> revenue(from, to, lang);
			case ARRIVALS -> arrivals(from, lang);
			case FORECAST -> forecast(from, to, lang);
			case CUSTOM -> custom(from, to, dim == null ? Dimension.MONTH : dim, metrics == null || metrics.isEmpty() ? METRICS : metrics, lang);
		};
	}

	/** File name without extension, e.g. {@code performance-2026-11-01-2026-11-30}. */
	static String fileName(ReportKind kind, LocalDate from, LocalDate to) {
		return "lephilo-" + kind.wire() + "-" + from + (kind == ReportKind.ARRIVALS || from.equals(to) ? "" : "-" + to);
	}

	// ── Performance summary ─────────────────────────────────────────────────

	private ReportDoc performance(LocalDate from, LocalDate to, Lang lang) {
		ReportService.KpiReport k = reports.kpis(from, to);
		var c = k.current();
		var p = k.previous();
		List<Table> tables = new ArrayList<>();
		Table kpi = new Table(t(lang, "Key figures", "Indicateurs clés"),
				List.of(t(lang, "Indicator", "Indicateur"), t(lang, "This period", "Période"), t(lang, "Previous period", "Période précédente"),
						t(lang, "Change", "Évolution")));
		kpi.add(Cell.text(t(lang, "Occupancy", "Taux d’occupation")), Cell.percent(c.occupancy()), Cell.percent(p.occupancy()), change(c.occupancy(), p.occupancy()));
		kpi.add(Cell.text(t(lang, "Nights sold", "Nuitées vendues")), Cell.integer(c.nightsSold()), Cell.integer(p.nightsSold()), change(c.nightsSold(), p.nightsSold()));
		kpi.add(Cell.text(t(lang, "Arrivals", "Arrivées")), Cell.integer(c.bookings()), Cell.integer(p.bookings()), change(c.bookings(), p.bookings()));
		kpi.add(Cell.text(t(lang, "ADR", "Prix moyen (ADR)")), Cell.money(c.adr()), Cell.money(p.adr()), change(c.adr(), p.adr()));
		kpi.add(Cell.text("RevPAR"), Cell.money(c.revpar()), Cell.money(p.revpar()), change(c.revpar(), p.revpar()));
		kpi.add(Cell.text("GOPPAR"), Cell.money(c.goppar()), Cell.money(p.goppar()), change(c.goppar(), p.goppar()));
		kpi.add(Cell.text(t(lang, "Room revenue", "CA chambres")), Cell.money(c.roomRevenue()), Cell.money(p.roomRevenue()), change(c.roomRevenue(), p.roomRevenue()));
		kpi.add(Cell.text(t(lang, "Services & F&B", "Services & restauration")), Cell.money(c.servicesRevenue()), Cell.money(p.servicesRevenue()),
				change(c.servicesRevenue(), p.servicesRevenue()));
		kpi.add(Cell.text(t(lang, "Total revenue", "CA total")), Cell.money(c.revenue()), Cell.money(p.revenue()), change(c.revenue(), p.revenue()));
		tables.add(kpi);

		long days = ChronoUnit.DAYS.between(from, to) + 1;
		Grain grain = days <= 31 ? Grain.DAY : days <= 183 ? Grain.WEEK : Grain.MONTH;
		Table rev = new Table(t(lang, "Revenue", "Chiffre d’affaires"),
				List.of(grainLabel(grain, lang), t(lang, "Rooms", "Chambres"), t(lang, "Services & F&B", "Services & restauration"), "Total"));
		long sr = 0;
		long ss = 0;
		for (ReportService.Point pt : reports.revenue(from, to, grain)) {
			rev.add(Cell.text(bucket(pt.start(), grain, lang)), Cell.money(pt.rooms()), Cell.money(pt.services()), Cell.money(pt.rooms() + pt.services()));
			sr += pt.rooms();
			ss += pt.services();
		}
		rev.add(Cell.text("Total"), Cell.money(sr), Cell.money(ss), Cell.money(sr + ss));
		tables.add(rev.withTotal());

		ReportService.Mix mix = reports.mix(from, to);
		Table ch = new Table(t(lang, "Channels", "Canaux"), List.of(t(lang, "Channel", "Canal"), t(lang, "Arrivals", "Arrivées"),
				t(lang, "Share", "Part"), t(lang, "Revenue", "CA"), "Commission"));
		mix.channels().forEach(s -> ch.add(Cell.text(channel(s.key(), lang)), Cell.integer(s.bookings()), Cell.percent(s.share()), Cell.money(s.revenue()),
				Cell.percent(s.commission() == null ? null : s.commission() * 100)));
		tables.add(ch);
		Table nat = new Table(t(lang, "Nationalities", "Nationalités"), List.of(t(lang, "Nationality", "Nationalité"), t(lang, "Arrivals", "Arrivées"),
				t(lang, "Share", "Part"), t(lang, "Revenue", "CA")));
		mix.nationalities().forEach(s -> nat.add(Cell.text(nationality(s.key(), lang)), Cell.integer(s.bookings()), Cell.percent(s.share()), Cell.money(s.revenue())));
		tables.add(nat);
		Table los = new Table(t(lang, "Length of stay", "Durée de séjour") + " · " + t(lang, "average ", "moyenne ") + PdfRenderer.format(Cell.decimal(mix.averageNights()), lang),
				List.of(t(lang, "Nights", "Nuits"), t(lang, "Arrivals", "Arrivées"), t(lang, "Share", "Part")));
		mix.lengthOfStay().forEach(s -> los.add(Cell.text(s.key()), Cell.integer(s.bookings()), Cell.percent(s.share())));
		tables.add(los);

		return new ReportDoc(ReportKind.PERFORMANCE.title(lang),
				period(from, to, lang) + " · " + t(lang, "compared with ", "comparé à ") + period(p.from(), p.to(), lang), footnote(k.costRatio(), lang), tables);
	}

	// ── Revenue by day ──────────────────────────────────────────────────────

	private ReportDoc revenue(LocalDate from, LocalDate to, Lang lang) {
		ReportService.check(from, to);
		int roomCount = facts.rooms();
		Map<LocalDate, double[]> days = new TreeMap<>();
		for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
			days.put(d, new double[3]);
		}
		for (Fact f : facts.facts(from, to)) {
			double[] a = days.get(f.day());
			a[0] += f.night() ? 1 : 0;
			a[1] += f.room();
			a[2] += f.services();
		}
		Table table = new Table(t(lang, "Revenue by day", "Chiffre d’affaires par jour"), List.of("Date", t(lang, "Nights sold", "Nuitées"),
				t(lang, "Occupancy", "Occupation"), t(lang, "Rooms", "Chambres"), t(lang, "Services & F&B", "Services & restauration"), "Total"));
		double[] sum = new double[3];
		days.forEach((d, a) -> {
			long room = Math.round(a[1]);
			long services = Math.round(a[2]);
			table.add(Cell.text(date(d, lang)), Cell.integer((long) a[0]), Cell.percent(roomCount == 0 ? 0 : 100.0 * a[0] / roomCount), Cell.money(room),
					Cell.money(services), Cell.money(room + services));
			sum[0] += a[0];
			sum[1] += room;
			sum[2] += services;
		});
		table.add(Cell.text("Total"), Cell.integer((long) sum[0]), Cell.percent(roomCount == 0 ? 0 : 100.0 * sum[0] / ((long) roomCount * days.size())),
				Cell.money((long) sum[1]), Cell.money((long) sum[2]), Cell.money((long) (sum[1] + sum[2])));
		return new ReportDoc(ReportKind.REVENUE.title(lang), period(from, to, lang), footnote(null, lang), List.of(table.withTotal()));
	}

	// ── Arrivals and departures ─────────────────────────────────────────────

	private ReportDoc arrivals(LocalDate day, Lang lang) {
		List<Reservation> in = reservations.findArrivals(day, EnumSet.of(ResStatus.PENDING, ResStatus.CONFIRMED, ResStatus.CHECKED_IN));
		List<Reservation> out = reservations.findDepartures(day, EnumSet.of(ResStatus.CHECKED_IN, ResStatus.CHECKED_OUT));
		List<Reservation> all = new ArrayList<>(in);
		all.addAll(out);
		Map<UUID, String> names = guests.findAllById(all.stream().map(Reservation::getGuestId).collect(Collectors.toSet())).stream()
				.collect(Collectors.toMap(Guest::getId, Guest::getName));
		Map<UUID, String> numbers = rooms.findAllById(all.stream().map(Reservation::getRoomId).filter(java.util.Objects::nonNull).collect(Collectors.toSet()))
				.stream().collect(Collectors.toMap(Room::getId, Room::getNumber));
		Map<UUID, FolioService.Summary> sums = folios.summaries(all);
		Function<String, Table> table = title -> new Table(title, List.of(t(lang, "Booking", "Réservation"), t(lang, "Guest", "Client"),
				t(lang, "Room", "Chambre"), t(lang, "Nights", "Nuits"), t(lang, "Adults", "Adultes"), t(lang, "Status", "Statut"), t(lang, "Balance", "Solde")));
		Table arrivals = table.apply(t(lang, "Arrivals", "Arrivées") + " (" + in.size() + ")");
		Table departures = table.apply(t(lang, "Departures", "Départs") + " (" + out.size() + ")");
		for (Reservation r : sort(in, names)) {
			arrivals.add(row(r, names, numbers, sums, lang));
		}
		for (Reservation r : sort(out, names)) {
			departures.add(row(r, names, numbers, sums, lang));
		}
		return new ReportDoc(ReportKind.ARRIVALS.title(lang), date(day, lang), null, List.of(arrivals, departures));
	}

	private static List<Reservation> sort(List<Reservation> list, Map<UUID, String> names) {
		return list.stream().sorted((a, b) -> names.getOrDefault(a.getGuestId(), "").compareToIgnoreCase(names.getOrDefault(b.getGuestId(), ""))).toList();
	}

	private static Cell[] row(Reservation r, Map<UUID, String> names, Map<UUID, String> numbers, Map<UUID, FolioService.Summary> sums, Lang lang) {
		String room = r.getRoomId() == null ? r.getRoomType().wire() + " · " + t(lang, "to assign", "à attribuer")
				: r.getRoomType().wire() + " " + numbers.getOrDefault(r.getRoomId(), "");
		return new Cell[] { Cell.text(r.getRef()), Cell.text(names.getOrDefault(r.getGuestId(), "—")), Cell.text(room), Cell.integer(r.nights()),
				Cell.integer(r.getAdults()), Cell.text(status(r.getStatus(), lang)), Cell.money(sums.get(r.getId()).balance()) };
	}

	// ── Occupancy forecast ──────────────────────────────────────────────────

	/** The latest forecast for as many nights as the period has, starting today (whatever {@code from} is). */
	private ReportDoc forecast(LocalDate from, LocalDate to, Lang lang) {
		ReportService.check(from, to);
		int nights = (int) ChronoUnit.DAYS.between(from, to) + 1;
		ForecastService.View v = forecasts.view(nights);
		LocalDate last = v.today().plusDays(Math.min(nights, v.days().isEmpty() ? nights : v.days().size()) - 1);
		String foot = t(lang, "Seasonality + pickup model learnt from the hotel's own bookings; accuracy measured on the last 8 weeks, forecast 7 days ahead. "
				+ "Price suggestions are not applied: room prices only change when staff change them. Rules and public holidays are demo values to confirm.",
				"Modèle saisonnalité + rythme de réservation appris sur les réservations de l’hôtel ; précision mesurée sur les 8 dernières semaines, prévues 7 jours avant. "
						+ "Les suggestions de prix ne sont pas appliquées : les tarifs ne changent que si le personnel les modifie. Règles et jours fériés à confirmer.");
		if (v.asOf() == null) {
			Table none = new Table(t(lang, "No forecast yet", "Pas encore de prévision"), List.of(t(lang, "The forecasting service has not run yet.",
					"Le service de prévision n’a pas encore tourné.")));
			return new ReportDoc(ReportKind.FORECAST.title(lang), period(v.today(), last, lang), foot, List.of(none));
		}
		List<String> types = new ArrayList<>(v.prices().keySet());
		List<Table> tables = new ArrayList<>();

		double avg = v.days().stream().mapToDouble(d -> d.total().occupancy()).average().orElse(0);
		double roomNights = v.days().stream().mapToDouble(d -> d.total().expected()).sum();
		Table summary = new Table(t(lang, "Summary", "Synthèse"), List.of(t(lang, "Indicator", "Indicateur"), t(lang, "Value", "Valeur")));
		summary.add(Cell.text(t(lang, "Average occupancy", "Occupation moyenne")), Cell.percent(avg));
		summary.add(Cell.text(t(lang, "Room-nights expected", "Nuitées prévues")), Cell.decimal(Math.round(roomNights * 10) / 10.0));
		summary.add(Cell.text(t(lang, "Accuracy (last 8 weeks)", "Précision (8 dernières semaines)")), Cell.percent(v.accuracy()));
		summary.add(Cell.text(t(lang, "History used (days)", "Historique utilisé (jours)")), Cell.integer(v.historyDays() == null ? 0 : v.historyDays()));
		summary.add(Cell.text(t(lang, "Overbooking risk nights", "Nuits à risque de surréservation")),
				Cell.integer(v.risks().stream().filter(r -> !r.date().isAfter(last)).count()));
		tables.add(summary);

		List<String> headers = new ArrayList<>(List.of("Date", t(lang, "Occupancy", "Occupation"), t(lang, "Likely range", "Fourchette"),
				t(lang, "Booked rooms", "Chambres réservées")));
		headers.addAll(types);
		headers.add(t(lang, "Holiday / event", "Férié / événement"));
		Table days = new Table(t(lang, "Night by night", "Nuit par nuit"), headers);
		for (ForecastService.DayView d : v.days()) {
			List<Cell> row = new ArrayList<>();
			row.add(Cell.text(date(d.date(), lang)));
			row.add(Cell.percent(d.total().occupancy()));
			row.add(Cell.text(Math.round(100 * d.total().low() / d.total().capacity()) + "–" + Math.round(100 * d.total().high() / d.total().capacity()) + t(lang, "%", " %")));
			row.add(Cell.integer(d.total().onBooks()));
			types.forEach(tp -> row.add(Cell.percent(d.types().containsKey(tp) ? d.types().get(tp).occupancy() : null)));
			List<String> notes = new ArrayList<>();
			if (d.holiday() != null) {
				notes.add(t(lang, d.holiday().en(), d.holiday().fr()));
			}
			v.events().stream().filter(e -> !d.date().isBefore(e.start()) && !d.date().isAfter(e.end())).forEach(e -> notes.add(e.name() + " (+" + e.points() + ")"));
			row.add(Cell.text(String.join(" · ", notes)));
			days.add(row.toArray(Cell[]::new));
		}
		tables.add(days);

		Table recs = new Table(t(lang, "Price suggestions", "Suggestions de prix"), List.of("Date", t(lang, "Room type", "Type de chambre"),
				t(lang, "Demand", "Demande"), t(lang, "Suggestion", "Suggestion"), t(lang, "Price", "Tarif"), t(lang, "Suggested price", "Tarif suggéré"),
				t(lang, "Decision", "Décision")));
		v.recommendations().stream().filter(r -> !r.date().isAfter(last)).forEach(r -> recs.add(Cell.text(date(r.date(), lang)), Cell.text(r.roomType().wire()),
				Cell.percent(r.occupancy()), Cell.change((double) r.change()), Cell.money(r.price()), Cell.money(r.suggested()),
				Cell.text(r.decision() == null ? "—" : "accepted".equals(r.decision()) ? t(lang, "Accepted", "Acceptée") : t(lang, "Dismissed", "Ignorée"))));
		tables.add(recs);

		String asOf = v.asOf().atZone(clock.zone()).format(DateTimeFormatter.ofPattern("d MMM yyyy HH:mm", locale(lang)));
		return new ReportDoc(ReportKind.FORECAST.title(lang), period(v.today(), last, lang) + " · " + t(lang, "forecast of ", "prévision du ") + asOf
				+ (v.stale() ? t(lang, " (not up to date)", " (pas à jour)") : ""), foot, tables);
	}

	// ── Report builder ──────────────────────────────────────────────────────

	private ReportDoc custom(LocalDate from, LocalDate to, Dimension dim, List<String> metrics, Lang lang) {
		List<String> wanted = METRICS.stream().filter(metrics::contains).toList();
		List<String> headers = new ArrayList<>();
		headers.add(switch (dim) {
			case MONTH -> t(lang, "Month", "Mois");
			case CHANNEL -> t(lang, "Channel", "Canal");
			case TYPE -> t(lang, "Room type", "Type de chambre");
			case NATIONALITY -> t(lang, "Nationality", "Nationalité");
		});
		Map<String, String> label = new HashMap<>(Map.of("revenue", t(lang, "Revenue", "CA"), "nights", t(lang, "Room-nights", "Nuitées"),
				"bookings", t(lang, "Arrivals", "Arrivées"), "adr", t(lang, "ADR", "Prix moyen")));
		wanted.forEach(m -> headers.add(label.get(m)));
		Table table = new Table(t(lang, "Breakdown", "Répartition"), headers);
		List<ReportService.Row> rows = reports.breakdown(from, to, dim);
		long revenue = 0;
		long nights = 0;
		long bookings = 0;
		double room = 0;
		for (ReportService.Row r : rows) {
			String key = switch (dim) {
				case MONTH -> bucket(LocalDate.parse(r.key() + "-01"), Grain.MONTH, lang);
				case CHANNEL -> channel(r.key(), lang);
				case NATIONALITY -> nationality(r.key(), lang);
				case TYPE -> r.key();
			};
			table.add(cells(key, wanted, r.revenue(), r.nights(), r.bookings(), r.adr()));
			revenue += r.revenue();
			nights += r.nights();
			bookings += r.bookings();
			room += (double) r.adr() * r.nights();
		}
		table.add(cells("Total", wanted, revenue, nights, bookings, nights == 0 ? 0 : Math.round(room / nights)));
		return new ReportDoc(ReportKind.CUSTOM.title(lang), period(from, to, lang), footnote(null, lang), List.of(table.withTotal()));
	}

	private static Cell[] cells(String key, List<String> metrics, long revenue, long nights, long bookings, long adr) {
		List<Cell> out = new ArrayList<>();
		out.add(Cell.text(key));
		for (String m : metrics) {
			out.add(switch (m) {
				case "revenue" -> Cell.money(revenue);
				case "nights" -> Cell.integer(nights);
				case "bookings" -> Cell.integer(bookings);
				default -> Cell.money(adr);
			});
		}
		return out.toArray(Cell[]::new);
	}

	// ── Text ────────────────────────────────────────────────────────────────

	static String t(Lang lang, String en, String fr) {
		return lang == Lang.FR ? fr : en;
	}

	private static Cell change(double now, double before) {
		return Cell.change(before == 0 ? null : 100.0 * (now - before) / before);
	}

	private static String footnote(Double costRatio, Lang lang) {
		String base = t(lang, "Amounts in FCFA before tax, counted when earned: room revenue on each night stayed (less discounts), add-ons on the arrival day, other charges on the day they were made.",
				"Montants en FCFA hors taxes, comptés à la réalisation : CA chambres sur chaque nuit (remises déduites), options le jour d’arrivée, autres prestations le jour où elles sont facturées.");
		return costRatio == null ? base : base + " " + t(lang, "GOPPAR assumes operating costs of " + Math.round(costRatio * 100) + "% of revenue (to confirm).",
				"Le GOPPAR suppose des coûts d’exploitation de " + Math.round(costRatio * 100) + " % du CA (à confirmer).");
	}

	private static Locale locale(Lang lang) {
		return lang == Lang.FR ? Locale.FRENCH : Locale.ENGLISH;
	}

	static String date(LocalDate d, Lang lang) {
		return d.format(DateTimeFormatter.ofPattern(lang == Lang.FR ? "EEE d MMM yyyy" : "EEE d MMM yyyy", locale(lang)));
	}

	static String period(LocalDate from, LocalDate to, Lang lang) {
		DateTimeFormatter f = DateTimeFormatter.ofPattern("d MMM yyyy", locale(lang));
		return from.equals(to) ? from.format(f) : from.format(f) + " – " + to.format(f);
	}

	private static String bucket(LocalDate start, Grain grain, Lang lang) {
		return switch (grain) {
			case DAY -> start.format(DateTimeFormatter.ofPattern("EEE d MMM", locale(lang)));
			case WEEK -> t(lang, "Week of ", "Semaine du ") + start.format(DateTimeFormatter.ofPattern("d MMM", locale(lang)));
			case MONTH -> start.format(DateTimeFormatter.ofPattern("MMMM yyyy", locale(lang)));
			case YEAR -> Integer.toString(start.getYear());
		};
	}

	private static String grainLabel(Grain grain, Lang lang) {
		return switch (grain) {
			case DAY -> t(lang, "Day", "Jour");
			case WEEK -> t(lang, "Week", "Semaine");
			case MONTH -> t(lang, "Month", "Mois");
			case YEAR -> t(lang, "Year", "Année");
		};
	}

	private static String channel(String key, Lang lang) {
		String[] l = CHANNEL.get(key);
		return l == null ? key : l[lang == Lang.FR ? 1 : 0];
	}

	private static String nationality(String key, Lang lang) {
		return lang == Lang.FR ? NATIONALITY_FR.getOrDefault(key, key) : key;
	}

	private static String status(ResStatus s, Lang lang) {
		return switch (s) {
			case PENDING -> t(lang, "Pending", "En attente");
			case CONFIRMED -> t(lang, "Confirmed", "Confirmée");
			case CHECKED_IN -> t(lang, "Checked in", "Arrivé");
			case CHECKED_OUT -> t(lang, "Checked out", "Parti");
			case CANCELLED -> t(lang, "Cancelled", "Annulée");
		};
	}
}
