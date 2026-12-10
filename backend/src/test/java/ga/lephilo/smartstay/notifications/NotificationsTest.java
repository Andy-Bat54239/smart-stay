package ga.lephilo.smartstay.notifications;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import ga.lephilo.smartstay.ApiTestSupport;
import ga.lephilo.smartstay.access.Role;
import ga.lephilo.smartstay.auth.AppUser;
import ga.lephilo.smartstay.common.HotelClock;
import ga.lephilo.smartstay.messaging.Channel;
import ga.lephilo.smartstay.messaging.OutboundMessage;
import ga.lephilo.smartstay.rooms.Room;
import ga.lephilo.smartstay.rooms.RoomStatus;
import ga.lephilo.smartstay.rooms.RoomType;
import jakarta.servlet.http.Cookie;

@SuppressWarnings("unchecked")
class NotificationsTest extends ApiTestSupport {

	@Autowired
	HotelClock clock;

	private void setRoom(Cookie who, Room room, String status) throws Exception {
		mvc.perform(patch("/api/rooms/" + room.getId() + "/status").with(csrf()).cookie(who)
				.contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"" + status + "\"}"))
			.andExpect(status().isOk());
	}

	private List<Map<String, Object>> notices(Cookie who, String containing) throws Exception {
		MvcResult r = mvc.perform(get("/api/notices").cookie(who)).andExpect(status().isOk()).andReturn();
		List<Map<String, Object>> all = read(r, "$");
		return all.stream().filter(n -> ((String) n.get("en")).contains(containing)).toList();
	}

	@Test
	void aCleanedRoomIsAnnouncedToTheFrontDeskWithReadStatePerPerson() throws Exception {
		Room room = room(RoomType.DUO, RoomStatus.DIRTY);
		Cookie cleaner = session(user(Role.HOUSEKEEPING, false));
		Cookie desk1 = session(user(Role.RECEPTIONIST, false));
		Cookie desk2 = session(user(Role.RECEPTIONIST, false));

		setRoom(cleaner, room, "available");

		String text = "Room " + room.getNumber() + " is clean and ready";
		List<Map<String, Object>> seen = notices(desk1, text);
		assertThat(seen).hasSize(1);
		assertThat(seen.getFirst()).containsEntry("kind", "housekeeping").containsEntry("read", false);
		assertThat((List<Object>) seen.getFirst().get("roles")).contains("receptionist").doesNotContain("housekeeping");
		assertThat(notices(cleaner, text)).as("not for housekeeping").isEmpty();

		String id = (String) seen.getFirst().get("id");
		mvc.perform(postJson("/api/notices/" + id + "/read", "{}").cookie(desk1)).andExpect(status().isNoContent());
		assertThat(notices(desk1, text).getFirst()).containsEntry("read", true);
		assertThat(notices(desk2, text).getFirst()).as("read per person").containsEntry("read", false);

		mvc.perform(postJson("/api/notices/read-all", "{}").cookie(desk2)).andExpect(status().isOk());
		assertThat(notices(desk2, text).getFirst()).containsEntry("read", true);

		mvc.perform(postJson("/api/notices/" + id + "/read", "{}").cookie(cleaner)).andExpect(status().isNotFound());
	}

	@Test
	void maintenanceIsUrgentForDeskAndHousekeeping() throws Exception {
		Room room = room(RoomType.SOLO, RoomStatus.AVAILABLE);
		setRoom(session(user(Role.MANAGER, false)), room, "maintenance");
		String text = "Room " + room.getNumber() + " is out of order";
		assertThat(notices(session(user(Role.HOUSEKEEPING, false)), text).getFirst()).containsEntry("priority", "high");
		assertThat(notices(session(user(Role.RECEPTIONIST, false)), text)).hasSize(1);
		assertThat(notices(session(user(Role.FINANCE, false)), text)).isEmpty();
	}

	@Test
	void aLockedAccountAlertsAdmins() throws Exception {
		AppUser victim = user(Role.RECEPTIONIST, false);
		for (int i = 0; i < AppUser.MAX_FAILED_LOGINS; i++) {
			login(victim.getEmail(), "wrong-password-1");
		}
		List<Map<String, Object>> seen = notices(session(user(Role.ADMIN, false)), "Account " + victim.getEmail() + " locked");
		assertThat(seen).hasSize(1);
		assertThat(seen.getFirst()).containsEntry("priority", "high").containsEntry("kind", "system");
	}

	@Test
	void liveStreamsTellEachRoleWhatItMaySee() throws Exception {
		Cookie desk = session(user(Role.RECEPTIONIST, false));
		Cookie finance = session(user(Role.FINANCE, false));
		MvcResult deskStream = mvc.perform(get("/api/events").cookie(desk)).andExpect(request().asyncStarted()).andReturn();
		MvcResult financeStream = mvc.perform(get("/api/events").cookie(finance)).andExpect(request().asyncStarted()).andReturn();

		Room room = room(RoomType.DUO, RoomStatus.DIRTY);
		setRoom(session(user(Role.HOUSEKEEPING, false)), room, "available");

		String desks = deskStream.getResponse().getContentAsString();
		assertThat(desks).contains("event:ready").contains("event:change").contains("\"rooms\"")
			.contains("event:notice").contains("Room " + room.getNumber() + " is clean and ready");
		String fin = financeStream.getResponse().getContentAsString();
		assertThat(fin).contains("event:ready").doesNotContain("\"rooms\"").doesNotContain("Room " + room.getNumber());

		// a new booking: finance's folio list follows it, without the room or guest topics
		var free = room(RoomType.DUO, RoomStatus.AVAILABLE);
		var in = java.time.LocalDate.now().plusDays(300);
		mvc.perform(postJson("/api/reservations", """
				{"guestId":"%s","roomType":"Duo","roomId":"%s","checkIn":"%s","checkOut":"%s","adults":1}"""
				.formatted(guestRecord("Live Folio").getId(), free.getId(), in, in.plusDays(1))).cookie(desk)).andExpect(status().isCreated());
		assertThat(financeStream.getResponse().getContentAsString()).contains("\"reservations\"").doesNotContain("\"guests\"");

		mvc.perform(get("/api/events")).andExpect(status().isUnauthorized());
	}

	@Test
	void guestsChooseHowTheyAreContacted() throws Exception {
		AppUser guest = user(Role.GUEST, false);
		Cookie me = session(guest);
		mvc.perform(get("/api/me/notification-prefs").cookie(me))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.booking.email").value(true))
			.andExpect(jsonPath("$.promos.email").value(false)); // no marketing consent yet

		mvc.perform(put("/api/me/notification-prefs").with(csrf()).cookie(me).contentType(MediaType.APPLICATION_JSON)
				.content("{\"booking\":{\"email\":false,\"sms\":true},\"promos\":{\"email\":true}}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.booking.email").value(false))
			.andExpect(jsonPath("$.promos.email").value(true));
		assertThat(guests.findById(guest.getGuestId()).orElseThrow().isMarketing()).as("promotions = marketing consent").isTrue();

		// The booking confirmation now goes by SMS, and shows in the guest's message history.
		room(RoomType.DUO, RoomStatus.AVAILABLE);
		LocalDate in = clock.today().plusDays(30);
		MvcResult booked = mvc.perform(postJson("/api/reservations", """
				{"roomType":"%s","checkIn":"%s","checkOut":"%s","adults":2}""".formatted(RoomType.DUO.wire(), in, in.plusDays(1))).cookie(me)).andReturn();
		assertThat(booked.getResponse().getStatus()).as(booked.getResponse().getContentAsString()).isEqualTo(201);
		OutboundMessage sent = messages.findAll().stream()
				.filter(m -> guest.getGuestId().equals(m.getGuestId())).findFirst().orElseThrow();
		assertThat(sent.getChannel()).isEqualTo(Channel.SMS);

		Cookie desk = session(user(Role.RECEPTIONIST, false));
		mvc.perform(get("/api/messages").param("guestId", guest.getGuestId().toString()).cookie(desk))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.items[0].template").value("booking-confirmation"))
			.andExpect(jsonPath("$.items[0].channel").value("sms"))
			.andExpect(jsonPath("$.items[0].body").isNotEmpty());
		String ref = read(booked, "$.ref");
		assertThat(notices(desk, "New web booking " + ref)).hasSize(1);

		mvc.perform(get("/api/guests/" + guest.getGuestId() + "/notification-prefs").cookie(desk))
			.andExpect(status().isOk()).andExpect(jsonPath("$.booking.sms").value(true));
		mvc.perform(get("/api/guests/" + guest.getGuestId() + "/notification-prefs").cookie(session(user(Role.HOUSEKEEPING, false))))
			.andExpect(status().isForbidden());
	}

	@Test
	void signInCodesNeverShowInTheMessageHistory() throws Exception {
		AppUser staff = user(Role.RECEPTIONIST, true);
		login(staff.getEmail(), PASSWORD);
		Cookie manager = session(user(Role.MANAGER, false));
		MvcResult r = mvc.perform(get("/api/messages").param("channel", "sms").param("size", "200").cookie(manager))
			.andExpect(status().isOk()).andReturn();
		List<Map<String, Object>> items = read(r, "$.items");
		assertThat(items).filteredOn(m -> "login-code".equals(m.get("template"))).isNotEmpty()
			.allSatisfy(m -> assertThat(m.get("body")).isNull());

		mvc.perform(get("/api/messaging/status").cookie(manager))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.channels[?(@.channel=='sms')].provider").value("log"))
			.andExpect(jsonPath("$.channels[?(@.channel=='whatsapp')].live").value(false));
		mvc.perform(get("/api/messages").cookie(session(user(Role.HOUSEKEEPING, false)))).andExpect(status().isForbidden());
		mvc.perform(get("/api/messaging/status").cookie(session(user(Role.GUEST, false)))).andExpect(status().isForbidden());
	}
}
