package ga.lephilo.smartstay.assistant;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import ga.lephilo.smartstay.access.Module;
import ga.lephilo.smartstay.access.Perm;
import ga.lephilo.smartstay.access.PermissionService;
import ga.lephilo.smartstay.assistant.ToolTokens.Grant;
import ga.lephilo.smartstay.auth.SessionUser;
import ga.lephilo.smartstay.common.ApiException;
import ga.lephilo.smartstay.common.HotelClock;
import ga.lephilo.smartstay.common.HotelProperties;
import ga.lephilo.smartstay.common.WireEnum;
import ga.lephilo.smartstay.forecasting.ForecastService;
import ga.lephilo.smartstay.guests.GuestService;
import ga.lephilo.smartstay.housekeeping.TaskService;
import ga.lephilo.smartstay.pricing.AddOn;
import ga.lephilo.smartstay.pricing.AddOnRepository;
import ga.lephilo.smartstay.pricing.PricingService;
import ga.lephilo.smartstay.pricing.PricingService.Extra;
import ga.lephilo.smartstay.pricing.PricingService.Quote;
import ga.lephilo.smartstay.reservations.AvailabilityService;
import ga.lephilo.smartstay.reservations.AvailabilityService.TypeAvailability;
import ga.lephilo.smartstay.reservations.ReservationDtos.ReservationDto;
import ga.lephilo.smartstay.reservations.ReservationService;
import ga.lephilo.smartstay.reservations.ResStatus;
import ga.lephilo.smartstay.rooms.RoomService;
import ga.lephilo.smartstay.rooms.RoomService.RoomDto;
import ga.lephilo.smartstay.rooms.RoomType;

/**
 * Philo's tools, run as the person in the chat (the caller has put them in the security context), through the
 * same services as the app, so guests only ever see their own bookings. Every input is checked here: the model's
 * arguments are untrusted. Results are small JSON objects for the model; errors are {@link ApiException}s whose
 * message the model reads.
 */
@Component
class AssistantTools {

	/** What a tool gives back: data for the model, maybe a card for the chat, and whether the reception was called. */
	record Outcome(Object result, Map<String, Object> card, boolean escalated) {

		static Outcome of(Object result) {
			return new Outcome(result, null, false);
		}
	}

	private static final Set<ResStatus> ACTIVE = EnumSet.of(ResStatus.PENDING, ResStatus.CONFIRMED, ResStatus.CHECKED_IN);

	private final AssistantService assistant;
	private final AvailabilityService availability;
	private final PricingService pricing;
	private final AddOnRepository addOns;
	private final RoomService rooms;
	private final ReservationService reservations;
	private final GuestService guests;
	private final TaskService tasks;
	private final ForecastService forecast;
	private final PermissionService permissions;
	private final HotelClock clock;
	private final HotelProperties hotel;

	AssistantTools(AssistantService assistant, AvailabilityService availability, PricingService pricing, AddOnRepository addOns,
			RoomService rooms, ReservationService reservations, GuestService guests, TaskService tasks, ForecastService forecast,
			PermissionService permissions, HotelClock clock, HotelProperties hotel) {
		this.assistant = assistant;
		this.availability = availability;
		this.pricing = pricing;
		this.addOns = addOns;
		this.rooms = rooms;
		this.reservations = reservations;
		this.guests = guests;
		this.tasks = tasks;
		this.forecast = forecast;
		this.permissions = permissions;
		this.clock = clock;
		this.hotel = hotel;
	}

	@Transactional
	Outcome run(String name, Map<String, Object> args, Grant g) {
		return switch (name) {
			case "check_availability" -> Outcome.of(checkAvailability(args));
			case "quote" -> Outcome.of(quote(args));
			case "packages_and_add_ons" -> Outcome.of(catalogue());
			case "escalate_to_staff" -> escalate(args, g);
			case "note_unanswered" -> unanswered(args, g);
			case "my_bookings" -> Outcome.of(myBookings(guest(g)));
			case "propose_booking" -> proposeBooking(args, g, guest(g));
			case "propose_cancellation" -> proposeCancellation(args, g, guest(g));
			case "arrivals_departures" -> Outcome.of(arrivals(args, staff(g, Module.RESERVATIONS)));
			case "rooms_status" -> Outcome.of(roomsStatus(staff(g, Module.ROOMS)));
			case "find_reservation" -> Outcome.of(findReservation(args, staff(g, Module.RESERVATIONS)));
			case "find_guest" -> Outcome.of(findGuest(args, staff(g, Module.GUESTS)));
			case "outstanding_balances" -> Outcome.of(balances(staff(g, Module.BILLING)));
			case "housekeeping_tasks" -> Outcome.of(housekeeping(staff(g, Module.HOUSEKEEPING)));
			case "forecast_summary" -> Outcome.of(forecastSummary(args, staff(g, Module.FORECASTING)));
			default -> throw ApiException.notFound("Tool " + name);
		};
	}

	// ── Everyone ─────────────────────────────────────────────────────────────

	private Map<String, Object> checkAvailability(Map<String, Object> a) {
		Stay s = stay(a);
		List<Map<String, Object>> types = new ArrayList<>();
		for (TypeAvailability t : availability.byType(s.in(), s.out())) {
			types.add(map("roomType", t.type(), "free", t.available(), "pricePerNight", t.price(), "capacity", t.capacity(),
					"fitsParty", s.adults() <= t.capacity()));
		}
		return map("checkIn", s.in(), "checkOut", s.out(), "nights", s.nights(), "adults", s.adults(), "types", types,
				"note", "Prices are per room per night before the 10% tax; use quote for a total.");
	}

	private Map<String, Object> quote(Map<String, Object> a) {
		RoomType type = roomType(a);
		Stay s = stay(a);
		TypeAvailability t = availability.forType(type, s.in(), s.out());
		if (s.adults() > t.capacity()) {
			throw ApiException.badRequest("room-too-small", type.wire() + " rooms sleep at most " + t.capacity());
		}
		List<AddOn> extras = addOnList(a);
		Quote q = pricing.quote(t.price(), s.nights(), s.adults(), extras.stream().map(x -> new Extra(x.getPrice(), x.getPer())).toList(), 0);
		return map("roomType", type, "checkIn", s.in(), "checkOut", s.out(), "nights", q.nights(), "adults", s.adults(),
				"free", t.available(), "pricePerNight", t.price(), "roomTotal", q.room(),
				"addOns", extras.stream().map(x -> map("id", x.getId(), "name", x.getEn(), "price", x.getPrice(), "per", x.getPer())).toList(),
				"addOnsTotal", q.extras(), "tax", q.tax(), "total", q.total(), "deposit", deposit(q.total()), "currency", "FCFA");
	}

	private Map<String, Object> catalogue() {
		Map<RoomType, Map<String, Object>> types = new LinkedHashMap<>();
		for (RoomDto r : rooms.list()) {
			@SuppressWarnings("unchecked")
			Map<String, Object> t = types.computeIfAbsent(r.type(), k -> map("roomType", k, "rooms", 0, "pricePerNight", r.price(),
					"capacity", r.capacity(), "amenities", new TreeSet<String>()));
			t.put("rooms", (int) t.get("rooms") + 1);
			t.put("pricePerNight", Math.min((long) t.get("pricePerNight"), r.price()));
			t.put("capacity", Math.max((int) t.get("capacity"), r.capacity()));
			((Set<String>) t.get("amenities")).addAll(r.amenities());
		}
		List<Map<String, Object>> extras = addOns.findAll().stream().filter(AddOn::isActive)
			.map(x -> map("id", x.getId(), "en", x.getEn(), "fr", x.getFr(), "price", x.getPrice(), "per", x.getPer()))
			.toList();
		return map("roomTypes", types.values(), "addOns", extras, "taxRate", pricing.taxRate(), "depositRate", hotel.depositRate(),
				"note", "Packages are described in the hotel facts.");
	}

	private Outcome escalate(Map<String, Object> a, Grant g) {
		if (g.audience() == Audience.STAFF) {
			throw ApiException.badRequest("not-a-guest-chat", "Staff chats can't be handed to the reception");
		}
		assistant.escalate(assistant.conversationForTool(g.conversationId()), text(a, "reason", 300));
		return new Outcome(map("done", true, "note", "The reception was told; a receptionist will join this chat. You stay quiet until then."),
				null, true);
	}

	private Outcome unanswered(Map<String, Object> a, Grant g) {
		assistant.noteUnanswered(g.conversationId(), text(a, "question", 500), g.lang());
		return Outcome.of(map("recorded", true));
	}

	// ── Signed-in guests ─────────────────────────────────────────────────────

	private List<Map<String, Object>> myBookings(SessionUser me) {
		return reservations.list(null, null, null, null).stream()
			.sorted(Comparator.comparing(ReservationDto::checkIn).reversed())
			.limit(20)
			.map(AssistantTools::booking)
			.toList();
	}

	private Outcome proposeBooking(Map<String, Object> a, Grant g, SessionUser me) {
		RoomType type = roomType(a);
		Stay s = stay(a);
		TypeAvailability t = availability.forType(type, s.in(), s.out());
		if (t.available() < 1) {
			throw ApiException.conflict("sold-out", "No " + type.wire() + " room is free for these dates");
		}
		if (s.adults() > t.capacity()) {
			throw ApiException.badRequest("room-too-small", type.wire() + " rooms sleep at most " + t.capacity());
		}
		List<AddOn> extras = addOnList(a);
		Quote q = pricing.quote(t.price(), s.nights(), s.adults(), extras.stream().map(x -> new Extra(x.getPrice(), x.getPer())).toList(), 0);
		String note = a.get("note") instanceof String n ? n.strip() : "";
		if (note.length() > 500) {
			note = note.substring(0, 500);
		}
		UUID id = assistant.propose(g.conversationId(), me.id(), "BOOKING", map("roomType", type.wire(), "checkIn", s.in().toString(),
				"checkOut", s.out().toString(), "adults", s.adults(), "addOns", extras.stream().map(AddOn::getId).toList(), "note", note));
		Map<String, Object> card = map("kind", "booking", "id", id, "roomType", type, "checkIn", s.in(), "checkOut", s.out(),
				"nights", s.nights(), "adults", s.adults(),
				"addOns", extras.stream().map(x -> map("id", x.getId(), "en", x.getEn(), "fr", x.getFr())).toList(),
				"total", q.total(), "deposit", deposit(q.total()), "note", note, "expiresAt", assistant.proposalExpiry());
		return new Outcome(map("proposalId", id, "total", q.total(), "deposit", deposit(q.total()),
				"note", "The guest now sees this summary with a Confirm button. Nothing is booked until they press it."), card, false);
	}

	private Outcome proposeCancellation(Map<String, Object> a, Grant g, SessionUser me) {
		String ref = text(a, "ref", 40).toUpperCase(Locale.ROOT);
		ReservationDto r = reservations.list(null, null, null, null).stream().filter(x -> x.ref().equalsIgnoreCase(ref)).findFirst()
			.orElseThrow(() -> ApiException.notFound("Booking " + ref + " in this guest's bookings"));
		if (r.status() != ResStatus.PENDING && r.status() != ResStatus.CONFIRMED) {
			throw ApiException.conflict("invalid-transition", r.ref() + " is " + r.status().wire() + ": only pending or confirmed bookings can be cancelled");
		}
		if (r.checkIn().isBefore(clock.today())) {
			throw ApiException.conflict("too-late-to-cancel", "This stay has started: the reception can help");
		}
		UUID id = assistant.propose(g.conversationId(), me.id(), "CANCELLATION", map("reservationId", r.id().toString(), "ref", r.ref()));
		Map<String, Object> card = map("kind", "cancellation", "id", id, "ref", r.ref(), "roomType", r.roomType(), "checkIn", r.checkIn(),
				"checkOut", r.checkOut(), "nights", r.nights(), "paid", r.paid(), "expiresAt", assistant.proposalExpiry());
		return new Outcome(map("proposalId", id, "paid", r.paid(),
				"note", "The guest now sees a cancellation summary with a Confirm button. Nothing changes until they press it."
						+ (r.paid() > 0 ? " Money already paid isn't refunded automatically: the reception or finance handles refunds under the cancellation policy." : "")),
				card, false);
	}

	// ── Staff (read only) ────────────────────────────────────────────────────

	private Map<String, Object> arrivals(Map<String, Object> a, SessionUser me) {
		LocalDate day = date(a, "date");
		List<ReservationDto> list = reservations.list(day.minusDays(1), day.plusDays(1), null, null).stream()
			.filter(r -> r.status() != ResStatus.CANCELLED).toList();
		List<Map<String, Object>> in = list.stream().filter(r -> r.checkIn().equals(day)).map(AssistantTools::booking).toList();
		List<Map<String, Object>> out = list.stream().filter(r -> r.checkOut().equals(day)).map(AssistantTools::booking).toList();
		long unassigned = list.stream().filter(r -> r.checkIn().equals(day) && r.roomId() == null).count();
		return map("date", day, "arrivals", in, "departures", out, "arrivalsWithoutRoom", unassigned);
	}

	private List<Map<String, Object>> roomsStatus(SessionUser me) {
		boolean names = permissions.allows(me.role(), Module.RESERVATIONS, Perm.VIEW);
		LocalDate today = clock.today();
		List<ReservationDto> active = names ? reservations.list(today, today.plusDays(60), null, null) : List.of();
		List<Map<String, Object>> out = new ArrayList<>();
		for (RoomDto r : rooms.list()) {
			Map<String, Object> m = map("room", r.number(), "type", r.type(), "floor", r.floor(), "status", r.status());
			if (r.maintenanceNote() != null) {
				m.put("maintenanceNote", r.maintenanceNote());
			}
			if (names) {
				active.stream().filter(x -> r.id().equals(x.roomId()) && x.status() == ResStatus.CHECKED_IN).findFirst()
					.ifPresent(x -> m.put("currentGuest", x.guestName() + " until " + x.checkOut()));
				active.stream().filter(x -> r.id().equals(x.roomId()) && !x.checkIn().isBefore(today)
						&& (x.status() == ResStatus.PENDING || x.status() == ResStatus.CONFIRMED))
					.min(Comparator.comparing(ReservationDto::checkIn))
					.ifPresent(x -> m.put("nextArrival", x.guestName() + " on " + x.checkIn()));
			}
			out.add(m);
		}
		return out;
	}

	private List<Map<String, Object>> findReservation(Map<String, Object> a, SessionUser me) {
		String q = fold(text(a, "query", 80));
		return reservations.list(null, null, null, null).stream()
			.filter(r -> fold(r.ref()).equals(q) || (r.guestName() != null && fold(r.guestName()).contains(q)))
			.sorted(Comparator.comparing(ReservationDto::checkIn).reversed())
			.limit(10)
			.map(r -> {
				Map<String, Object> m = booking(r);
				m.put("guest", r.guestName());
				m.put("channel", r.channel());
				return m;
			})
			.toList();
	}

	private List<Map<String, Object>> findGuest(Map<String, Object> a, SessionUser me) {
		String q = text(a, "name", 80);
		boolean bookings = permissions.allows(me.role(), Module.RESERVATIONS, Perm.VIEW);
		LocalDate today = clock.today();
		return guests.search(q, null, null, null).stream().limit(5).map(g -> {
			// no phone, email, address or ID number: the assistant doesn't need them
			Map<String, Object> m = map("name", g.name(), "nationality", g.nationality(), "vip", g.vip(), "stays", g.stays(),
					"loyaltyPoints", g.loyalty(), "preferences", g.preferences(), "notes", g.notes(), "blacklisted", g.blacklisted() != null);
			if (bookings) {
				m.put("upcoming", reservations.list(today, null, null, g.id()).stream()
					.filter(r -> r.status() != ResStatus.CANCELLED && r.status() != ResStatus.CHECKED_OUT)
					.map(AssistantTools::booking).toList());
			}
			return m;
		}).toList();
	}

	private Map<String, Object> balances(SessionUser me) {
		List<ReservationDto> due = reservations.list(null, null, null, null).stream()
			.filter(r -> ACTIVE.contains(r.status()) && r.balance() > 0)
			.sorted(Comparator.comparing(ReservationDto::checkIn))
			.toList();
		return map("count", due.size(), "totalDue", due.stream().mapToLong(ReservationDto::balance).sum(),
				"bookings", due.stream().limit(25).map(r -> {
					Map<String, Object> m = booking(r);
					m.put("guest", r.guestName());
					return m;
				}).toList());
	}

	private List<Map<String, Object>> housekeeping(SessionUser me) {
		return tasks.open().stream().map(t -> map("room", t.roomNumber(), "type", t.roomType(), "stage", t.stage(),
				"assignee", t.assignee() == null ? "nobody" : t.assignee(), "priority", t.priority())).toList();
	}

	private Map<String, Object> forecastSummary(Map<String, Object> a, SessionUser me) {
		int n = Math.max(1, Math.min(30, number(a, "days")));
		ForecastService.View v = forecast.view(n);
		if (v.days() == null || v.days().isEmpty()) {
			return map("available", false, "note", "No forecast yet: the forecasting service hasn't run.");
		}
		return map("asOf", v.asOf(), "stale", v.stale(), "accuracyPercent", v.accuracy(),
				"nights", v.days().stream().limit(n).map(d -> map("date", d.date(), "occupancyPercent", Math.round(d.total().occupancy()),
						"expectedRooms", Math.round(d.total().expected()), "roomsOnBooks", d.total().onBooks(), "capacity", d.total().capacity(),
						"holiday", d.holiday() == null ? null : d.holiday().en(), "eventPoints", d.eventPoints())).toList(),
				"priceSuggestions", v.recommendations().stream().limit(10).map(r -> map("date", r.date(), "roomType", r.roomType(),
						"changePercent", r.change(), "decision", r.decision())).toList());
	}

	// ── Inputs ───────────────────────────────────────────────────────────────

	private record Stay(LocalDate in, LocalDate out, int adults) {

		int nights() {
			return (int) ChronoUnit.DAYS.between(in, out);
		}
	}

	private Stay stay(Map<String, Object> a) {
		LocalDate in = date(a, "checkIn");
		LocalDate out = date(a, "checkOut");
		AvailabilityService.checkRange(in, out);
		if (in.isBefore(clock.today())) {
			throw ApiException.badRequest("date-in-past", "The arrival date is in the past (today is " + clock.today() + ")");
		}
		int adults = number(a, "adults");
		if (adults < 1 || adults > 10) {
			throw ApiException.badRequest("invalid-adults", "Between 1 and 10 adults");
		}
		return new Stay(in, out, adults);
	}

	private static RoomType roomType(Map<String, Object> a) {
		return WireEnum.parse(RoomType.class, String.valueOf(a.get("roomType")));
	}

	private List<AddOn> addOnList(Map<String, Object> a) {
		Object raw = a.get("addOns");
		if (raw == null) {
			return List.of();
		}
		if (!(raw instanceof List<?> ids) || ids.size() > 10) {
			throw ApiException.badRequest("invalid-add-ons", "addOns is a list of add-on ids");
		}
		return ids.stream().map(String::valueOf).distinct()
			.map(id -> addOns.findById(id).filter(AddOn::isActive)
				.orElseThrow(() -> ApiException.badRequest("unknown-add-on", "Unknown add-on: " + id + " (see packages_and_add_ons)")))
			.toList();
	}

	private static LocalDate date(Map<String, Object> a, String key) {
		try {
			return LocalDate.parse(String.valueOf(a.get(key)));
		}
		catch (DateTimeParseException ex) {
			throw ApiException.badRequest("invalid-date", key + " must be a date like 2026-12-24");
		}
	}

	private static int number(Map<String, Object> a, String key) {
		if (a.get(key) instanceof Number n && n.doubleValue() == Math.rint(n.doubleValue())) {
			return n.intValue();
		}
		throw ApiException.badRequest("invalid-number", key + " must be a whole number");
	}

	private static String text(Map<String, Object> a, String key, int max) {
		if (!(a.get(key) instanceof String s) || s.isBlank()) {
			throw ApiException.badRequest("invalid-text", key + " is required");
		}
		String t = s.strip();
		return t.length() > max ? t.substring(0, max) : t;
	}

	private SessionUser guest(Grant g) {
		if (g.audience() != Audience.GUEST || g.user() == null) {
			throw new ApiException(HttpStatus.FORBIDDEN, "forbidden", "Only a signed-in guest can do this");
		}
		return g.user();
	}

	private SessionUser staff(Grant g, Module module) {
		SessionUser me = g.user();
		if (g.audience() != Audience.STAFF || me == null || !me.role().isStaff() || !permissions.allows(me.role(), module, Perm.VIEW)) {
			throw new ApiException(HttpStatus.FORBIDDEN, "forbidden", "This role can't see " + module.wire());
		}
		return me;
	}

	private long deposit(long total) {
		return BigDecimal.valueOf(total).multiply(hotel.depositRate()).setScale(0, RoundingMode.HALF_UP).longValue();
	}

	private static Map<String, Object> booking(ReservationDto r) {
		return map("ref", r.ref(), "roomType", r.roomType(), "room", r.roomNumber() == null ? "not assigned" : r.roomNumber(),
				"checkIn", r.checkIn(), "checkOut", r.checkOut(), "nights", r.nights(), "adults", r.adults(), "status", r.status(),
				"addOns", r.addOns(), "total", r.total(), "paid", r.paid(), "balance", r.balance());
	}

	private static String fold(String s) {
		return Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT).strip();
	}

	/** An ordered, mutable map (values may be null), for readable JSON. */
	private static Map<String, Object> map(Object... kv) {
		Map<String, Object> m = new LinkedHashMap<>();
		for (int i = 0; i < kv.length; i += 2) {
			m.put((String) kv[i], kv[i + 1]);
		}
		return m;
	}
}
