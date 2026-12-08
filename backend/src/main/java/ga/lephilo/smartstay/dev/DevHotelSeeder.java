package ga.lephilo.smartstay.dev;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import ga.lephilo.smartstay.activity.ActivityEvent;
import ga.lephilo.smartstay.activity.ActivityEventRepository;
import ga.lephilo.smartstay.activity.ActivityKind;
import ga.lephilo.smartstay.common.HotelClock;
import ga.lephilo.smartstay.guests.Guest;
import ga.lephilo.smartstay.guests.GuestRepository;
import ga.lephilo.smartstay.pricing.AddOnRepository;
import ga.lephilo.smartstay.reservations.BookedAddOn;
import ga.lephilo.smartstay.reservations.BookingChannel;
import ga.lephilo.smartstay.reservations.ResStatus;
import ga.lephilo.smartstay.reservations.Reservation;
import ga.lephilo.smartstay.reservations.ReservationRepository;
import ga.lephilo.smartstay.rooms.Room;
import ga.lephilo.smartstay.rooms.RoomRepository;
import ga.lephilo.smartstay.rooms.RoomStatus;
import ga.lephilo.smartstay.rooms.RoomType;

/**
 * The frontend's demo hotel ({@code seedRooms}, {@code seedGuests}, {@code seedReservations} in
 * frontend/src/data/seed.ts) for the {@code dev} profile. Booking dates are relative to today, so the
 * demo always looks live. Runs once, when there are no rooms; after {@link DevDataSeeder}.
 */
@Component
@Profile("dev")
@Order(2)
public class DevHotelSeeder implements ApplicationRunner {

	private static final Logger log = LoggerFactory.getLogger(DevHotelSeeder.class);

	private static final List<String> BASE = List.of("WiFi", "A/C", "TV", "Hot water");
	private static final List<String> DUO = concat(BASE, List.of("Mini bar", "Room service"));
	private static final List<String> VIP = concat(DUO, List.of("Balcony", "Kitchenette", "Sea view"));

	private final RoomRepository rooms;
	private final GuestRepository guests;
	private final ReservationRepository reservations;
	private final AddOnRepository addOns;
	private final ActivityEventRepository activity;
	private final HotelClock clock;

	public DevHotelSeeder(RoomRepository rooms, GuestRepository guests, ReservationRepository reservations, AddOnRepository addOns,
			ActivityEventRepository activity, HotelClock clock) {
		this.rooms = rooms;
		this.guests = guests;
		this.reservations = reservations;
		this.addOns = addOns;
		this.activity = activity;
		this.clock = clock;
	}

	@Override
	@Transactional
	public void run(ApplicationArguments args) {
		if (rooms.count() > 0) {
			return;
		}
		Map<String, Room> r = new HashMap<>();
		room(r, "101", RoomType.SOLO, 1, 49995, 1, RoomStatus.AVAILABLE, BASE, "Garden", "Jardin");
		room(r, "102", RoomType.SOLO, 1, 49995, 1, RoomStatus.DIRTY, BASE, "Garden", "Jardin");
		room(r, "103", RoomType.DUO, 1, 69995, 2, RoomStatus.MAINTENANCE, DUO, "Courtyard", "Cour");
		room(r, "201", RoomType.DUO, 2, 69995, 2, RoomStatus.OCCUPIED, DUO, "Garden", "Jardin");
		room(r, "202", RoomType.DUO, 2, 69995, 2, RoomStatus.AVAILABLE, DUO, "Garden", "Jardin");
		room(r, "203", RoomType.DUO, 2, 69995, 2, RoomStatus.RESERVED, DUO, "Courtyard", "Cour");
		room(r, "204", RoomType.STANDARD, 2, 99990, 3, RoomStatus.AVAILABLE, concat(DUO, List.of("Balcony", "Kitchenette")), "Estuary", "Estuaire");
		room(r, "205", RoomType.DUO, 2, 69995, 2, RoomStatus.OCCUPIED, DUO, "Garden", "Jardin");
		room(r, "301", RoomType.VIP, 3, 79995, 2, RoomStatus.OCCUPIED, VIP, "Sea", "Mer");
		room(r, "302", RoomType.VIP, 3, 79995, 2, RoomStatus.AVAILABLE, VIP, "Sea", "Mer");
		room(r, "401", RoomType.VIP, 4, 79995, 2, RoomStatus.AVAILABLE, concat(VIP, List.of("Jacuzzi")), "Panoramic", "Panoramique");
		room(r, "402", RoomType.VIP, 4, 79995, 2, RoomStatus.RESERVED, concat(VIP, List.of("Jacuzzi")), "Panoramic", "Panoramique");

		Map<String, Guest> g = new HashMap<>();
		guest(g, "G001", "Jean Amvam", "jean.amvam@email.com", "+241 07 12 34 56", "Gabon", 2450, 6, true, List.of("Sea view", "Late checkout", "Non-smoking"));
		guest(g, "G002", "Marie Nzé", "marie.nze@email.com", "+241 06 98 76 54", "Gabon", 980, 3, false, List.of("Quiet room", "Vegetarian"));
		guest(g, "G003", "Paul Obame", "paul.obame@email.com", "+241 07 45 67 89", "Cameroon", 320, 1, false, List.of("High floor"));
		guest(g, "G004", "Sylvie Koumba", "sylvie.k@email.com", "+241 06 23 45 67", "Gabon", 1210, 4, false, List.of("Twin beds"));
		guest(g, "G005", "Christelle Mba", "christelle.mba@email.com", "+241 07 89 01 23", "Gabon", 640, 2, false, List.of("Garden view"));
		guest(g, "G006", "Luc Ondo", "luc.ondo@email.com", "+241 07 33 21 90", "Gabon", 150, 1, false, List.of());
		guest(g, "G007", "Amélie Dubois", "amelie.dubois@email.fr", "+33 6 12 44 80 21", "France", 0, 0, false, List.of("Boat tour"));
		guest(g, "G008", "Kofi Mensah", "kofi.mensah@email.com", "+233 24 555 0192", "Ghana", 410, 2, false, List.of("Quad excursion"));
		guest(g, "G009", "Grâce Ndong", "grace.ndong@email.com", "+241 06 77 10 45", "Gabon", 860, 3, false, List.of("Ground floor"));
		guest(g, "G010", "Thomas Leroy", "thomas.leroy@email.be", "+32 470 12 34 56", "Belgium", 0, 0, false, List.of());

		LocalDate today = clock.today();
		booking(g, r, today, "G001", "301", RoomType.VIP, -2, 4, ResStatus.CHECKED_IN, BookingChannel.DIRECT, 2, List.of("boat", "late"), "Anniversary — champagne on arrival");
		booking(g, r, today, "G002", "205", RoomType.DUO, -1, 5, ResStatus.CHECKED_IN, BookingChannel.PHONE, 2, List.of("shuttle"), null);
		booking(g, r, today, "G009", "201", RoomType.DUO, -3, 3, ResStatus.CHECKED_IN, BookingChannel.WALK_IN, 1, List.of(), null);
		booking(g, r, today, "G004", "203", RoomType.DUO, 0, 3, ResStatus.CONFIRMED, BookingChannel.DIRECT, 2, List.of("buffet"), null);
		booking(g, r, today, "G003", "402", RoomType.VIP, 0, 4, ResStatus.CONFIRMED, BookingChannel.OTA, 2, List.of("quad"), null);
		booking(g, r, today, "G005", "102", RoomType.SOLO, -4, 4, ResStatus.CHECKED_OUT, BookingChannel.DIRECT, 1, List.of(), null);
		booking(g, r, today, "G008", null, RoomType.DUO, 1, 2, ResStatus.PENDING, BookingChannel.OTA, 2, List.of("quad", "boat"), null);
		booking(g, r, today, "G007", null, RoomType.VIP, 2, 5, ResStatus.PENDING, BookingChannel.DIRECT, 2, List.of("boat"), "First visit to Gabon");
		booking(g, r, today, "G006", null, RoomType.SOLO, 1, 1, ResStatus.CONFIRMED, BookingChannel.PHONE, 1, List.of(), null);
		booking(g, r, today, "G010", "204", RoomType.STANDARD, 3, 4, ResStatus.CONFIRMED, BookingChannel.OTA, 3, List.of("shuttle", "buffet"), null);
		booking(g, r, today, "G002", "302", RoomType.VIP, 6, 2, ResStatus.CONFIRMED, BookingChannel.DIRECT, 2, List.of(), null);
		booking(g, r, today, "G004", "101", RoomType.SOLO, 8, 3, ResStatus.PENDING, BookingChannel.DIRECT, 1, List.of(), null);
		booking(g, r, today, "G001", "401", RoomType.VIP, 12, 3, ResStatus.CONFIRMED, BookingChannel.DIRECT, 2, List.of("late"), null);
		booking(g, r, today, "G009", "202", RoomType.DUO, 5, 2, ResStatus.CANCELLED, BookingChannel.PHONE, 2, List.of(), null);
		booking(g, r, today, "G008", "205", RoomType.DUO, 4, 3, ResStatus.CONFIRMED, BookingChannel.OTA, 2, List.of(), null);
		booking(g, r, today, "G003", "202", RoomType.DUO, 9, 4, ResStatus.CONFIRMED, BookingChannel.DIRECT, 2, List.of(), null);

		Instant now = Instant.now();
		event(now, 6, ActivityKind.CHECKOUT, "Christelle Mba checked out of 102", "Christelle Mba a quitté la 102");
		event(now, 42, ActivityKind.AI, "AI flagged overbooking risk on Saturday", "L'IA signale un risque de surréservation samedi");
		event(now, 75, ActivityKind.BOOKING, "New OTA booking from Kofi Mensah", "Nouvelle réservation OTA de Kofi Mensah");
		event(now, 130, ActivityKind.ROOM, "Room 103 set to maintenance (A/C)", "Chambre 103 en maintenance (clim)");

		log.info("Dev data: {} rooms, {} guests, {} reservations", r.size(), g.size(), reservations.count());
	}

	private void room(Map<String, Room> map, String number, RoomType type, int floor, long price, int capacity, RoomStatus status,
			List<String> amenities, String viewEn, String viewFr) {
		Room room = new Room(number, type, floor, price, capacity, amenities, viewEn, viewFr);
		room.setStatus(status);
		map.put(number, rooms.save(room));
	}

	private void guest(Map<String, Guest> map, String key, String name, String email, String phone, String nationality, int loyalty,
			int stays, boolean vip, List<String> prefs) {
		Guest guest = guests.findFirstByEmailIgnoreCase(email).orElseGet(() -> new Guest(name, email, phone, nationality));
		guest.setLoyalty(loyalty);
		guest.setStays(stays);
		guest.setVip(vip);
		guest.setPreferences(prefs);
		if (guest.getIdNumber() == null) {
			guest.setIdType("Cameroon".equals(nationality) ? ga.lephilo.smartstay.guests.IdType.PASSPORT : ga.lephilo.smartstay.guests.IdType.CNI);
			guest.setIdNumber(("Cameroon".equals(nationality) ? "CM98765" : "GA" + key.substring(1) + "48") + phone.substring(phone.length() - 2));
		}
		map.put(key, guests.save(guest));
	}

	private void booking(Map<String, Guest> g, Map<String, Room> r, LocalDate today, String guestKey, String roomNumber, RoomType type,
			int inOffset, int nights, ResStatus status, BookingChannel channel, int adults, List<String> extras, String note) {
		Room room = roomNumber == null ? null : r.get(roomNumber);
		long rate = room != null ? room.getPrice() : r.values().stream().filter(x -> x.getType() == type).mapToLong(Room::getPrice).min().orElseThrow();
		Reservation res = new Reservation("LP-" + reservations.nextRef(), g.get(guestKey).getId(), type, today.plusDays(inOffset),
				today.plusDays(inOffset + nights), adults, channel, rate, note);
		if (room != null) {
			res.setRoomId(room.getId());
		}
		res.setStatus(status);
		extras.forEach(id -> addOns.findById(id).ifPresent(a -> res.getAddOns().add(new BookedAddOn(a.getId(), a.getPrice(), a.getPer()))));
		reservations.save(res);
	}

	private void event(Instant now, int minutesAgo, ActivityKind kind, String en, String fr) {
		activity.save(new ActivityEvent(now.minus(minutesAgo, ChronoUnit.MINUTES), kind, en, fr));
	}

	private static List<String> concat(List<String> a, List<String> b) {
		return java.util.stream.Stream.concat(a.stream(), b.stream()).toList();
	}
}
