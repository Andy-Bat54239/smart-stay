package ga.lephilo.smartstay.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import ga.lephilo.smartstay.ApiTestSupport;
import ga.lephilo.smartstay.access.Role;
import ga.lephilo.smartstay.auth.AppUser;
import ga.lephilo.smartstay.common.HotelClock;
import ga.lephilo.smartstay.rooms.RoomStatus;
import ga.lephilo.smartstay.rooms.RoomType;
import jakarta.servlet.http.Cookie;

class AssistantTest extends ApiTestSupport {

	@Autowired
	StubAssistantClient stub;
	@Autowired
	ToolTokens tokens;
	@Autowired
	JdbcClient jdbc;
	@Autowired
	HotelClock clock;

	@BeforeEach
	void reset() {
		stub.reset();
	}

	// ── Helpers ──────────────────────────────────────────────────────────────

	private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder b, Cookie who) {
		return who == null ? b : b.cookie(who);
	}

	private String start(Cookie who) throws Exception {
		MvcResult r = mvc.perform(as(postJson("/api/assistant/conversations", "{\"lang\":\"fr\"}"), who)).andExpect(status().isOk()).andReturn();
		return read(r, "$.id");
	}

	private String[] startVisitor() throws Exception {
		MvcResult r = mvc.perform(postJson("/api/assistant/conversations", "{\"lang\":\"en\"}").with(req -> {
			req.setRemoteAddr("10.9." + ThreadLocalRandom.current().nextInt(255) + "." + ThreadLocalRandom.current().nextInt(255));
			return req;
		})).andExpect(status().isOk()).andReturn();
		return new String[] { read(r, "$.id"), read(r, "$.key") };
	}

	/** Sends a message and returns the whole event stream. */
	private String send(String id, Cookie who, String key, String text) throws Exception {
		MockHttpServletRequestBuilder b = as(post("/api/assistant/conversations/" + id + "/messages").with(csrf())
			.contentType(MediaType.APPLICATION_JSON).content("{\"text\":\"" + text + "\",\"lang\":\"fr\"}"), who);
		if (key != null) {
			b = b.header("X-Visitor-Key", key);
		}
		MvcResult started = mvc.perform(b).andExpect(request().asyncStarted()).andReturn();
		return mvc.perform(asyncDispatch(started)).andReturn().getResponse().getContentAsString();
	}

	private MvcResult tool(String token, String name, String json) throws Exception {
		return mvc.perform(post("/internal/assistant/tools/" + name).header("X-Assistant-Token", token)
			.contentType(MediaType.APPLICATION_JSON).content(json)).andReturn();
	}

	private String grant(AppUser u, String conversationId, Audience audience) {
		return tokens.mint(UUID.fromString(conversationId), audience, u == null ? null : u.toSessionUser(), "en");
	}

	private String stayJson(LocalDate in, int nights, String type) {
		return "{\"roomType\":\"%s\",\"checkIn\":\"%s\",\"checkOut\":\"%s\",\"adults\":1,\"addOns\":[],\"note\":\"\"}"
			.formatted(type, in, in.plusDays(nights));
	}

	private LocalDate farDay() {
		return clock.today().plusDays(400 + ThreadLocalRandom.current().nextInt(3000));
	}

	private int count(String sql, Object... params) {
		return jdbc.sql(sql).params(params).query(Integer.class).single();
	}

	// ── Conversations ────────────────────────────────────────────────────────

	@Test
	void visitorChatsWithTheirKeyOnly() throws Exception {
		String[] v = startVisitor();
		String stream = send(v[0], null, v[1], "Bonjour");
		assertThat(stream).contains("event:text").contains("Bonjour !").contains("event:done");

		mvc.perform(get("/api/assistant/conversations/" + v[0]).header("X-Visitor-Key", v[1]))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.messages.length()").value(2))
			.andExpect(jsonPath("$.messages[0].author").value("person"))
			.andExpect(jsonPath("$.messages[1].author").value("ai"))
			.andExpect(jsonPath("$.audience").value("visitor"));
		mvc.perform(get("/api/assistant/conversations/" + v[0])).andExpect(status().isNotFound());
		mvc.perform(get("/api/assistant/conversations/" + v[0]).header("X-Visitor-Key", "wrong")).andExpect(status().isNotFound());

		var req = stub.requests.getLast();
		assertThat(req.audience()).isEqualTo("visitor");
		assertThat(req.modules()).isEmpty();
		assertThat(req.faq()).isNotEmpty();
		assertThat(req.toolToken()).isNotBlank();
		assertThat(tokens.find(req.toolToken())).isEmpty(); // revoked when the turn ended
	}

	@Test
	void historyAndAudiencePerRole() throws Exception {
		AppUser guest = user(Role.GUEST, false);
		Cookie g = session(guest);
		String id = start(g);
		send(id, g, null, "Une chambre ?");
		send(id, g, null, "Et pour deux ?");
		var req = stub.requests.getLast();
		assertThat(req.audience()).isEqualTo("guest");
		assertThat(req.history()).hasSize(2); // the first question and Philo's reply; the new message goes separately
		assertThat(req.history().get(0).get("role")).isEqualTo("user");
		assertThat(req.history().get(1).get("role")).isEqualTo("assistant");
		assertThat(req.message()).isEqualTo("Et pour deux ?");
		mvc.perform(get("/api/assistant/conversations/current").cookie(g)).andExpect(jsonPath("$.id").value(id));

		Cookie hk = session(user(Role.HOUSEKEEPING, false));
		send(start(hk), hk, null, "Chambre 102 ?");
		var staffReq = stub.requests.getLast();
		assertThat(staffReq.audience()).isEqualTo("staff");
		assertThat(staffReq.modules()).contains("rooms", "housekeeping").doesNotContain("billing", "reservations");

		// another guest can't read or write this conversation
		Cookie other = session(user(Role.GUEST, false));
		mvc.perform(get("/api/assistant/conversations/" + id).cookie(other)).andExpect(status().isNotFound());
		mvc.perform(post("/api/assistant/conversations/" + id + "/messages").with(csrf()).cookie(other)
			.contentType(MediaType.APPLICATION_JSON).content("{\"text\":\"hi\"}")).andExpect(status().isNotFound());
	}

	@Test
	void serviceDownGivesTheOfflineAnswerAndStoresNoReply() throws Exception {
		String[] v = startVisitor();
		stub.down = true;
		assertThat(send(v[0], null, v[1], "Hello")).contains("event:error").contains("assistant-offline");
		assertThat(count("SELECT count(*) FROM assistant_message WHERE conversation_id = ? AND author = 'AI'", UUID.fromString(v[0]))).isZero();
	}

	@Test
	void messagesAreCheckedAndVisitorsLimited() throws Exception {
		String[] v = startVisitor();
		String tooLong = "x".repeat(1001);
		mvc.perform(post("/api/assistant/conversations/" + v[0] + "/messages").with(csrf()).header("X-Visitor-Key", v[1])
			.contentType(MediaType.APPLICATION_JSON).content("{\"text\":\"" + tooLong + "\"}"))
			.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("message-too-long"));

		int sent = 0;
		int status = 200;
		while (status == 200 && sent < 30) {
			MvcResult r = mvc.perform(post("/api/assistant/conversations/" + v[0] + "/messages").with(csrf()).header("X-Visitor-Key", v[1])
				.with(req -> {
					req.setRemoteAddr("10.250.0.7");
					return req;
				})
				.contentType(MediaType.APPLICATION_JSON).content("{\"text\":\"hi\"}")).andReturn();
			status = r.getResponse().getStatus();
			if (status == 200) {
				mvc.perform(asyncDispatch(r));
				sent++;
			}
		}
		assertThat(sent).isEqualTo(20);
		assertThat(status).isEqualTo(429);
	}

	@Test
	void dailyLimitTurnsTheAssistantOffline() throws Exception {
		String[] v = startVisitor();
		UUID conv = UUID.fromString(v[0]);
		jdbc.sql("""
				INSERT INTO assistant_message (id, conversation_id, author, text)
				SELECT gen_random_uuid(), ?, 'AI', 'x' FROM generate_series(1, 500)""").params(conv).update();
		try {
			assertThat(send(v[0], null, v[1], "Hello")).contains("assistant-offline");
			assertThat(stub.requests).isEmpty();
		}
		finally {
			jdbc.sql("DELETE FROM assistant_conversation WHERE id = ?").params(conv).update();
		}
	}

	// ── Tools ────────────────────────────────────────────────────────────────

	@Test
	void toolsNeedAValidTokenAndRunAsThePerson() throws Exception {
		assertThat(tool("nope", "check_availability", "{}").getResponse().getStatus()).isEqualTo(401);

		String[] v = startVisitor();
		String visitor = grant(null, v[0], Audience.VISITOR);
		LocalDate day = farDay();
		room(RoomType.DUO, RoomStatus.AVAILABLE);
		MvcResult ok = tool(visitor, "check_availability", "{\"checkIn\":\"%s\",\"checkOut\":\"%s\",\"adults\":2}".formatted(day, day.plusDays(2)));
		assertThat(ok.getResponse().getStatus()).isEqualTo(200);
		assertThat((Integer) read(ok, "$.result.nights")).isEqualTo(2);
		assertThat(tool(visitor, "my_bookings", "{}").getResponse().getStatus()).isEqualTo(403);
		assertThat(tool(visitor, "rooms_status", "{}").getResponse().getStatus()).isEqualTo(403);

		MvcResult past = tool(visitor, "quote", stayJson(clock.today().minusDays(3), 1, "Duo"));
		assertThat(past.getResponse().getStatus()).isEqualTo(400);
		assertThat((String) read(past, "$.detail")).contains("past");

		// a housekeeper's copilot sees rooms but not bookings or balances
		AppUser hk = user(Role.HOUSEKEEPING, false);
		String staff = grant(hk, start(session(hk)), Audience.STAFF);
		assertThat(tool(staff, "rooms_status", "{}").getResponse().getStatus()).isEqualTo(200);
		assertThat(tool(staff, "outstanding_balances", "{}").getResponse().getStatus()).isEqualTo(403);
		assertThat(tool(staff, "find_guest", "{\"name\":\"Jean\"}").getResponse().getStatus()).isEqualTo(403);

		// from outside the machine / private network, nothing
		MvcResult outside = mvc.perform(post("/internal/assistant/tools/check_availability").header("X-Assistant-Token", visitor)
			.with(req -> {
				req.setRemoteAddr("8.8.8.8");
				return req;
			}).contentType(MediaType.APPLICATION_JSON).content("{}")).andReturn();
		assertThat(outside.getResponse().getStatus()).isEqualTo(403);
	}

	@Test
	void aProposalBooksExactlyOnceForItsGuest() throws Exception {
		AppUser alice = user(Role.GUEST, false);
		Cookie a = session(alice);
		String conv = start(a);
		String token = grant(alice, conv, Audience.GUEST);
		room(RoomType.VIP, RoomStatus.AVAILABLE);
		LocalDate day = farDay();

		MvcResult proposed = tool(token, "propose_booking", stayJson(day, 2, "VIP"));
		assertThat(proposed.getResponse().getStatus()).isEqualTo(200);
		String proposal = read(proposed, "$.card.id");
		assertThat((String) read(proposed, "$.card.kind")).isEqualTo("booking");
		assertThat(count("SELECT count(*) FROM reservation WHERE guest_id = ?", alice.getGuestId())).isZero(); // nothing booked yet

		Cookie bob = session(user(Role.GUEST, false));
		mvc.perform(post("/api/assistant/proposals/" + proposal + "/confirm").with(csrf()).cookie(bob)).andExpect(status().isNotFound());

		MvcResult booked = mvc.perform(post("/api/assistant/proposals/" + proposal + "/confirm").with(csrf()).cookie(a))
			.andExpect(status().isOk()).andReturn();
		String ref = read(booked, "$.ref");
		mvc.perform(post("/api/assistant/proposals/" + proposal + "/confirm").with(csrf()).cookie(a))
			.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("proposal-used"));
		assertThat(count("SELECT count(*) FROM reservation WHERE guest_id = ?", alice.getGuestId())).isEqualTo(1);
		assertThat(count("SELECT count(*) FROM audit_entry WHERE action = 'reservation.create' AND target = ?", ref)).isEqualTo(1);

		// the transcript shows it as booked; my_bookings sees it, another guest's token doesn't
		mvc.perform(get("/api/assistant/conversations/" + conv).cookie(a))
			.andExpect(jsonPath("$.proposals['" + proposal + "'].state").value("booked"))
			.andExpect(jsonPath("$.proposals['" + proposal + "'].ref").value(ref));
		MvcResult mine = tool(token, "my_bookings", "{}");
		assertThat((List<String>) read(mine, "$.result[*].ref")).containsExactly(ref);
		AppUser carol = user(Role.GUEST, false);
		String carolToken = grant(carol, start(session(carol)), Audience.GUEST);
		assertThat((List<String>) read(tool(carolToken, "my_bookings", "{}"), "$.result[*].ref")).isEmpty();
		MvcResult steal = tool(carolToken, "propose_cancellation", "{\"ref\":\"" + ref + "\"}");
		assertThat(steal.getResponse().getStatus()).isEqualTo(404);

		// cancelling goes through a proposal too
		String cancel = read(tool(token, "propose_cancellation", "{\"ref\":\"" + ref.toLowerCase() + "\"}"), "$.card.id");
		mvc.perform(post("/api/assistant/proposals/" + cancel + "/confirm").with(csrf()).cookie(a))
			.andExpect(status().isOk()).andExpect(jsonPath("$.status").value("cancelled"));
	}

	@Test
	void anExpiredProposalIsRefused() throws Exception {
		AppUser alice = user(Role.GUEST, false);
		Cookie a = session(alice);
		String token = grant(alice, start(a), Audience.GUEST);
		room(RoomType.SOLO, RoomStatus.AVAILABLE);
		String proposal = read(tool(token, "propose_booking", stayJson(farDay(), 1, "Solo")), "$.card.id");
		jdbc.sql("UPDATE assistant_proposal SET expires_at = now() - interval '1 minute' WHERE id = ?").params(UUID.fromString(proposal)).update();
		mvc.perform(post("/api/assistant/proposals/" + proposal + "/confirm").with(csrf()).cookie(a))
			.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("proposal-expired"));
	}

	// ── Escalation and takeover ──────────────────────────────────────────────

	@Test
	void theReceptionTakesOverAndPhiloStaysQuiet() throws Exception {
		AppUser guest = user(Role.GUEST, false);
		Cookie g = session(guest);
		String id = start(g);
		send(id, g, null, "Bonjour");
		int before = count("SELECT count(*) FROM notice WHERE en LIKE 'Chat needs a person%'");

		mvc.perform(post("/api/assistant/conversations/" + id + "/escalate").with(csrf()).cookie(g))
			.andExpect(status().isOk()).andExpect(jsonPath("$.status").value("waiting"));
		assertThat(count("SELECT count(*) FROM notice WHERE en LIKE 'Chat needs a person%'")).isEqualTo(before + 1);

		stub.requests.clear();
		assertThat(send(id, g, null, "Il y a quelqu'un ?")).contains("event:queued").contains("waiting");
		assertThat(stub.requests).isEmpty();

		Cookie hk = session(user(Role.HOUSEKEEPING, false));
		mvc.perform(post("/api/assistant/conversations/" + id + "/take").with(csrf()).cookie(hk)).andExpect(status().isForbidden());
		mvc.perform(get("/api/assistant/inbox").cookie(g)).andExpect(status().isForbidden());

		AppUser marc = user(Role.RECEPTIONIST, false);
		Cookie r = session(marc);
		mvc.perform(get("/api/assistant/inbox").cookie(r)).andExpect(jsonPath("$[?(@.id == '" + id + "')].status").value("waiting"));
		mvc.perform(postJson("/api/assistant/conversations/" + id + "/reply", "{\"text\":\"Oui, je suis là.\"}").cookie(r))
			.andExpect(status().isOk()).andExpect(jsonPath("$.status").value("staff"));
		Cookie other = session(user(Role.RECEPTIONIST, false));
		mvc.perform(post("/api/assistant/conversations/" + id + "/take").with(csrf()).cookie(other))
			.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("conversation-taken"));

		assertThat(send(id, g, null, "Merci")).contains("event:queued");
		assertThat(stub.requests).isEmpty();
		mvc.perform(get("/api/assistant/conversations/" + id).cookie(g))
			.andExpect(jsonPath("$.messages[?(@.author == 'staff')].text").value("Oui, je suis là."));

		mvc.perform(post("/api/assistant/conversations/" + id + "/release").with(csrf()).cookie(r))
			.andExpect(jsonPath("$.status").value("ai"));
		send(id, g, null, "Et le petit-déjeuner ?");
		assertThat(stub.requests).hasSize(1);
		// the staff reply reaches Claude as a note
		assertThat(stub.requests.getFirst().history().toString()).contains("from the reception replied in this chat");
		assertThat(count("SELECT count(*) FROM audit_entry WHERE action IN ('assistant.take', 'assistant.reply', 'assistant.release') AND target = ?", id))
			.isEqualTo(3);
	}

	@Test
	void ratingsOnlyOnPhilosRepliesByTheOwner() throws Exception {
		String[] v = startVisitor();
		send(v[0], null, v[1], "Hi");
		MvcResult c = mvc.perform(get("/api/assistant/conversations/" + v[0]).header("X-Visitor-Key", v[1])).andReturn();
		String ai = read(c, "$.messages[1].id");
		String person = read(c, "$.messages[0].id");
		mvc.perform(postJson("/api/assistant/messages/" + ai + "/rating", "{\"value\":1}")).andExpect(status().isNotFound());
		mvc.perform(postJson("/api/assistant/messages/" + person + "/rating", "{\"value\":1}").header("X-Visitor-Key", v[1]))
			.andExpect(status().isNotFound());
		mvc.perform(postJson("/api/assistant/messages/" + ai + "/rating", "{\"value\":-1}").header("X-Visitor-Key", v[1]))
			.andExpect(status().isNoContent());
		mvc.perform(get("/api/assistant/conversations/" + v[0]).header("X-Visitor-Key", v[1]))
			.andExpect(jsonPath("$.messages[1].rating").value(-1));
	}

	// ── FAQ and stats ────────────────────────────────────────────────────────

	@Test
	void faqIsEditedByStaffAndAudited() throws Exception {
		Cookie guest = session(user(Role.GUEST, false));
		Cookie manager = session(user(Role.MANAGER, false));
		String body = "{\"questionEn\":\"Pets?\",\"answerEn\":\"Small pets are welcome.\",\"questionFr\":\"Animaux ?\",\"answerFr\":\"Les petits animaux sont acceptés.\"}";
		mvc.perform(postJson("/api/assistant/faq", body).cookie(guest)).andExpect(status().isForbidden());
		mvc.perform(postJson("/api/assistant/faq", "{\"questionEn\":\"Pets?\"}").cookie(manager))
			.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("faq-incomplete"));
		MvcResult added = mvc.perform(postJson("/api/assistant/faq", body).cookie(manager)).andExpect(status().isOk()).andReturn();
		String id = read(added, "$.id");
		assertThat(count("SELECT count(*) FROM audit_entry WHERE action = 'assistant.faq.add' AND target = ?", id)).isEqualTo(1);

		// the next turn sends it to Claude
		String[] v = startVisitor();
		send(v[0], null, v[1], "Pets?");
		assertThat(stub.requests.getLast().faq()).extracting(AssistantClient.FaqItem::questionEn).contains("Pets?");

		mvc.perform(get("/api/assistant/stats").cookie(manager)).andExpect(status().isOk()).andExpect(jsonPath("$.days").value(7));
		mvc.perform(get("/api/assistant/stats").cookie(guest)).andExpect(status().isForbidden());
		mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/assistant/faq/" + id).with(csrf()).cookie(manager))
			.andExpect(status().isNoContent());
	}

	@Test
	void unansweredQuestionsAreNotedByTheTool() throws Exception {
		String[] v = startVisitor();
		String token = grant(null, v[0], Audience.VISITOR);
		assertThat(tool(token, "note_unanswered", "{\"question\":\"Is there a gym?\"}").getResponse().getStatus()).isEqualTo(200);
		Cookie manager = session(user(Role.MANAGER, false));
		MvcResult list = mvc.perform(get("/api/assistant/unanswered").cookie(manager)).andExpect(status().isOk()).andReturn();
		assertThat((List<String>) read(list, "$[*].question")).contains("Is there a gym?");
		@SuppressWarnings("unchecked")
		List<Map<String, Object>> rows = read(list, "$[?(@.question == 'Is there a gym?')]");
		mvc.perform(post("/api/assistant/unanswered/" + rows.getFirst().get("id") + "/resolve").with(csrf()).cookie(manager))
			.andExpect(status().isNoContent());
	}
}
