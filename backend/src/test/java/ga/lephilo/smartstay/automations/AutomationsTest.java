package ga.lephilo.smartstay.automations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MvcResult;

import ga.lephilo.smartstay.ApiTestSupport;
import ga.lephilo.smartstay.access.Role;
import ga.lephilo.smartstay.broadcasts.BroadcastService;
import ga.lephilo.smartstay.common.HotelClock;
import ga.lephilo.smartstay.guests.Guest;
import ga.lephilo.smartstay.reservations.BookingChannel;
import ga.lephilo.smartstay.reservations.ResStatus;
import ga.lephilo.smartstay.reservations.Reservation;
import ga.lephilo.smartstay.reservations.ReservationRepository;
import ga.lephilo.smartstay.rooms.RoomType;
import jakarta.servlet.http.Cookie;

class AutomationsTest extends ApiTestSupport {

	@Autowired
	Reminders reminders;
	@Autowired
	BroadcastService broadcasts;
	@Autowired
	ReservationRepository reservations;
	@Autowired
	HotelClock clock;
	@Autowired
	JdbcClient jdbc;

	Cookie manager;
	LocalDate today;

	@BeforeEach
	void setUp() throws Exception {
		manager = session(user(Role.MANAGER, false));
		today = clock.today();
	}

	private ZonedDateTime at(LocalDate day, int hour, int minute) {
		return day.atTime(LocalTime.of(hour, minute)).atZone(clock.zone());
	}

	private Reservation booking(Guest g, LocalDate in, LocalDate out, ResStatus status) {
		Reservation r = new Reservation("LP-" + reservations.nextRef(), g.getId(), RoomType.DUO, in, out, 2, BookingChannel.DIRECT, 69995, null);
		r.setStatus(status);
		return reservations.save(r);
	}

	/** template:channel of every message sent to this guest, oldest first. */
	private List<String> sent(Guest g) {
		return jdbc.sql("SELECT template || ':' || channel FROM outbound_message WHERE guest_id = ? ORDER BY at")
			.params(g.getId()).query(String.class).list();
	}

	private String lastBody(Guest g) {
		return jdbc.sql("SELECT body FROM outbound_message WHERE guest_id = ? ORDER BY at DESC LIMIT 1").params(g.getId()).query(String.class).single();
	}

	private void book(Cookie desk, String body) throws Exception {
		MvcResult r = mvc.perform(postJson("/api/reservations", body).cookie(desk)).andReturn();
		assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(201);
	}

	private void rule(String id, String json) throws Exception {
		mvc.perform(patch("/api/automations/" + id).with(csrf()).cookie(manager).contentType(MediaType.APPLICATION_JSON).content(json))
			.andExpect(status().isOk());
	}

	// ── Scheduled reminders ──────────────────────────────────────────────────

	@Test
	void eachReminderGoesOnceInsideItsWindowOnTheFirstAcceptedChannel() {
		Guest soon = guestRecord("Arriving soon");
		Guest later = guestRecord("Arriving later");
		Reservation r = booking(soon, today.plusDays(2), today.plusDays(4), ResStatus.CONFIRMED);
		booking(later, today.plusDays(5), today.plusDays(6), ResStatus.CONFIRMED);

		reminders.run(at(today, 10, 0));
		reminders.run(at(today, 10, 15));

		// R2 tries WhatsApp then email; reminders are on for WhatsApp by default.
		assertThat(sent(soon)).containsExactly("PRE_ARRIVAL:WHATSAPP");
		assertThat(lastBody(soon)).contains(r.getRef()).contains("37 km");
		assertThat(sent(later)).isEmpty();
	}

	@Test
	void nothingGoesOutAtNightAndTheCheckOutReminderWaitsFor8() {
		Guest g = guestRecord("Leaving today");
		booking(g, today.minusDays(2), today, ResStatus.CHECKED_IN);

		reminders.run(at(today, 6, 45));
		reminders.run(at(today, 7, 30));
		assertThat(sent(g)).isEmpty();

		reminders.run(at(today, 8, 0));
		assertThat(sent(g)).containsExactly("CHECKOUT_REMINDER:SMS");

		Guest arriving = guestRecord("Arriving tomorrow late");
		booking(arriving, today.plusDays(1), today.plusDays(2), ResStatus.PENDING);
		reminders.run(at(today, 21, 0));
		assertThat(sent(arriving)).as("after 21:00").isEmpty();
	}

	@Test
	void aGuestWhoRefusesRemindersGetsNoneAndIsNotAskedAgain() throws Exception {
		Guest g = guestRecord("No reminders");
		jdbc.sql("INSERT INTO contact_pref (guest_id, category, channel, enabled) VALUES (?, 'REMINDERS', 'SMS', false), (?, 'REMINDERS', 'WHATSAPP', false)")
			.params(g.getId(), g.getId()).update();
		Reservation r = booking(g, today, today.plusDays(1), ResStatus.CONFIRMED);

		reminders.run(at(today, 9, 0));
		assertThat(sent(g)).isEmpty();
		assertThat(jdbc.sql("SELECT count(*) FROM auto_send WHERE reservation_id = ? AND rule_id = 'R3' AND channel IS NULL")
			.params(r.getId()).query(Integer.class).single()).isEqualTo(1);
	}

	@Test
	void theThankYouCatchesUpForThreeDaysOnly() {
		Guest recent = guestRecord("Left yesterday");
		Guest old = guestRecord("Left last week");
		booking(recent, today.minusDays(3), today.minusDays(1), ResStatus.CHECKED_OUT);
		booking(old, today.minusDays(8), today.minusDays(5), ResStatus.CHECKED_OUT);

		reminders.run(at(today, 11, 0));

		assertThat(sent(recent)).containsExactly("POST_STAY:WHATSAPP");
		assertThat(sent(old)).isEmpty();
	}

	@Test
	void theDepositReminderIsOffUntilSwitchedOnAndOnlyForUnpaidBookingsADayOld() throws Exception {
		Guest unpaid = guestRecord("Unpaid");
		Guest fresh = guestRecord("Booked just now");
		Reservation r = booking(unpaid, today.plusDays(10), today.plusDays(12), ResStatus.PENDING);
		jdbc.sql("UPDATE reservation SET created_at = now() - interval '2 days' WHERE id = ?").params(r.getId()).update();
		booking(fresh, today.plusDays(10), today.plusDays(12), ResStatus.PENDING);

		reminders.run(at(today, 12, 0));
		assertThat(sent(unpaid)).as("R6 is off by default").isEmpty();

		rule("R6", "{\"on\":true}");
		try {
			reminders.run(at(today, 12, 0));
			assertThat(sent(unpaid)).containsExactly("DEPOSIT_REMINDER:SMS");
			assertThat(lastBody(unpaid)).contains(r.getRef()).contains("FCFA");
			assertThat(sent(fresh)).isEmpty();
		}
		finally {
			rule("R6", "{\"on\":false}");
		}
	}

	// ── Rules ────────────────────────────────────────────────────────────────

	@Test
	void theBookingConfirmationFollowsRuleR1() throws Exception {
		Guest g = guestRecord("Booker");
		room(RoomType.SOLO, ga.lephilo.smartstay.rooms.RoomStatus.AVAILABLE);
		String body = """
				{"guestId":"%s","roomType":"Solo","checkIn":"%s","checkOut":"%s","adults":1}""".formatted(g.getId(), today.plusDays(30), today.plusDays(31));
		Cookie desk = session(user(Role.RECEPTIONIST, false));

		rule("R1", "{\"on\":false}");
		try {
			book(desk, body);
			assertThat(sent(g)).isEmpty();
		}
		finally {
			rule("R1", "{\"on\":true,\"channels\":[\"sms\",\"email\"]}");
		}
		String later = """
				{"guestId":"%s","roomType":"Solo","checkIn":"%s","checkOut":"%s","adults":1}""".formatted(g.getId(), today.plusDays(40), today.plusDays(41));
		book(desk, later);
		rule("R1", "{\"channels\":[\"email\",\"sms\"]}");
		assertThat(sent(g)).containsExactly("BOOKING_CONFIRMATION:SMS");
	}

	@Test
	void staffReadTheRulesManagersChangeThemAndChangesAreAudited() throws Exception {
		Cookie desk = session(user(Role.RECEPTIONIST, false));
		mvc.perform(get("/api/automations").cookie(desk)).andExpect(status().isOk())
			.andExpect(jsonPath("$[1].id").value("R2"))
			.andExpect(jsonPath("$[1].channels[0]").value("whatsapp"))
			.andExpect(jsonPath("$[1].when.fr").exists());
		mvc.perform(patch("/api/automations/R3").with(csrf()).cookie(desk).contentType(MediaType.APPLICATION_JSON).content("{\"on\":false}"))
			.andExpect(status().isForbidden());
		mvc.perform(get("/api/automations").cookie(session(user(Role.GUEST, false)))).andExpect(status().isForbidden());
		mvc.perform(patch("/api/automations/R3").with(csrf()).cookie(manager).contentType(MediaType.APPLICATION_JSON).content("{\"channels\":[]}"))
			.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("channels-required"));

		rule("R3", "{\"channels\":[\"whatsapp\",\"sms\"]}");
		rule("R3", "{\"channels\":[\"sms\"]}");
		assertThat(jdbc.sql("SELECT count(*) FROM audit_entry WHERE action = 'automation.update' AND target = 'R3'").query(Integer.class).single())
			.isGreaterThanOrEqualTo(2);
	}

	// ── Broadcasts ───────────────────────────────────────────────────────────

	private MvcResult broadcast(Cookie who, String json) throws Exception {
		return mvc.perform(postJson("/api/broadcasts", json).cookie(who)).andReturn();
	}

	/** Sent now, it goes out in the background: waits until it is sent. */
	private void awaitSent(MvcResult created) throws Exception {
		String id = read(created, "$.id");
		for (int i = 0; i < 100; i++) {
			String status = jdbc.sql("SELECT status FROM broadcast WHERE id = ?::uuid").params(id).query(String.class).single();
			if (status.equals("SENT")) {
				return;
			}
			Thread.sleep(50);
		}
		throw new AssertionError("Broadcast " + id + " not sent");
	}

	private Guest inHouse(String name, boolean marketing) {
		Guest g = guestRecord(name);
		g.setMarketing(marketing);
		guests.save(g);
		booking(g, today.minusDays(1), today.plusDays(1), ResStatus.CHECKED_IN);
		return g;
	}

	@Test
	void promotionsNeedConsentWhileNoticesReachEveryoneButTheBlacklist() throws Exception {
		Guest yes = inHouse("Wants offers", true);
		Guest no = inHouse("No offers", false);
		Guest banned = inHouse("Banned", true);
		banned.blacklist("Unpaid bill");
		guests.save(banned);

		MvcResult promo = broadcast(manager, """
				{"title":"Fête des pères","body":"Dîner à 49 990 FCFA","kind":"promo","audience":"inhouse","channels":["email","sms"]}""");
		assertThat(promo.getResponse().getStatus()).isEqualTo(200);
		assertThat((String) read(promo, "$.status")).isEqualTo("sending");
		awaitSent(promo);
		assertThat(sent(yes)).containsExactly("BROADCAST:EMAIL");
		assertThat(lastBody(yes)).contains("Fête des pères").contains("49 990");
		assertThat(sent(no)).isEmpty();

		awaitSent(broadcast(manager, """
				{"title":"Coupure d'eau","body":"De 14h à 15h","kind":"notice","audience":"inhouse","channels":["sms"]}"""));
		assertThat(sent(no)).containsExactly("BROADCAST:SMS");
		assertThat(sent(yes)).containsExactly("BROADCAST:EMAIL", "BROADCAST:SMS");
		assertThat(sent(banned)).isEmpty();
	}

	@Test
	void scheduledBroadcastsGoAtTheirTimeOnceAndCanBeCancelled() throws Exception {
		Guest g = inHouse("Scheduled", false);
		Instant inAnHour = Instant.now().plus(1, ChronoUnit.HOURS);
		MvcResult kept = broadcast(manager, """
				{"title":"Soirée","body":"Ce soir au bar","kind":"notice","audience":"inhouse","channels":["whatsapp"],"scheduledAt":"%s"}""".formatted(inAnHour));
		MvcResult dropped = broadcast(manager, """
				{"title":"Annulée","body":"Rien","kind":"notice","audience":"inhouse","channels":["sms"],"scheduledAt":"%s"}""".formatted(inAnHour));
		assertThat((String) read(kept, "$.status")).isEqualTo("scheduled");
		assertThat(sent(g)).isEmpty();

		mvc.perform(delete("/api/broadcasts/" + read(dropped, "$.id")).with(csrf()).cookie(manager))
			.andExpect(status().isOk()).andExpect(jsonPath("$.status").value("cancelled"));
		mvc.perform(delete("/api/broadcasts/" + read(dropped, "$.id")).with(csrf()).cookie(manager))
			.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("broadcast-not-scheduled"));

		broadcasts.sendDue(Instant.now());
		assertThat(sent(g)).as("not yet").isEmpty();
		broadcasts.sendDue(inAnHour.plusSeconds(60));
		broadcasts.sendDue(inAnHour.plusSeconds(120));
		assertThat(sent(g)).containsExactly("BROADCAST:WHATSAPP");

		mvc.perform(get("/api/broadcasts").cookie(manager)).andExpect(status().isOk())
			.andExpect(jsonPath("$[?(@.id == '" + read(kept, "$.id") + "')].status").value("sent"));
	}

	@Test
	void staffBroadcastsArriveAsNoticesAndOnlyManagersBroadcast() throws Exception {
		Cookie desk = session(user(Role.RECEPTIONIST, false));
		String title = "Réunion " + UUID.randomUUID().toString().substring(0, 6);
		MvcResult r = broadcast(manager, """
				{"title":"%s","body":"Lundi 9h","audience":"staff"}""".formatted(title));
		assertThat((String) read(r, "$.status")).isEqualTo("sending");
		assertThat((String) read(r, "$.kind")).isEqualTo("notice");
		awaitSent(r);
		MvcResult mine = mvc.perform(get("/api/notices").cookie(desk)).andReturn();
		List<Map<String, Object>> notices = read(mine, "$");
		assertThat(notices).anyMatch(n -> ((String) n.get("en")).startsWith(title));

		assertThat(broadcast(desk, """
				{"title":"x","body":"y","audience":"all","channels":["sms"]}""").getResponse().getStatus()).isEqualTo(403);
		assertThat(broadcast(manager, """
				{"title":"x","body":"y","audience":"all","channels":[]}""").getResponse().getStatus()).isEqualTo(400);
		assertThat(broadcast(manager, """
				{"title":"x","body":"y","audience":"all","channels":["sms"],"scheduledAt":"2020-01-01T10:00:00Z"}""").getResponse().getStatus())
			.isEqualTo(400);
		mvc.perform(get("/api/broadcasts/reach").param("kind", "promo").param("channels", "email").cookie(manager))
			.andExpect(status().isOk()).andExpect(jsonPath("$.inhouse").isNumber()).andExpect(jsonPath("$.staff").isNumber());
	}
}
