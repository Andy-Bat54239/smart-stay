package ga.lephilo.smartstay.reservations;

import ga.lephilo.smartstay.notifications.NoticeService;
import ga.lephilo.smartstay.notifications.NoticeKind;
import ga.lephilo.smartstay.events.Topic;
import ga.lephilo.smartstay.events.Live;
import ga.lephilo.smartstay.access.Role;
import java.util.EnumSet;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ga.lephilo.smartstay.activity.ActivityKind;
import ga.lephilo.smartstay.activity.ActivityService;
import ga.lephilo.smartstay.audit.AuditCat;
import ga.lephilo.smartstay.audit.AuditService;
import ga.lephilo.smartstay.audit.AuditService.Text;
import ga.lephilo.smartstay.auth.CurrentUser;
import ga.lephilo.smartstay.billing.FolioBalance;
import ga.lephilo.smartstay.billing.FolioFilter;
import ga.lephilo.smartstay.billing.FolioService;
import ga.lephilo.smartstay.common.Csv;
import ga.lephilo.smartstay.common.PageOf;
import ga.lephilo.smartstay.audit.Risk;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import ga.lephilo.smartstay.common.Money;
import ga.lephilo.smartstay.automations.AutomationService;
import ga.lephilo.smartstay.messaging.GuestNotifier;
import ga.lephilo.smartstay.auth.SessionUser;
import ga.lephilo.smartstay.common.ApiException;
import ga.lephilo.smartstay.common.HotelClock;
import ga.lephilo.smartstay.guests.Guest;
import ga.lephilo.smartstay.guests.GuestRepository;
import ga.lephilo.smartstay.pricing.AddOn;
import ga.lephilo.smartstay.pricing.AddOnRepository;
import ga.lephilo.smartstay.pricing.Taxes;
import ga.lephilo.smartstay.loyalty.LoyaltyService;
import ga.lephilo.smartstay.reservations.ReservationDtos.NewReservation;
import ga.lephilo.smartstay.reservations.ReservationDtos.ReservationDto;
import ga.lephilo.smartstay.rooms.Room;
import ga.lephilo.smartstay.rooms.RoomRepository;
import ga.lephilo.smartstay.rooms.RoomStatus;
import ga.lephilo.smartstay.rooms.RoomStatusChanged;

/**
 * Bookings: creation, room assignment and the status flow
 * pending → confirmed → checked-in → checked-out (cancel from pending or confirmed), with the same
 * room side effects as {@code core()} in frontend/src/data/store.tsx.
 *
 * <p>Guests only ever see and change their own reservations, and can only cancel them.
 */
@Service
public class ReservationService {

	private static final Map<ResStatus, Set<ResStatus>> NEXT = Map.of(
			ResStatus.PENDING, Set.of(ResStatus.CONFIRMED, ResStatus.CHECKED_IN, ResStatus.CANCELLED),
			ResStatus.CONFIRMED, Set.of(ResStatus.CHECKED_IN, ResStatus.CANCELLED),
			ResStatus.CHECKED_IN, Set.of(ResStatus.CHECKED_OUT),
			ResStatus.CHECKED_OUT, Set.of(),
			ResStatus.CANCELLED, Set.of());

	private final ReservationRepository reservations;
	private final RoomRepository rooms;
	private final GuestRepository guests;
	private final AddOnRepository addOns;
	private final AvailabilityService availability;
	private final ActivityService activity;
	private final AuditService audit;
	private final HotelClock clock;
	private final ReservationAccess access;
	private final FolioService folios;
	private final AutomationService automations;
	private final Live live;
	private final NoticeService notices;
	private final ApplicationEventPublisher events;

	private final Taxes taxes;
	private final LoyaltyService loyalty;

	public ReservationService(ReservationRepository reservations, RoomRepository rooms, GuestRepository guests, AddOnRepository addOns,
			AvailabilityService availability, ActivityService activity, AuditService audit, HotelClock clock,
			ReservationAccess access, FolioService folios, AutomationService automations, Live live, NoticeService notices,
			ApplicationEventPublisher events, Taxes taxes, LoyaltyService loyalty) {
		this.loyalty = loyalty;
		this.taxes = taxes;
		this.events = events;
		this.live = live;
		this.notices = notices;
		this.access = access;
		this.automations = automations;
		this.folios = folios;
		this.reservations = reservations;
		this.rooms = rooms;
		this.guests = guests;
		this.addOns = addOns;
		this.availability = availability;
		this.activity = activity;
		this.audit = audit;
		this.clock = clock;
	}

	// ── Reading ──────────────────────────────────────────────────────────────

	/** How far back finished stays stay in the frontend's working set. */
	public static final int WINDOW_DAYS = 90;

	/**
	 * The working set the frontend keeps in its store: stays that ended in the last {@value #WINDOW_DAYS} days or
	 * later, every booking still pending, confirmed or in house, and older stays that still owe money.
	 */
	public static Specification<Reservation> current(LocalDate today) {
		return (r, q, cb) -> {
			Subquery<UUID> owing = q.subquery(UUID.class);
			Root<FolioBalance> f = owing.from(FolioBalance.class);
			owing.select(f.get("reservationId")).where(cb.greaterThan(f.get("balance"), 0L));
			return cb.or(
					cb.greaterThanOrEqualTo(r.get("checkOut"), today.minusDays(WINDOW_DAYS)),
					r.get("status").in(ResStatus.LIVE),
					cb.and(cb.notEqual(r.get("status"), ResStatus.CANCELLED), r.get("id").in(owing)));
		};
	}

	/** Ids of the working set (billing loads the charges and payments of these bookings only). */
	@Transactional(readOnly = true)
	public List<UUID> currentIds() {
		return reservations.findAll(current(clock.today())).stream().map(Reservation::getId).toList();
	}

	/** Reservations overlapping [from, to) (any dates if absent), optionally by status and guest. */
	@Transactional(readOnly = true)
	public List<ReservationDto> list(LocalDate from, LocalDate to, ResStatus status, UUID guestId) {
		return list(from, to, status, guestId, false);
	}

	/** As {@link #list(LocalDate, LocalDate, ResStatus, UUID)}; {@code current} keeps only the working set. */
	@Transactional(readOnly = true)
	public List<ReservationDto> list(LocalDate from, LocalDate to, ResStatus status, UUID guestId, boolean current) {
		Specification<Reservation> spec = filter(from, to, guestId, null);
		if (status != null) {
			spec = spec.and(hasStatus(status));
		}
		if (current) {
			spec = spec.and(current(clock.today()));
		}
		return toDtos(reservations.findAll(spec, Sort.by("checkIn", "ref")));
	}

	/** A page of reservations, with how many match in each status (the filter chips). */
	public record ReservationPage(List<ReservationDto> items, long total, int page, int size, Map<String, Long> counts) {
	}

	/**
	 * One page of the booking history. {@code q} matches the ref, the guest's name and the room number;
	 * {@code sort} is {@code checkIn} (oldest first) or {@code -checkIn} (newest first, the default).
	 */
	@Transactional(readOnly = true)
	public ReservationPage page(String q, ResStatus status, LocalDate from, LocalDate to, UUID guestId, String sort, int page, int size) {
		Specification<Reservation> base = filter(from, to, guestId, q);
		Sort order = "checkIn".equals(sort) ? Sort.by("checkIn", "ref") : Sort.by(Sort.Direction.DESC, "checkIn", "ref");
		Page<Reservation> result = reservations.findAll(status == null ? base : base.and(hasStatus(status)), PageOf.request(page, size, order));
		Map<String, Long> counts = new LinkedHashMap<>();
		for (ResStatus s : ResStatus.values()) {
			counts.put(s.wire(), reservations.count(base.and(hasStatus(s))));
		}
		return new ReservationPage(toDtos(result.getContent()), result.getTotalElements(), result.getNumber(), result.getSize(), counts);
	}

	/** One page of the billing page's folio list: bookings not cancelled, the largest balance first, then the newest. */
	@Transactional(readOnly = true)
	public PageOf<ReservationDto> folioPage(String q, FolioFilter folios, int page, int size) {
		Specification<Reservation> spec = filter(null, null, null, q).and((r, query, cb) -> {
			Subquery<Long> balance = query.subquery(Long.class);
			Root<FolioBalance> f = balance.from(FolioBalance.class);
			balance.select(f.get("balance")).where(cb.equal(f.get("reservationId"), r.get("id")));
			if (query.getResultType() == Reservation.class) { // not the count query
				query.orderBy(cb.desc(balance), cb.desc(r.get("checkIn")), cb.desc(r.get("ref")));
			}
			Predicate kept = cb.notEqual(r.get("status"), ResStatus.CANCELLED);
			return switch (folios) {
				case OPEN -> cb.and(kept, cb.notEqual(r.get("status"), ResStatus.CHECKED_OUT));
				case DUE -> cb.and(kept, cb.greaterThan(balance, 0L));
				case PAID -> cb.and(kept, cb.lessThanOrEqualTo(balance, 0L));
				case ALL -> kept;
			};
		});
		Page<Reservation> result = reservations.findAll(spec, PageOf.request(page, size, Sort.unsorted()));
		return PageOf.of(result, toDtos(result.getContent()));
	}

	/** Every reservation matching the history filters, as CSV (newest first); the export is audited. */
	@Transactional
	public byte[] exportCsv(String q, ResStatus status, LocalDate from, LocalDate to) {
		Specification<Reservation> spec = filter(from, to, null, q);
		if (status != null) {
			spec = spec.and(hasStatus(status));
		}
		List<ReservationDto> rows = toDtos(reservations.findAll(spec, Sort.by(Sort.Direction.DESC, "checkIn", "ref")));
		Csv csv = new Csv().header("ref", "guest", "room", "type", "check_in", "check_out", "nights", "total_fcfa", "paid_fcfa", "status", "channel");
		for (ReservationDto r : rows) {
			csv.row(r.ref(), r.guestName(), r.roomNumber(), r.roomType(), r.checkIn(), r.checkOut(), r.nights(), r.total(), r.paid(),
					r.status().wire(), r.channel().wire());
		}
		audit.record(AuditCat.GUEST_DATA, "reservation.export", null,
				new Text("Exported reservations (CSV, " + rows.size() + ")", "Réservations exportées (CSV, " + rows.size() + ")"), Risk.MEDIUM);
		return csv.bytes();
	}

	/** Dates, guest and search filters; a guest only ever gets their own bookings. */
	private Specification<Reservation> filter(LocalDate from, LocalDate to, UUID guestId, String text) {
		SessionUser me = CurrentUser.require();
		UUID onlyGuest = me.role().isStaff() ? guestId : me.guestId();
		Specification<Reservation> spec = (r, q, cb) -> cb.conjunction();
		if (from != null) {
			spec = spec.and((r, q, cb) -> cb.greaterThan(r.get("checkOut"), from));
		}
		if (to != null) {
			spec = spec.and((r, q, cb) -> cb.lessThan(r.get("checkIn"), to));
		}
		if (onlyGuest != null) {
			spec = spec.and((r, q, cb) -> cb.equal(r.get("guestId"), onlyGuest));
		}
		if (text != null && !text.isBlank()) {
			String like = "%" + text.trim().toLowerCase() + "%";
			spec = spec.and((r, q, cb) -> {
				Subquery<UUID> named = q.subquery(UUID.class);
				Root<Guest> g = named.from(Guest.class);
				named.select(g.get("id")).where(cb.like(cb.lower(g.get("name")), like));
				Subquery<UUID> numbered = q.subquery(UUID.class);
				Root<Room> room = numbered.from(Room.class);
				numbered.select(room.get("id")).where(cb.like(cb.lower(room.get("number")), like));
				return cb.or(cb.like(cb.lower(r.get("ref")), like), r.get("guestId").in(named), r.get("roomId").in(numbered));
			});
		}
		return spec;
	}

	private static Specification<Reservation> hasStatus(ResStatus status) {
		return (r, q, cb) -> cb.equal(r.get("status"), status);
	}

	@Transactional(readOnly = true)
	public ReservationDto get(UUID id) {
		return toDto(visible(id));
	}

	// ── Creating ─────────────────────────────────────────────────────────────

	@Transactional
	public ReservationDto create(NewReservation n) {
		SessionUser me = CurrentUser.require();
		boolean staff = me.role().isStaff();
		LocalDate today = clock.today();
		AvailabilityService.checkRange(n.checkIn(), n.checkOut());
		if (n.checkIn().isBefore(today)) {
			throw ApiException.badRequest("date-in-past", "The arrival date is in the past");
		}

		Guest guest = staff ? bookingGuest(n) : guests.findById(me.guestId()).orElseThrow();
		if (guest.getBlacklistReason() != null) {
			throw ApiException.conflict("guest-blacklisted", guest.getName() + " is on the blacklist");
		}

		Room room = staff && n.roomId() != null ? rooms.findById(n.roomId()).orElseThrow(() -> ApiException.notFound("Room")) : null;
		long rate;
		if (room != null) {
			checkRoomFits(room, n.adults());
			if (!availability.isRoomFree(room.getId(), n.checkIn(), n.checkOut(), null)) {
				throw roomUnavailable(room);
			}
			rate = room.getPrice();
		}
		else {
			var type = availability.forType(n.roomType(), n.checkIn(), n.checkOut());
			if (type.available() < 1) {
				throw ApiException.conflict("sold-out", "No " + n.roomType().wire() + " room is free for these dates");
			}
			if (n.adults() > type.capacity()) {
				throw ApiException.badRequest("room-too-small", n.roomType().wire() + " rooms sleep at most " + type.capacity());
			}
			rate = type.price();
		}

		BookingChannel channel = !staff ? BookingChannel.DIRECT : n.channel() == null ? BookingChannel.WALK_IN : n.channel();
		Reservation r = new Reservation("LP-" + reservations.nextRef(), guest.getId(), room == null ? n.roomType() : room.getType(),
				n.checkIn(), n.checkOut(), n.adults(), channel, rate, blank(n.note()));
		r.setTaxRates(taxes.current());
		for (String id : n.addOns() == null ? List.<String>of() : n.addOns().stream().distinct().toList()) {
			AddOn a = addOns.findById(id).filter(AddOn::isActive)
					.orElseThrow(() -> ApiException.badRequest("unknown-add-on", "Unknown add-on: " + id));
			r.getAddOns().add(new BookedAddOn(a.getId(), a.getPrice(), a.getPer()));
		}
		if (room != null) {
			r.setRoomId(room.getId());
			r.setStatus(ResStatus.CONFIRMED);
			if (n.checkIn().equals(today) && room.getStatus() == RoomStatus.AVAILABLE) {
				room.setStatus(RoomStatus.RESERVED);
			}
		}
		r = reservations.saveAndFlush(r);

		ReservationDto dto = toDto(r);
		automations.bookingCreated(r, Map.of(
				"room", room != null ? r.getRoomType().wire() + " " + room.getNumber() : r.getRoomType().wire(),
				"checkIn", GuestNotifier.date(r.getCheckIn()), "checkOut", GuestNotifier.date(r.getCheckOut()),
				"nights", Integer.toString(r.nights()), "total", Money.fcfa(dto.total())));
		activity.log(ActivityKind.BOOKING, "New booking " + r.getRef() + " for " + guest.getName(),
				"Nouvelle réservation " + r.getRef() + " pour " + guest.getName());
		audit.record(AuditCat.RESERVATION, "reservation.create", r.getRef(),
				new Text("Created booking " + r.getRef() + " (" + guest.getName() + ", " + r.nights() + " night(s))",
						"Réservation " + r.getRef() + " créée (" + guest.getName() + ", " + r.nights() + " nuit(s))"), null);
		if (!staff) {
			notices.post(NoticeKind.BOOKING, NoticeService.FRONT_DESK,
					"New web booking " + r.getRef() + " · " + guest.getName() + " · " + r.getRoomType().wire() + ", " + r.nights() + " night(s) from " + r.getCheckIn(),
					"Nouvelle réservation web " + r.getRef() + " · " + guest.getName() + " · " + r.getRoomType().wire() + ", " + r.nights() + " nuit(s) dès le " + r.getCheckIn());
		}
		live.changed(Topic.RESERVATIONS, Topic.ROOMS);
		return dto;
	}

	private Guest bookingGuest(NewReservation n) {
		if (n.guestId() != null) {
			return guests.findById(n.guestId()).orElseThrow(() -> ApiException.notFound("Guest"));
		}
		if (n.guest() == null) {
			throw ApiException.badRequest("guest-required", "Choose a guest or enter the new guest's name");
		}
		Guest g = guests.save(new Guest(n.guest().name().trim(), blank(n.guest().email()), blank(n.guest().phone()), n.guest().nationality()));
		audit.record(AuditCat.GUEST_DATA, "guest.create", g.getId().toString(),
				new Text("Registered guest " + g.getName() + " with a booking", "Client " + g.getName() + " enregistré avec une réservation"), null);
		return g;
	}

	// ── Room assignment ──────────────────────────────────────────────────────

	@Transactional
	public ReservationDto assign(UUID id, UUID roomId) {
		Reservation r = find(id);
		Room room = rooms.findById(roomId).orElseThrow(() -> ApiException.notFound("Room"));
		if (room.getId().equals(r.getRoomId())) {
			return toDto(r);
		}
		if (r.getStatus() == ResStatus.CHECKED_OUT || r.getStatus() == ResStatus.CANCELLED) {
			throw ApiException.conflict("reservation-closed", r.getRef() + " is " + r.getStatus().wire());
		}
		if (!room.isBookable()) {
			throw ApiException.conflict("room-in-maintenance", "Room " + room.getNumber() + " is in maintenance");
		}
		checkRoomFits(room, r.getAdults());
		if (!availability.isRoomFree(room.getId(), r.getCheckIn(), r.getCheckOut(), r.getId())) {
			throw roomUnavailable(room);
		}

		Room old = r.getRoomId() == null ? null : rooms.findById(r.getRoomId()).orElse(null);
		LocalDate today = clock.today();
		if (r.getStatus() == ResStatus.CHECKED_IN) { // moving an in-house guest
			if (room.getStatus() != RoomStatus.AVAILABLE) {
				throw ApiException.conflict("room-not-ready", "Room " + room.getNumber() + " is not ready (" + room.getStatus().wire() + ")");
			}
			room.setStatus(RoomStatus.OCCUPIED);
			if (old != null) {
				RoomStatus was = old.getStatus();
				old.setStatus(RoomStatus.DIRTY);
				events.publishEvent(new RoomStatusChanged(old.getId(), was, RoomStatus.DIRTY));
			}
		}
		else if (r.coversNight(today)) {
			if (old != null && old.getStatus() == RoomStatus.RESERVED) {
				old.setStatus(RoomStatus.AVAILABLE);
			}
			if (room.getStatus() == RoomStatus.AVAILABLE) {
				room.setStatus(RoomStatus.RESERVED);
			}
		}
		r.setRoomId(room.getId());
		r.setRoomType(room.getType());
		r.setNightlyRate(room.getPrice());
		if (r.getStatus() == ResStatus.PENDING) {
			r.setStatus(ResStatus.CONFIRMED);
		}
		reservations.flush();

		String name = guestName(r);
		String en = old == null ? name + " assigned to room " + room.getNumber() : "Moved " + name + " from " + old.getNumber() + " to " + room.getNumber();
		String fr = old == null ? name + " assigné(e) à la chambre " + room.getNumber() : name + " déplacé(e) de la " + old.getNumber() + " à la " + room.getNumber();
		activity.log(ActivityKind.ROOM, en, fr);
		audit.record(AuditCat.RESERVATION, "reservation.assign", r.getRef(), new Text(r.getRef() + ": " + en, r.getRef() + " : " + fr), null);
		live.changed(Topic.RESERVATIONS, Topic.ROOMS);
		return toDto(r);
	}

	// ── Status flow ──────────────────────────────────────────────────────────

	@Transactional
	public ReservationDto changeStatus(UUID id, ResStatus next) {
		SessionUser me = CurrentUser.require();
		Reservation r = me.role().isStaff() ? find(id) : visible(id);
		ResStatus from = r.getStatus();
		if (from == next) {
			return toDto(r);
		}
		if (!me.role().isStaff()) {
			if (next != ResStatus.CANCELLED) {
				throw new ApiException(HttpStatus.FORBIDDEN, "forbidden", "Guests can only cancel their bookings");
			}
			if (r.getCheckIn().isBefore(clock.today())) {
				throw ApiException.conflict("too-late-to-cancel", "This stay has started: contact the front desk");
			}
		}
		if (!NEXT.get(from).contains(next)) {
			throw ApiException.conflict("invalid-transition", r.getRef() + " can't go from " + from.wire() + " to " + next.wire());
		}

		Room room = r.getRoomId() == null ? null : rooms.findById(r.getRoomId()).orElse(null);
		String name = guestName(r);
		LocalDate today = clock.today();
		switch (next) {
			case CONFIRMED -> activity.log(ActivityKind.BOOKING, "Booking " + r.getRef() + " confirmed", "Réservation " + r.getRef() + " confirmée");
			case CHECKED_IN -> {
				if (room == null) {
					throw ApiException.conflict("assign-room-first", "Assign a room to " + r.getRef() + " before check-in");
				}
				if (!r.coversNight(today)) {
					throw ApiException.conflict("not-arrival-day", r.getRef() + " arrives on " + r.getCheckIn());
				}
				if (room.getStatus() != RoomStatus.AVAILABLE && room.getStatus() != RoomStatus.RESERVED) {
					throw ApiException.conflict("room-not-ready", "Room " + room.getNumber() + " is not ready (" + room.getStatus().wire() + ")");
				}
				room.setStatus(RoomStatus.OCCUPIED);
				activity.log(ActivityKind.CHECKIN, name + " checked in", name + " est arrivé(e)");
				notices.post(NoticeKind.CHECKIN, EnumSet.of(Role.MANAGER),
						name + " checked in · room " + room.getNumber() + " (" + r.getRef() + ")",
						name + " est arrivé(e) · chambre " + room.getNumber() + " (" + r.getRef() + ")");
			}
			case CHECKED_OUT -> {
				if (room != null) {
					RoomStatus was = room.getStatus();
					room.setStatus(RoomStatus.DIRTY);
					events.publishEvent(new RoomStatusChanged(room.getId(), was, RoomStatus.DIRTY));
					notices.post(NoticeKind.HOUSEKEEPING, NoticeService.HOUSEKEEPING,
							"Room " + room.getNumber() + " to clean: " + name + " checked out",
							"Chambre " + room.getNumber() + " à nettoyer : " + name + " est parti(e)");
				}
				Reservation stay = r;
				guests.findById(r.getGuestId()).ifPresent(g -> {
					g.setStays(g.getStays() + 1);
					loyalty.earnStay(g, stay.getId(), folios.summary(stay).subtotal());
				});
				activity.log(ActivityKind.CHECKOUT, name + " checked out", name + " est parti(e)");
			}
			case CANCELLED -> {
				if (room != null && room.getStatus() == RoomStatus.RESERVED && r.coversNight(today)) {
					room.setStatus(RoomStatus.AVAILABLE);
				}
				activity.log(ActivityKind.BOOKING, "Booking " + r.getRef() + " cancelled", "Réservation " + r.getRef() + " annulée");
				if (!me.role().isStaff()) {
					notices.post(NoticeKind.BOOKING, NoticeService.FRONT_DESK,
							name + " cancelled booking " + r.getRef() + " (" + r.getCheckIn() + ")",
							name + " a annulé la réservation " + r.getRef() + " (" + r.getCheckIn() + ")");
				}
			}
			default -> { }
		}
		r.setStatus(next);
		audit.record(AuditCat.RESERVATION, "reservation.status", r.getRef(),
				new Text(r.getRef() + " (" + name + ") → " + next.wire(), r.getRef() + " (" + name + ") → " + next.wire()), null);
		live.changed(Topic.RESERVATIONS, Topic.ROOMS);
		return toDto(r);
	}

	// ── Helpers ──────────────────────────────────────────────────────────────

	private Reservation find(UUID id) {
		return access.find(id);
	}

	private Reservation visible(UUID id) {
		return access.visible(id);
	}

	private static void checkRoomFits(Room room, int adults) {
		if (adults > room.getCapacity()) {
			throw ApiException.badRequest("room-too-small", "Room " + room.getNumber() + " sleeps at most " + room.getCapacity());
		}
	}

	private static ApiException roomUnavailable(Room room) {
		return ApiException.conflict("room-unavailable", "Room " + room.getNumber() + " is already booked on some of these nights");
	}

	private String guestName(Reservation r) {
		return guests.findById(r.getGuestId()).map(Guest::getName).orElse("—");
	}

	private ReservationDto toDto(Reservation r) {
		return toDtos(List.of(r)).getFirst();
	}

	private List<ReservationDto> toDtos(List<Reservation> list) {
		Map<UUID, String> names = guests.findAllById(list.stream().map(Reservation::getGuestId).collect(Collectors.toSet())).stream()
				.collect(Collectors.toMap(Guest::getId, Guest::getName));
		Map<UUID, String> numbers = rooms.findAllById(list.stream().map(Reservation::getRoomId).filter(java.util.Objects::nonNull).collect(Collectors.toSet()))
				.stream().collect(Collectors.toMap(Room::getId, Room::getNumber));
		Map<UUID, FolioService.Summary> money = folios.summaries(list);
		List<ReservationDto> out = new ArrayList<>(list.size());
		for (Reservation r : list) {
			FolioService.Summary f = money.get(r.getId());
			out.add(new ReservationDto(r.getId(), r.getRef(), r.getGuestId(), names.get(r.getGuestId()), r.getRoomId(),
					r.getRoomId() == null ? null : numbers.get(r.getRoomId()), r.getRoomType(), r.getCheckIn(), r.getCheckOut(),
					r.nights(), r.getAdults(), r.getStatus(), r.getChannel(),
					r.getAddOns().stream().map(BookedAddOn::getAddOnId).toList(), r.getNightlyRate(), f.total(), f.paid(), f.balance(), r.getNote(), r.getCreatedAt(),
					r.getTaxRates().vatBp() / 10000.0, r.getTaxRates().serviceBp() / 10000.0));
		}
		return out;
	}

	private static String blank(String s) {
		return s == null || s.isBlank() ? null : s.trim();
	}

}
