package ga.lephilo.smartstay.loyalty;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MvcResult;

import ga.lephilo.smartstay.ApiTestSupport;
import ga.lephilo.smartstay.access.Role;
import ga.lephilo.smartstay.audit.AuditEntryRepository;
import ga.lephilo.smartstay.common.HotelClock;
import ga.lephilo.smartstay.guests.Guest;
import ga.lephilo.smartstay.rooms.RoomStatus;
import ga.lephilo.smartstay.rooms.RoomType;
import jakarta.servlet.http.Cookie;

class LoyaltyTest extends ApiTestSupport {

	@Autowired
	HotelClock clock;
	@Autowired
	AuditEntryRepository audit;
	@Autowired
	JdbcClient jdbc;

	Cookie desk;
	Guest guest;

	@BeforeEach
	void aGuest() throws Exception {
		desk = session(user(Role.RECEPTIONIST, false));
		guest = guestRecord("Points Guest");
	}

	private MvcResult status(String id, String status) throws Exception {
		return mvc.perform(postJson("/api/reservations/" + id + "/status", "{\"status\":\"" + status + "\"}").cookie(desk)).andReturn();
	}

	private int balance() {
		return jdbc.sql("SELECT loyalty FROM guest WHERE id = ?").param(guest.getId()).query(Integer.class).single();
	}

	private int historyTotal() {
		return jdbc.sql("SELECT coalesce(sum(points), 0) FROM loyalty_entry WHERE guest_id = ?").param(guest.getId()).query(Integer.class).single();
	}

	@Test
	void checkingOutEarnsPointsOnceFromTheStayBeforeTax() throws Exception {
		var room = room(RoomType.DUO, RoomStatus.AVAILABLE);
		LocalDate today = clock.today();
		MvcResult b = mvc.perform(postJson("/api/reservations", """
				{"guestId":"%s","roomType":"Duo","roomId":"%s","checkIn":"%s","checkOut":"%s","adults":2}"""
				.formatted(guest.getId(), room.getId(), today, today.plusDays(2))).cookie(desk)).andReturn();
		String id = read(b, "$.id");
		long subtotal = ((Number) read(mvc.perform(get("/api/reservations/" + id + "/folio").cookie(desk)).andReturn(), "$.subtotal")).longValue();

		assertThat(status(id, "checked-in").getResponse().getStatus()).isEqualTo(200);
		assertThat(status(id, "checked-out").getResponse().getStatus()).isEqualTo(200);
		assertThat(balance()).isEqualTo((int) (subtotal / 1000));
		int earned = balance();
		status(id, "checked-out"); // a repeat is a no-op
		assertThat(balance()).isEqualTo(earned).isEqualTo(historyTotal());

		MvcResult h = mvc.perform(get("/api/guests/" + guest.getId() + "/loyalty").cookie(desk)).andReturn();
		assertThat(((Number) read(h, "$.balance")).intValue()).isEqualTo(balance());
		assertThat((List<String>) read(h, "$.entries[*].kind")).containsExactly("stay");
		assertThat((String) read(h, "$.entries[0].ref")).isEqualTo(read(b, "$.ref"));
	}

	@Test
	void goodwillNeedsAReasonAndIsAudited() throws Exception {
		assertThat((String) read(mvc.perform(postJson("/api/guests/" + guest.getId() + "/loyalty", "{\"points\":250,\"note\":\" \"}").cookie(desk)).andReturn(),
				"$.code")).isEqualTo("points-reason-required");
		assertThat((String) read(mvc.perform(postJson("/api/guests/" + guest.getId() + "/loyalty", "{\"points\":5000,\"note\":\"Too many\"}").cookie(desk)).andReturn(),
				"$.code")).isEqualTo("invalid-points");
		MvcResult ok = mvc.perform(postJson("/api/guests/" + guest.getId() + "/loyalty", "{\"points\":250,\"note\":\"Noisy room\"}").cookie(desk)).andReturn();
		assertThat(ok.getResponse().getStatus()).isEqualTo(200);
		assertThat(((Number) read(ok, "$.balance")).intValue()).isEqualTo(250);
		assertThat((String) read(ok, "$.entries[0].note")).isEqualTo("Noisy room");
		assertThat(balance()).isEqualTo(historyTotal());
		assertThat(audit.findAll()).anyMatch(e -> "guest.loyalty.goodwill".equals(e.getAction()) && e.getEn().contains("Noisy room"));

		// finance can't see the guest directory, so neither the points
		Cookie finance = session(user(Role.FINANCE, false));
		assertThat(mvc.perform(postJson("/api/guests/" + guest.getId() + "/loyalty", "{\"points\":10,\"note\":\"x\"}").cookie(finance)).andReturn()
				.getResponse().getStatus()).isEqualTo(403);
	}

	@Test
	void guestsReadTheirOwnHistory() throws Exception {
		var me = user(Role.GUEST, false);
		jdbc.sql("UPDATE app_user SET guest_id = ? WHERE id = ?").params(guest.getId(), me.getId()).update();
		mvc.perform(postJson("/api/guests/" + guest.getId() + "/loyalty", "{\"points\":40,\"note\":\"Birthday\"}").cookie(desk)).andReturn();
		MvcResult mine = mvc.perform(get("/api/me/loyalty").cookie(session(me))).andReturn();
		assertThat(mine.getResponse().getStatus()).isEqualTo(200);
		assertThat(((Number) read(mine, "$.balance")).intValue()).isEqualTo(40);
		assertThat(mvc.perform(get("/api/guests/" + guest.getId() + "/loyalty").cookie(session(me))).andReturn().getResponse().getStatus()).isEqualTo(403);
		assertThat(mvc.perform(get("/api/me/loyalty").cookie(desk)).andReturn().getResponse().getStatus()).isEqualTo(403);
	}
}
