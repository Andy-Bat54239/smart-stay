package ga.lephilo.smartstay.forecasting;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import ga.lephilo.smartstay.access.Role;
import ga.lephilo.smartstay.audit.AuditCat;
import ga.lephilo.smartstay.audit.AuditService;
import ga.lephilo.smartstay.audit.AuditService.Text;
import ga.lephilo.smartstay.audit.Risk;
import ga.lephilo.smartstay.auth.CurrentUser;
import ga.lephilo.smartstay.auth.SessionUser;
import ga.lephilo.smartstay.common.ApiException;
import ga.lephilo.smartstay.common.HotelClock;
import ga.lephilo.smartstay.events.Live;
import ga.lephilo.smartstay.events.Topic;
import ga.lephilo.smartstay.forecasting.ForecastStore.Decision;
import ga.lephilo.smartstay.forecasting.ForecastStore.Night;
import ga.lephilo.smartstay.forecasting.ForecastStore.Run;
import ga.lephilo.smartstay.notifications.NoticeKind;
import ga.lephilo.smartstay.notifications.NoticeService;
import ga.lephilo.smartstay.rooms.RoomType;

/**
 * The occupancy forecast. The Python service computes it from the bookings (nightly, when an event
 * changes, or on request); it is stored, and this service derives from it the price suggestions,
 * overbooking risks and staffing, with the rules in {@link ForecastProperties}. When the service
 * can't be reached, the last forecast stays, marked stale, and managers get one notice.
 */
@Service
public class ForecastService {

	private static final Logger log = LoggerFactory.getLogger(ForecastService.class);
	/** History sent to the model. */
	static final int HISTORY_DAYS = 730;
	/** A failed catch-up is tried again after this long. */
	static final Duration RETRY = Duration.ofMinutes(30);

	public record CellView(double expected, double occupancy, double low, double high, int onBooks, int capacity) {
	}

	public record HolidayView(LocalDate date, String en, String fr) {
	}

	/** A night for the hotel and each room type (by frontend name); {@code eventPoints} are the events' points the forecast includes. */
	public record DayView(LocalDate date, CellView total, Map<String, CellView> types, HolidayView holiday, int eventPoints) {
	}

	public record EventView(UUID id, String name, LocalDate start, LocalDate end, int points, Instant createdAt, String createdBy) {
	}

	/** A price suggestion ({@code change} in %) and what a manager decided ("accepted"/"dismissed"); prices never change. */
	public record Recommendation(LocalDate date, RoomType roomType, double occupancy, int change, long price, long suggested, String decision,
			Integer decidedChange, String decidedBy, Instant decidedAt) {
	}

	public record RiskDay(LocalDate date, List<RoomType> roomTypes, boolean overbooked) {
	}

	public record StaffDay(LocalDate date, int rooms, int housekeepers, int frontDesk, int kitchen) {
	}

	/**
	 * The latest forecast from today. {@code stale} when there is none from today or the last attempt failed
	 * ({@code lastAttempt}, {@code lastAttemptFailed}); the model fields are null until a first forecast exists.
	 */
	public record View(LocalDate today, Instant asOf, boolean stale, Instant lastAttempt, boolean lastAttemptFailed, String method,
			Integer historyDays, Integer stays, Double mape, Double accuracy, List<ForecastClient.Week> weeks, List<ForecastClient.Recent> recent,
			ForecastClient.Factors factors, List<DayView> days, List<HolidayView> holidays, List<EventView> events,
			List<Recommendation> recommendations, List<RiskDay> risks, List<StaffDay> staffing, double elasticity, Map<String, Long> prices) {
	}

	public record EventRequest(String name, LocalDate start, LocalDate end, Integer points) {
	}

	public record DecisionRequest(LocalDate date, RoomType roomType, Integer change, String decision) {
	}

	private static final DateTimeFormatter EN_DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH);
	private static final DateTimeFormatter FR_DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.FRENCH);

	private final ForecastClient client;
	private final ForecastStore store;
	private final ForecastProperties props;
	private final NoticeService notices;
	private final AuditService audit;
	private final HotelClock clock;
	private final Live live;
	private final TransactionTemplate tx;
	private final ReentrantLock lock = new ReentrantLock();

	public ForecastService(ForecastClient client, ForecastStore store, ForecastProperties props, NoticeService notices, AuditService audit,
			HotelClock clock, Live live, TransactionTemplate tx) {
		this.client = client;
		this.store = store;
		this.props = props;
		this.notices = notices;
		this.audit = audit;
		this.clock = clock;
		this.live = live;
		this.tx = tx;
	}

	// ── Refreshing ──────────────────────────────────────────────────────────

	/** Asks the model for a new forecast and stores it; false (and a failed run) when the service can't be reached. */
	public boolean refresh(Trigger trigger) {
		lock.lock();
		try {
			LocalDate today = clock.today();
			ForecastClient.Request request = tx.execute(st -> request(today));
			ForecastClient.Response response;
			try {
				if (request.rooms().isEmpty()) {
					throw new ForecastClient.Unavailable("No rooms to forecast", null);
				}
				response = client.forecast(request);
			}
			catch (RuntimeException ex) {
				failed(trigger, today, ex);
				return false;
			}
			tx.executeWithoutResult(st -> {
				store.saveOk(trigger, today, response);
				store.prune();
				postRisks(today);
				live.changed(Topic.FORECAST);
			});
			log.info("Forecast {} from {}: {} nights, backtest MAPE {}", trigger, today, response.days().size(), response.backtest().mape());
			return true;
		}
		finally {
			lock.unlock();
		}
	}

	/** Manager's "Refresh": the new forecast, or 503 {@code forecast-unavailable} (the last one stays). */
	public void refreshNow() {
		if (!refresh(Trigger.MANUAL)) {
			throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "forecast-unavailable",
					"The forecasting service can't be reached; the last forecast is shown");
		}
	}

	/** Catch-up: refresh when there is no forecast from today, at most every {@link #RETRY} while the service is down. */
	public boolean ensureFresh() {
		LocalDate today = clock.today();
		if (store.latest(true).filter(r -> !r.today().isBefore(today)).isPresent()) {
			return false;
		}
		Optional<Run> last = store.latest(false);
		if (last.isPresent() && !last.get().ok() && last.get().ranAt().isAfter(Instant.now().minus(RETRY))) {
			return false;
		}
		return refresh(Trigger.CATCH_UP);
	}

	private ForecastClient.Request request(LocalDate today) {
		Map<String, Integer> rooms = new LinkedHashMap<>();
		store.roomTypes().forEach(r -> rooms.put(((RoomType) r[0]).wire(), (Integer) r[1]));
		List<ForecastClient.Event> events = store.events(today).stream()
			.map(e -> new ForecastClient.Event(e.start(), e.end(), e.points()))
			.toList();
		return new ForecastClient.Request(today, props.horizon(), rooms, store.stays(today.minusDays(HISTORY_DAYS)), events);
	}

	private void failed(Trigger trigger, LocalDate today, RuntimeException ex) {
		log.warn("Forecast {} failed: {}", trigger, ex.getMessage());
		tx.executeWithoutResult(st -> {
			boolean wasUp = store.latest(false).map(Run::ok).orElse(true);
			store.saveFailed(trigger, today, ex.getMessage());
			if (wasUp) {
				String since = store.latest(true).map(r -> r.today().toString()).orElse(null);
				notices.post(NoticeKind.AI, EnumSet.of(Role.MANAGER, Role.ADMIN), false,
						"The forecasting service can't be reached. " + (since == null ? "No forecast yet." : "The forecast from " + since + " is shown until it's back."),
						"Le service de prévision est injoignable. " + (since == null ? "Aucune prévision pour l’instant." : "La prévision du " + since + " reste affichée en attendant."),
						"/forecasting");
			}
			live.changed(Topic.FORECAST);
		});
	}

	/** One notice per night with a new overbooking risk (each night and room type is only reported once). */
	private void postRisks(LocalDate today) {
		store.latest(true).ifPresent(run -> {
			for (RiskDay risk : risks(byDay(store.nights(run.id(), today, today.plusDays(props.riskDays() - 1))))) {
				List<RoomType> fresh = risk.roomTypes().stream().filter(t -> store.claimRiskNotice(risk.date(), t)).toList();
				if (fresh.isEmpty()) {
					continue;
				}
				String types = fresh.stream().map(RoomType::wire).collect(Collectors.joining(", "));
				notices.post(NoticeKind.AI, NoticeService.FRONT_DESK, risk.overbooked(),
						"Overbooking risk on " + risk.date().format(EN_DAY) + ": " + types + (risk.overbooked() ? " already overbooked" : " forecast nearly full")
								+ ". Stop OTA sales and keep a waiting list.",
						"Risque de surréservation le " + risk.date().format(FR_DAY) + " : " + types + (risk.overbooked() ? " déjà en surréservation" : " presque complet")
								+ ". Fermez les ventes OTA et gardez une liste d’attente.",
						"/reservations");
			}
		});
	}

	// ── Reading ─────────────────────────────────────────────────────────────

	/** The forecast for the next {@code days} nights (at most the horizon), with what is derived from it. */
	@Transactional(readOnly = true)
	public View view(int days) {
		LocalDate today = clock.today();
		int n = Math.max(1, Math.min(days, props.horizon()));
		Optional<Run> ok = store.latest(true);
		Optional<Run> last = store.latest(false);
		boolean lastFailed = last.map(r -> !r.ok()).orElse(false);
		boolean stale = ok.isEmpty() || ok.get().today().isBefore(today) || lastFailed;
		Map<String, Long> prices = new LinkedHashMap<>();
		store.roomTypes().forEach(r -> prices.put(((RoomType) r[0]).wire(), (Long) r[2]));
		List<EventView> events = store.events(today).stream()
			.map(e -> new EventView(e.id(), e.name(), e.start(), e.end(), e.points(), e.createdAt(), e.createdBy()))
			.toList();
		Instant lastAttempt = last.map(Run::ranAt).orElse(null);
		if (ok.isEmpty()) {
			return new View(today, null, true, lastAttempt, lastFailed, null, null, null, null, null, List.of(), List.of(), null, List.of(), List.of(),
					events, List.of(), List.of(), List.of(), props.elasticity(), prices);
		}
		Run run = ok.get();
		int span = Math.max(n, Math.max(props.pricing().days(), Math.max(props.riskDays(), props.staffing().days())));
		List<DayView> all = byDay(store.nights(run.id(), today, today.plusDays(span - 1)));
		List<DayView> shown = all.stream().filter(d -> d.date().isBefore(today.plusDays(n))).toList();
		List<HolidayView> holidays = run.model().holidays().stream()
			.filter(h -> !h.date().isBefore(today) && h.date().isBefore(today.plusDays(n)))
			.map(h -> new HolidayView(h.date(), h.en(), h.fr()))
			.toList();
		return new View(today, run.ranAt(), stale, lastAttempt, lastFailed, run.method(), run.historyDays(), run.stays(), run.mape(), run.accuracy(),
				run.model().weeks(), run.model().recent(), run.model().factors(), shown, holidays, events, recommendations(today, all, prices),
				risks(all.stream().filter(d -> d.date().isBefore(today.plusDays(props.riskDays()))).toList()), staffing(all), props.elasticity(), prices);
	}

	private static List<DayView> byDay(List<Night> nights) {
		Map<LocalDate, List<Night>> grouped = nights.stream().collect(Collectors.groupingBy(Night::day, TreeMap::new, Collectors.toList()));
		List<DayView> out = new ArrayList<>();
		grouped.forEach((day, list) -> {
			CellView total = null;
			Map<String, CellView> types = new LinkedHashMap<>();
			Night first = list.get(0);
			Map<String, Night> byType = new HashMap<>();
			list.forEach(x -> byType.put(x.roomType(), x));
			for (RoomType t : RoomType.values()) {
				Night x = byType.get(t.name());
				if (x != null) {
					types.put(t.wire(), cell(x));
				}
			}
			Night hotel = byType.get(ForecastStore.HOTEL);
			if (hotel != null) {
				total = cell(hotel);
			}
			HolidayView holiday = first.holidayEn() == null ? null : new HolidayView(day, first.holidayEn(), first.holidayFr());
			out.add(new DayView(day, total, types, holiday, first.eventPoints()));
		});
		return out;
	}

	private static CellView cell(Night x) {
		double occupancy = x.capacity() == 0 ? 0 : Math.round(1000.0 * x.expected() / x.capacity()) / 10.0;
		return new CellView(x.expected(), occupancy, x.low(), x.high(), x.onBooks(), x.capacity());
	}

	private List<Recommendation> recommendations(LocalDate today, List<DayView> days, Map<String, Long> prices) {
		LocalDate end = today.plusDays(props.pricing().days() - 1);
		Map<String, Decision> decided = new HashMap<>();
		store.decisions(today, end).forEach(d -> decided.put(d.day() + "/" + d.roomType().name(), d));
		List<Recommendation> out = new ArrayList<>();
		for (DayView d : days) {
			if (d.date().isAfter(end)) {
				break;
			}
			for (RoomType t : RoomType.values()) {
				CellView c = d.types().get(t.wire());
				if (c == null) {
					continue;
				}
				// A night with nothing left to sell needs no price decision.
				int change = c.onBooks() >= c.capacity() ? 0 : props.pricing().change(c.occupancy());
				Decision dec = decided.get(d.date() + "/" + t.name());
				if (change == 0 && dec == null) {
					continue;
				}
				long price = prices.getOrDefault(t.wire(), 0L);
				out.add(new Recommendation(d.date(), t, c.occupancy(), change, price, Math.round(price * (1 + change / 100.0)),
						dec == null ? null : dec.accepted() ? "accepted" : "dismissed", dec == null ? null : dec.change(), dec == null ? null : dec.decidedBy(),
						dec == null ? null : dec.decidedAt()));
			}
		}
		return out;
	}

	private List<RiskDay> risks(List<DayView> days) {
		List<RiskDay> out = new ArrayList<>();
		for (DayView d : days) {
			List<RoomType> types = new ArrayList<>();
			boolean overbooked = false;
			for (RoomType t : RoomType.values()) {
				CellView c = d.types().get(t.wire());
				if (c == null) {
					continue;
				}
				// Already overbooked, or still on sale with demand forecast to fill it (a sold-out type is not a risk).
				boolean over = c.onBooks() > c.capacity();
				if (over || c.onBooks() < c.capacity() && c.occupancy() >= props.riskAt()) {
					types.add(t);
					overbooked |= over;
				}
			}
			if (!types.isEmpty()) {
				out.add(new RiskDay(d.date(), types, overbooked));
			}
		}
		return out;
	}

	private List<StaffDay> staffing(List<DayView> days) {
		ForecastProperties.Staffing s = props.staffing();
		return days.stream().limit(s.days()).filter(d -> d.total() != null).map(d -> {
			int rooms = (int) Math.round(d.total().expected());
			return new StaffDay(d.date(), rooms, Math.max(s.minHousekeepers(), ceil(rooms, s.roomsPerHousekeeper())),
					rooms > s.busyAbove() ? s.busyFrontDesk() : s.frontDesk(), Math.max(s.minKitchen(), ceil(rooms, s.roomsPerCook())));
		}).toList();
	}

	private static int ceil(int a, int b) {
		return b <= 0 ? 0 : (a + b - 1) / b;
	}

	// ── Events and decisions ────────────────────────────────────────────────

	/** A local event that adds occupancy points to its nights; the forecast is refreshed. */
	public EventView addEvent(EventRequest req) {
		LocalDate today = clock.today();
		if (req.name() == null || req.name().isBlank()) {
			throw ApiException.badRequest("event-name-required", "Give the event a name");
		}
		LocalDate end = req.end() == null ? req.start() : req.end();
		if (req.start() == null || req.start().isBefore(today) || end.isBefore(req.start()) || end.isAfter(today.plusDays(props.horizon() - 1))) {
			throw ApiException.badRequest("invalid-event-dates", "Choose dates from today within the next " + props.horizon() + " days");
		}
		if (req.points() == null || req.points() < 1 || req.points() > 40) {
			throw ApiException.badRequest("invalid-event-points", "The impact is between 1 and 40 points");
		}
		SessionUser me = CurrentUser.require();
		UUID id = UUID.randomUUID();
		String name = req.name().strip();
		tx.executeWithoutResult(st -> {
			store.addEvent(id, name, req.start(), end, req.points(), me.id(), me.name());
			audit.record(AuditCat.SETTINGS, "forecast.event.create", id.toString(),
					new Text("Forecast event “" + name + "” added (" + range(req.start(), end) + ", +" + req.points() + " pts)",
							"Événement de prévision « " + name + " » ajouté (" + range(req.start(), end) + ", +" + req.points() + " pts)"),
					Risk.LOW);
			live.changed(Topic.FORECAST);
		});
		refresh(Trigger.EVENT);
		ForecastStore.Event e = store.event(id).orElseThrow();
		return new EventView(e.id(), e.name(), e.start(), e.end(), e.points(), e.createdAt(), e.createdBy());
	}

	public void deleteEvent(UUID id) {
		ForecastStore.Event e = store.event(id).orElseThrow(() -> ApiException.notFound("Event"));
		tx.executeWithoutResult(st -> {
			store.deleteEvent(id);
			audit.record(AuditCat.SETTINGS, "forecast.event.delete", id.toString(),
					new Text("Forecast event “" + e.name() + "” removed", "Événement de prévision « " + e.name() + " » supprimé"), Risk.LOW);
			live.changed(Topic.FORECAST);
		});
		refresh(Trigger.EVENT);
	}

	/** Records that a price suggestion was accepted or dismissed. Room prices are not changed. */
	@Transactional
	public void decide(DecisionRequest req) {
		LocalDate today = clock.today();
		if (req.date() == null || req.roomType() == null || req.date().isBefore(today) || req.date().isAfter(today.plusDays(props.pricing().days() - 1))
				|| req.change() == null || req.change() == 0 || Math.abs(req.change()) > 50) {
			throw ApiException.badRequest("invalid-recommendation", "This price suggestion is no longer offered");
		}
		if (!"accepted".equals(req.decision()) && !"dismissed".equals(req.decision())) {
			throw ApiException.badRequest("invalid-decision", "Accept or dismiss the suggestion");
		}
		boolean accepted = "accepted".equals(req.decision());
		SessionUser me = CurrentUser.require();
		store.decide(req.date(), req.roomType(), req.change(), accepted, me.id(), me.name());
		String pct = (req.change() > 0 ? "+" : "") + req.change() + " %";
		audit.record(AuditCat.SETTINGS, "forecast.price." + req.decision(), req.date() + "/" + req.roomType().wire(),
				new Text("Rate " + req.roomType().wire() + " " + req.date() + " " + pct + (accepted ? " accepted" : " dismissed") + " (suggestion only, price unchanged)",
						"Tarif " + req.roomType().wire() + " " + req.date() + " " + pct + (accepted ? " accepté" : " ignoré") + " (suggestion seulement, prix inchangé)"),
				Risk.LOW);
		live.changed(Topic.FORECAST);
	}

	private static String range(LocalDate start, LocalDate end) {
		return start.equals(end) ? start.toString() : start + " → " + end;
	}
}
