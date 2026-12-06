package ga.lephilo.smartstay.reservations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.web.servlet.MvcResult;

import ga.lephilo.smartstay.ApiTestSupport;
import ga.lephilo.smartstay.access.Role;
import ga.lephilo.smartstay.audit.AuditEntryRepository;
import ga.lephilo.smartstay.auth.AppUser;
import ga.lephilo.smartstay.common.HotelClock;
import ga.lephilo.smartstay.guests.Guest;
import ga.lephilo.smartstay.rooms.Room;
import ga.lephilo.smartstay.rooms.RoomStatus;
import ga.lephilo.smartstay.rooms.RoomType;
import jakarta.servlet.http.Cookie;

class ReservationFlowTest extends ApiTestSupport {

	@Autowired
	HotelClock clock;
	@Autowired
	ReservationRepository reservations;
	@Autowired
	AuditEntryRepository audit;

	Cookie desk;
	LocalDate today;

	@BeforeEach
	void signIn() throws Exception {
		desk = session(user(Role.RECEPTIONIST, false));
		today = clock.today();
	}

	private MvcResult book(Cookie who, String body) throws Exception {
		return mvc.perform(postJson("/api/reservations", body).cookie(who)).andReturn();
	}

	private String body(UUID guestId, RoomType type, UUID roomId, LocalDate in, LocalDate out, int adults) {
		return """
				{"guestId":%s,"roomType":"%s","roomId":%s,"checkIn":"%s","checkOut":"%s","adults":%d,"addOns":["late"]}"""
				.formatted(guestId == null ? null : "\"" + guestId + "\"", type.wire(), roomId == null ? null : "\"" + roomId + "\"", in, out, adults);
	}

	private MvcResult setStatus(Cookie who, String id, String status) throws Exception {
		return mvc.perform(postJson("/api/reservations/" + id + "/status", "{\"status\":\"" + status + "\"}").cookie(who)).andReturn();
	}

	@Test
	void aStayGoesFromBookingToCheckOut() throws Exception {
		Room room = room(RoomType.DUO, RoomStatus.AVAILABLE);
		Guest guest = guestRecord("Awa Mbina");

		MvcResult created = book(desk, body(guest.getId(), RoomType.DUO, room.getId(), today, today.plusDays(2), 2));
		assertThat(created.getResponse().getStatus()).isEqualTo(201);
		assertThat((String) read(created, "$.status")).isEqualTo("confirmed");
		assertThat((String) read(created, "$.ref")).startsWith("LP-");
		assertThat((String) read(created, "$.channel")).isEqualTo("walk-in");
		// (2 × 69 995 + 10 000 late checkout) × 1.10
		assertThat(((Number) read(created, "$.total")).longValue()).isEqualTo(Math.round((2 * 69995 + 10000) * 1.1));
		assertThat(rooms.findById(room.getId()).orElseThrow().getStatus()).isEqualTo(RoomStatus.RESERVED);
		String id = read(created, "$.id");

		assertThat((String) read(setStatus(desk, id, "checked-in"), "$.status")).isEqualTo("checked-in");
		assertThat(rooms.findById(room.getId()).orElseThrow().getStatus()).isEqualTo(RoomStatus.OCCUPIED);

		assertThat((String) read(setStatus(desk, id, "checked-out"), "$.status")).isEqualTo("checked-out");
		assertThat(rooms.findById(room.getId()).orElseThrow().getStatus()).isEqualTo(RoomStatus.DIRTY);
		assertThat(guests.findById(guest.getId()).orElseThrow().getStays()).isEqualTo(1);

		String ref = read(created, "$.ref");
		assertThat(audit.findAll().stream().filter(e -> ref.equals(e.getTarget())).map(e -> e.getAction()))
			.contains("reservation.create", "reservation.status");
		assertThat((String) read(setStatus(desk, id, "confirmed"), "$.code")).isEqualTo("invalid-transition");
	}

	@Test
	void aRoomCannotBeBookedTwiceForTheSameNight() throws Exception {
		Room room = room(RoomType.VIP, RoomStatus.AVAILABLE);
		LocalDate in = today.plusDays(40);
		assertThat(book(desk, body(guestRecord("A").getId(), RoomType.VIP, room.getId(), in, in.plusDays(3), 2)).getResponse().getStatus()).isEqualTo(201);

		MvcResult clash = book(desk, body(guestRecord("B").getId(), RoomType.VIP, room.getId(), in.plusDays(2), in.plusDays(4), 2));
		assertThat(clash.getResponse().getStatus()).isEqualTo(409);
		assertThat((String) read(clash, "$.code")).isEqualTo("room-unavailable");

		MvcResult nextGuest = book(desk, body(guestRecord("C").getId(), RoomType.VIP, room.getId(), in.plusDays(3), in.plusDays(5), 2));
		assertThat(nextGuest.getResponse().getStatus()).as("arrival on the previous guest's departure day").isEqualTo(201);
	}

	@Test
	void theDatabaseItselfRefusesOverlappingStays() {
		Room room = room(RoomType.SOLO, RoomStatus.AVAILABLE);
		LocalDate in = today.plusDays(50);
		Reservation a = new Reservation("LP-T" + UUID.randomUUID(), guestRecord("X").getId(), RoomType.SOLO, in, in.plusDays(2), 1, BookingChannel.DIRECT, 1, null);
		a.setRoomId(room.getId());
		reservations.saveAndFlush(a);
		Reservation b = new Reservation("LP-T" + UUID.randomUUID(), guestRecord("Y").getId(), RoomType.SOLO, in.plusDays(1), in.plusDays(3), 1, BookingChannel.DIRECT, 1, null);
		b.setRoomId(room.getId());
		assertThatThrownBy(() -> reservations.saveAndFlush(b)).isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void checkInNeedsAnAssignedAndReadyRoom() throws Exception {
		Room room = room(RoomType.DUO, RoomStatus.DIRTY);
		MvcResult created = book(desk, body(guestRecord("D").getId(), RoomType.DUO, null, today, today.plusDays(1), 2));
		assertThat((String) read(created, "$.status")).isEqualTo("pending");
		String id = read(created, "$.id");

		assertThat((String) read(setStatus(desk, id, "checked-in"), "$.code")).isEqualTo("assign-room-first");

		MvcResult assigned = mvc.perform(postJson("/api/reservations/" + id + "/assign", "{\"roomId\":\"" + room.getId() + "\"}").cookie(desk)).andReturn();
		assertThat((String) read(assigned, "$.status")).isEqualTo("confirmed");
		assertThat((String) read(assigned, "$.roomNumber")).isEqualTo(room.getNumber());

		assertThat((String) read(setStatus(desk, id, "checked-in"), "$.code")).isEqualTo("room-not-ready");
		room.setStatus(RoomStatus.AVAILABLE);
		rooms.save(room);
		assertThat((String) read(setStatus(desk, id, "checked-in"), "$.status")).isEqualTo("checked-in");
	}

	@Test
	void cancellingTodaysBookingFreesTheReservedRoom() throws Exception {
		Room room = room(RoomType.SOLO, RoomStatus.AVAILABLE);
		String id = read(book(desk, body(guestRecord("E").getId(), RoomType.SOLO, room.getId(), today, today.plusDays(1), 1)), "$.id");
		assertThat(rooms.findById(room.getId()).orElseThrow().getStatus()).isEqualTo(RoomStatus.RESERVED);

		assertThat((String) read(setStatus(desk, id, "cancelled"), "$.status")).isEqualTo("cancelled");
		assertThat(rooms.findById(room.getId()).orElseThrow().getStatus()).isEqualTo(RoomStatus.AVAILABLE);
	}

	@Test
	void guestsSeeAndCancelOnlyTheirOwnBookings() throws Exception {
		room(RoomType.DUO, RoomStatus.AVAILABLE);
		AppUser alice = user(Role.GUEST, false);
		AppUser bob = user(Role.GUEST, false);
		Cookie a = session(alice);
		Cookie b = session(bob);
		LocalDate in = today.plusDays(20);

		MvcResult mine = book(a, body(bob.getGuestId(), RoomType.DUO, UUID.randomUUID(), in, in.plusDays(2), 2));
		assertThat(mine.getResponse().getStatus()).isEqualTo(201);
		assertThat((String) read(mine, "$.guestId")).as("always booked for themself").isEqualTo(alice.getGuestId().toString());
		assertThat((Object) read(mine, "$.roomId")).as("guests don't pick rooms").isNull();
		assertThat((String) read(mine, "$.channel")).isEqualTo("direct");
		String id = read(mine, "$.id");

		mvc.perform(get("/api/reservations").cookie(a)).andExpect(jsonPath("$[*].guestId").value(org.hamcrest.Matchers.everyItem(
				org.hamcrest.Matchers.is(alice.getGuestId().toString()))));
		mvc.perform(get("/api/reservations/" + id).cookie(b)).andExpect(status().isNotFound());
		assertThat(setStatus(b, id, "cancelled").getResponse().getStatus()).isEqualTo(404);
		assertThat((String) read(setStatus(a, id, "confirmed"), "$.code")).isEqualTo("forbidden");
		mvc.perform(postJson("/api/reservations/" + id + "/assign", "{\"roomId\":\"" + UUID.randomUUID() + "\"}").cookie(a))
			.andExpect(status().isForbidden());

		assertThat((String) read(setStatus(a, id, "cancelled"), "$.status")).isEqualTo("cancelled");
	}

	@Test
	void aTypeSellsOutWhenEveryRoomIsTaken() throws Exception {
		LocalDate in = today.plusDays(300 + (int) (Math.random() * 200));
		room(RoomType.STANDARD, RoomStatus.AVAILABLE);
		java.util.List<Number> standard = read(mvc.perform(get("/api/availability").param("from", in.toString())
				.param("to", in.plusDays(1).toString())).andReturn(), "$[?(@.type=='Standard')].available");
		int free = standard.getFirst().intValue();
		for (int i = 0; i < free; i++) {
			assertThat(book(desk, body(guestRecord("F" + i).getId(), RoomType.STANDARD, null, in, in.plusDays(1), 2)).getResponse().getStatus()).isEqualTo(201);
		}
		MvcResult full = book(desk, body(guestRecord("G").getId(), RoomType.STANDARD, null, in, in.plusDays(1), 2));
		assertThat((String) read(full, "$.code")).isEqualTo("sold-out");
	}

	@Test
	void datesAndGuestsAreChecked() throws Exception {
		Guest guest = guestRecord("H");
		assertThat((String) read(book(desk, body(guest.getId(), RoomType.DUO, null, today.minusDays(1), today.plusDays(1), 2)), "$.code"))
			.isEqualTo("date-in-past");
		assertThat((String) read(book(desk, body(guest.getId(), RoomType.DUO, null, today.plusDays(3), today.plusDays(2), 2)), "$.code"))
			.isEqualTo("invalid-dates");

		guest.blacklist("Unpaid bill");
		guests.save(guest);
		room(RoomType.DUO, RoomStatus.AVAILABLE);
		assertThat((String) read(book(desk, body(guest.getId(), RoomType.DUO, null, today.plusDays(2), today.plusDays(3), 2)), "$.code"))
			.isEqualTo("guest-blacklisted");
	}

	@Test
	void availabilityAndQuotesArePublic() throws Exception {
		room(RoomType.VIP, RoomStatus.AVAILABLE);
		LocalDate in = today.plusDays(90);
		mvc.perform(get("/api/availability").param("from", in.toString()).param("to", in.plusDays(2).toString()))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$[?(@.type=='VIP')].price").value(79995));
		mvc.perform(get("/api/quote").param("roomType", "VIP").param("from", in.toString()).param("to", in.plusDays(2).toString())
				.param("adults", "2").param("addOns", "boat"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.room").value(159990))
			.andExpect(jsonPath("$.extras").value(40000))
			.andExpect(jsonPath("$.total").value(Math.round((159990 + 40000) * 1.1)));
		mvc.perform(get("/api/add-ons")).andExpect(status().isOk()).andExpect(jsonPath("$[?(@.id=='late')].per").value("stay"));
		mvc.perform(get("/api/rooms")).andExpect(status().isUnauthorized());
	}
}
