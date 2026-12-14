package ga.lephilo.smartstay.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MvcResult;

import ga.lephilo.smartstay.ApiTestSupport;
import ga.lephilo.smartstay.access.Role;
import ga.lephilo.smartstay.auth.AppUser;
import ga.lephilo.smartstay.auth.UserStatus;
import ga.lephilo.smartstay.common.HotelClock;
import ga.lephilo.smartstay.guests.Guest;
import ga.lephilo.smartstay.guests.IdType;
import jakarta.servlet.http.Cookie;

class SecurityTest extends ApiTestSupport {

	private static final String DEFAULTS = """
			{"sessionTimeoutMin":30,"lockAfter":5,"guestRetentionMonths":36,"anonymiseGuests":false,"chatRetentionMonths":6,"newDeviceAlerts":true}""";

	@Autowired
	JdbcClient jdbc;
	@Autowired
	HotelClock clock;
	@Autowired
	AnomalyService anomalies;
	@Autowired
	AccessService access;
	@Autowired
	RetentionService retention;
	@Autowired
	IdNumberEncryptor encryptor;
	@Autowired
	SecuritySettingsService settings;

	Cookie admin;

	@BeforeEach
	void anAdmin() throws Exception {
		admin = session(user(Role.ADMIN, false));
	}

	@AfterEach
	void defaults() throws Exception {
		anomalies.useClock(null);
		mvc.perform(put("/api/security/settings").with(csrf()).contentType(MediaType.APPLICATION_JSON).content(DEFAULTS).cookie(admin));
	}

	private MvcResult settings(String json, Cookie who) throws Exception {
		return mvc.perform(put("/api/security/settings").with(csrf()).contentType(MediaType.APPLICATION_JSON).content(json).cookie(who)).andReturn();
	}

	private int status(MvcResult r) {
		return r.getResponse().getStatus();
	}

	// ── Access requests and grants ───────────────────────────────────────────

	@Test
	void anApprovedGrantOpensTheModuleUntilItsLastDay() throws Exception {
		AppUser amina = user(Role.HOUSEKEEPING, false);
		Cookie hk = session(amina);
		assertThat(status(mvc.perform(get("/api/reservations").cookie(hk)).andReturn())).isEqualTo(403);

		MvcResult asked = mvc.perform(postJson("/api/access-requests", """
				{"module":"reservations","level":"view","reason":"Plan the cleaning","until":"%s"}""".formatted(clock.today().plusDays(1))).cookie(hk))
			.andReturn();
		assertThat(status(asked)).isEqualTo(201);
		String id = read(asked, "$.id");
		assertThat((String) read(asked, "$.roleLevel")).isEqualTo("none");
		// a second one for the same module waits for the first
		assertThat((String) read(mvc.perform(postJson("/api/access-requests", """
				{"module":"reservations","level":"edit","reason":"Again"}""").cookie(hk)).andReturn(), "$.code")).isEqualTo("request-exists");
		// only admins decide
		assertThat(status(mvc.perform(postJson("/api/access-requests/" + id + "/approve", "{}").cookie(hk)).andReturn())).isEqualTo(403);
		assertThat((List<String>) read(mvc.perform(get("/api/access-requests?status=pending").cookie(admin)).andReturn(), "$[*].id")).contains(id);

		MvcResult granted = mvc.perform(postJson("/api/access-requests/" + id + "/approve",
				"{\"until\":\"%s\"}".formatted(clock.today().plusDays(1))).cookie(admin)).andReturn();
		assertThat(status(granted)).isEqualTo(200);
		String grantId = read(granted, "$.id");
		assertThat(status(mvc.perform(get("/api/reservations").cookie(hk)).andReturn())).isEqualTo(200);
		assertThat(status(mvc.perform(postJson("/api/reservations", "{}").cookie(hk)).andReturn())).isEqualTo(403); // view only
		MvcResult me = mvc.perform(get("/api/auth/me").cookie(hk)).andReturn();
		assertThat((String) read(me, "$.permissions.reservations")).isEqualTo("view");
		assertThat((List<String>) read(me, "$.grants[*].module")).containsExactly("reservations");
		assertThat(jdbc.sql("SELECT count(*) FROM notice WHERE user_id = ?").param(amina.getId()).query(Long.class).single()).isEqualTo(1);
		assertThat(jdbc.sql("SELECT count(*) FROM audit_entry WHERE action = 'access.grant' AND target = ?").param(amina.getId().toString())
			.query(Long.class).single()).isEqualTo(1);

		// past its last day it no longer counts
		jdbc.sql("UPDATE access_grant SET until = ? WHERE id = ?::uuid").params(clock.today().minusDays(1), grantId).update();
		access.endExpired();
		assertThat(status(mvc.perform(get("/api/reservations").cookie(hk)).andReturn())).isEqualTo(403);
		assertThat(jdbc.sql("SELECT count(*) FROM notice WHERE user_id = ?").param(amina.getId()).query(Long.class).single()).isEqualTo(2);
		assertThat(access.endExpired()).isZero(); // told once
	}

	@Test
	void revokingAGrantEndsItAtOnce() throws Exception {
		Cookie hk = session(user(Role.HOUSEKEEPING, false));
		String id = read(mvc.perform(postJson("/api/access-requests", """
				{"module":"billing","level":"view","reason":"Evening check-outs"}""").cookie(hk)).andReturn(), "$.id");
		String grant = read(mvc.perform(postJson("/api/access-requests/" + id + "/approve", "{}").cookie(admin)).andReturn(), "$.id");
		assertThat(status(mvc.perform(get("/api/billing/folios").cookie(hk)).andReturn())).isEqualTo(200);
		assertThat((List<String>) read(mvc.perform(get("/api/access-grants").cookie(admin)).andReturn(), "$[*].id")).contains(grant);
		assertThat(status(mvc.perform(delete("/api/access-grants/" + grant).with(csrf()).cookie(admin)).andReturn())).isEqualTo(204);
		assertThat(status(mvc.perform(get("/api/billing/folios").cookie(hk)).andReturn())).isEqualTo(403);
	}

	@Test
	void requestsThatCantBeGranted() throws Exception {
		Cookie desk = session(user(Role.RECEPTIONIST, false));
		assertThat((String) read(mvc.perform(postJson("/api/access-requests", """
				{"module":"security","level":"view","reason":"Curious"}""").cookie(desk)).andReturn(), "$.code")).isEqualTo("cannot-request-security");
		assertThat((String) read(mvc.perform(postJson("/api/access-requests", """
				{"module":"billing","level":"edit","reason":"Already have it"}""").cookie(desk)).andReturn(), "$.code")).isEqualTo("already-allowed");
		assertThat(status(mvc.perform(postJson("/api/access-requests", """
				{"module":"billing","level":"view","reason":"x"}""").cookie(session(user(Role.GUEST, false)))).andReturn())).isEqualTo(403);
		// denied with a note, then withdrawn ones can't be decided
		String id = read(mvc.perform(postJson("/api/access-requests", """
				{"module":"forecasting","level":"view","reason":"Plan staff"}""").cookie(desk)).andReturn(), "$.id");
		assertThat(status(mvc.perform(postJson("/api/access-requests/" + id + "/deny", "{\"note\":\"Ask the manager\"}").cookie(admin)).andReturn()))
			.isEqualTo(204);
		assertThat((String) read(mvc.perform(get("/api/access-requests/mine").cookie(desk)).andReturn(), "$[0].status")).isEqualTo("denied");
		assertThat((String) read(mvc.perform(postJson("/api/access-requests/" + id + "/approve", "{}").cookie(admin)).andReturn(), "$.code"))
			.isEqualTo("request-decided");
	}

	// ── Settings, sessions, lockout ──────────────────────────────────────────

	@Test
	void onlyAdminsChangeSettingsAndValuesAreChecked() throws Exception {
		assertThat(status(settings(DEFAULTS, session(user(Role.MANAGER, false))))).isEqualTo(403);
		assertThat((String) read(settings(DEFAULTS.replace("\"lockAfter\":5", "\"lockAfter\":4"), admin), "$.code")).isEqualTo("invalid-setting");
		MvcResult ok = settings(DEFAULTS.replace("\"sessionTimeoutMin\":30", "\"sessionTimeoutMin\":15"), admin);
		assertThat((Integer) read(ok, "$.settings.sessionTimeoutMin")).isEqualTo(15);
		assertThat(jdbc.sql("SELECT count(*) FROM audit_entry WHERE action = 'security.settings' AND en LIKE '%30 min → 15 min%'").query(Long.class).single())
			.isPositive();
		// open sessions follow the new timeout
		assertThat(jdbc.sql("SELECT DISTINCT MAX_INACTIVE_INTERVAL FROM SPRING_SESSION").query(Integer.class).list()).containsExactly(900);
	}

	@Test
	void theLockoutFollowsTheSetting() throws Exception {
		settings(DEFAULTS.replace("\"lockAfter\":5", "\"lockAfter\":3"), admin);
		AppUser u = user(Role.RECEPTIONIST, false);
		for (int i = 0; i < 3; i++) {
			login(u.getEmail(), "wrong-password");
		}
		assertThat(users.findById(u.getId()).orElseThrow().getStatus()).isEqualTo(UserStatus.SUSPENDED);
		assertThat((List<String>) read(mvc.perform(get("/api/security/alerts").cookie(admin)).andReturn(), "$[?(@.userId == '" + u.getId() + "')].kind"))
			.contains("locked");
	}

	@Test
	void adminsSeeDevicesAndEndOne() throws Exception {
		AppUser u = user(Role.RECEPTIONIST, false);
		Cookie a = signIn(u, "Mozilla/5.0 (Macintosh; Intel Mac OS X 14_0) AppleWebKit/605.1.15 Chrome/131.0 Safari/537.36");
		Cookie b = signIn(u, "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 Version/18.0 Mobile Safari/604.1");
		MvcResult list = mvc.perform(get("/api/security/sessions").cookie(admin)).andReturn();
		String mine = "$[?(@.userId == '" + u.getId() + "')]";
		assertThat((List<String>) read(list, mine + ".device")).containsExactlyInAnyOrder("Chrome · macOS", "Safari · iPhone");
		String iphone = ((List<String>) read(list, mine + "[?(@.device == 'Safari · iPhone')].id")).getFirst();
		// the second device was new: an alert for admins
		assertThat((List<String>) read(mvc.perform(get("/api/security/alerts").cookie(admin)).andReturn(), "$[?(@.userId == '" + u.getId() + "')].kind"))
			.containsExactly("new-device");

		assertThat(status(mvc.perform(delete("/api/security/sessions/" + iphone).with(csrf()).cookie(admin)).andReturn())).isEqualTo(204);
		assertThat(status(mvc.perform(get("/api/auth/me").cookie(b)).andReturn())).isEqualTo(401);
		assertThat(status(mvc.perform(get("/api/auth/me").cookie(a)).andReturn())).isEqualTo(200);
		// not your own session
		String own = ((List<String>) read(mvc.perform(get("/api/security/sessions").cookie(admin)).andReturn(), "$[?(@.current == true)].id")).getFirst();
		assertThat((String) read(mvc.perform(delete("/api/security/sessions/" + own).with(csrf()).cookie(admin)).andReturn(), "$.code"))
			.isEqualTo("own-session");
		assertThat(status(mvc.perform(get("/api/security/sessions").cookie(session(user(Role.MANAGER, false)))).andReturn())).isEqualTo(403);
	}

	private Cookie signIn(AppUser u, String userAgent) throws Exception {
		return mvc.perform(postJson("/api/auth/login", "{\"email\":\"%s\",\"password\":\"%s\"}".formatted(u.getEmail(), PASSWORD))
			.header("User-Agent", userAgent)).andReturn().getResponse().getCookie(SESSION_COOKIE);
	}

	// ── Anomaly rules ────────────────────────────────────────────────────────

	@Test
	void aNightSignInRaisesOneAlertAndCanBeMarkedExpected() throws Exception {
		ZoneId zone = clock.zone();
		anomalies.useClock(Clock.fixed(ZonedDateTime.of(clock.today(), java.time.LocalTime.of(2, 10), zone).toInstant(), zone));
		AppUser u = user(Role.FINANCE, false);
		session(u);
		session(u);
		MvcResult alerts = mvc.perform(get("/api/security/alerts?status=open").cookie(admin)).andReturn();
		List<String> ids = read(alerts, "$[?(@.userId == '" + u.getId() + "' && @.kind == 'night-sign-in')].id");
		assertThat(ids).hasSize(1);
		assertThat(status(mvc.perform(postJson("/api/security/alerts/" + ids.getFirst() + "/expected", "{\"note\":\"Night audit\"}").cookie(admin))
			.andReturn())).isEqualTo(204);
		assertThat((List<String>) read(mvc.perform(get("/api/security/alerts?status=expected").cookie(admin)).andReturn(), "$[*].id"))
			.contains(ids.getFirst());
		assertThat(jdbc.sql("SELECT count(*) FROM audit_entry WHERE action = 'security.alert.expected' AND target = ?").param(ids.getFirst())
			.query(Long.class).single()).isEqualTo(1);
	}

	@Test
	void wrongSignInCodesAndManyIdRevealsRaiseAlerts() throws Exception {
		AppUser u = user(Role.RECEPTIONIST, true);
		String challenge = read(login(u.getEmail(), PASSWORD), "$.challenge.challengeId");
		for (int i = 0; i < 3; i++) {
			mvc.perform(postJson("/api/auth/mfa", "{\"challengeId\":\"%s\",\"code\":\"000000\"}".formatted(challenge)));
		}
		Cookie desk = session(user(Role.RECEPTIONIST, false));
		Guest g = guestRecord("Reveal Many");
		g.setIdType(IdType.CNI);
		g.setIdNumber("GA-123456");
		guests.save(g);
		for (int i = 0; i < 6; i++) {
			mvc.perform(postJson("/api/guests/" + g.getId() + "/reveal-id", "{}").cookie(desk));
		}
		List<Map<String, Object>> alerts = read(mvc.perform(get("/api/security/alerts").cookie(admin)).andReturn(), "$[*]");
		assertThat(alerts).anySatisfy(a -> assertThat(a).containsEntry("kind", "mfa-codes").containsEntry("userId", u.getId().toString()));
		assertThat(alerts).anySatisfy(a -> assertThat(a.get("kind")).isEqualTo("id-reveals"));
	}

	// ── Encryption, retention, audit export ──────────────────────────────────

	@Test
	void idNumbersAreEncryptedAtRest() throws Exception {
		Guest g = guestRecord("Cipher Test");
		g.setIdType(IdType.PASSPORT);
		g.setIdNumber("P-9988776");
		guests.save(g);
		String stored = jdbc.sql("SELECT id_number FROM guest WHERE id = ?").param(g.getId()).query(String.class).single();
		assertThat(stored).startsWith("v1:").doesNotContain("9988776");
		Cookie desk = session(user(Role.RECEPTIONIST, false));
		assertThat((String) read(mvc.perform(postJson("/api/guests/" + g.getId() + "/reveal-id", "{}").cookie(desk)).andReturn(), "$.idNumber"))
			.isEqualTo("P-9988776");

		// a value written before encryption existed is converted once
		jdbc.sql("UPDATE guest SET id_number = 'OLD-111' WHERE id = ?").param(g.getId()).update();
		assertThat(encryptor.encryptPlain()).isEqualTo(1);
		assertThat(encryptor.encryptPlain()).isZero();
		assertThat(guests.findById(g.getId()).orElseThrow().getIdNumber()).isEqualTo("OLD-111");
		assertThat((Number) read(mvc.perform(get("/api/security/status").cookie(admin)).andReturn(), "$.plainIdNumbers")).isEqualTo(0);
	}

	@Test
	void oldGuestsAreAnonymisedOnlyWhenTheSwitchIsOn() throws Exception {
		Guest old = guestRecord("Ancient Guest");
		old.setIdType(IdType.CNI);
		old.setIdNumber("CNI-1");
		guests.save(old);
		jdbc.sql("UPDATE guest SET created_at = now() - interval '40 months' WHERE id = ?").param(old.getId()).update();
		Guest booked = guestRecord("Old But Booked");
		jdbc.sql("UPDATE guest SET created_at = now() - interval '40 months' WHERE id = ?").param(booked.getId()).update();
		Cookie desk = session(user(Role.RECEPTIONIST, false));
		LocalDate in = clock.today().plusDays(300);
		var room = room(ga.lephilo.smartstay.rooms.RoomType.DUO, ga.lephilo.smartstay.rooms.RoomStatus.AVAILABLE);
		assertThat(status(mvc.perform(postJson("/api/reservations", """
				{"guestId":"%s","roomType":"Duo","roomId":"%s","checkIn":"%s","checkOut":"%s","adults":2}"""
				.formatted(booked.getId(), room.getId(), in, in.plusDays(1))).cookie(desk)).andReturn())).isEqualTo(201);

		assertThat(retention.anonymiseDue()).isZero(); // off by default
		assertThat(guests.findById(old.getId()).orElseThrow().getName()).isEqualTo("Ancient Guest");
		assertThat((Number) read(mvc.perform(get("/api/security/settings").cookie(admin)).andReturn(), "$.anonymiseDue")).isNotEqualTo(0);

		settings(DEFAULTS.replace("\"anonymiseGuests\":false", "\"anonymiseGuests\":true"), admin);
		assertThat(retention.anonymiseDue()).isPositive();
		Guest after = guests.findById(old.getId()).orElseThrow();
		assertThat(after.getName()).isEqualTo(RetentionService.ANONYMISED);
		assertThat(after.getEmail()).isNull();
		assertThat(after.getIdNumber()).isNull();
		assertThat(guests.findById(booked.getId()).orElseThrow().getName()).isEqualTo("Old But Booked");
		assertThat(jdbc.sql("SELECT count(*) FROM audit_entry WHERE action = 'guest.anonymise'").query(Long.class).single()).isPositive();
	}

	@Test
	void theAuditLogExportsEveryMatchingRow() throws Exception {
		MvcResult csv = mvc.perform(get("/api/audit/export.csv?cat=settings").cookie(admin)).andReturn();
		assertThat(status(csv)).isEqualTo(200);
		String body = csv.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
		assertThat(body).contains("time,actor,role,category,action").doesNotContain("\"auth\"");
		assertThat(jdbc.sql("SELECT count(*) FROM audit_entry WHERE action = 'audit.export'").query(Long.class).single()).isPositive();
		assertThat(status(mvc.perform(get("/api/audit/export.csv").cookie(session(user(Role.MANAGER, false)))).andReturn())).isEqualTo(403);
	}
}
