package ga.lephilo.smartstay.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MvcResult;

import ga.lephilo.smartstay.ApiTestSupport;
import ga.lephilo.smartstay.access.Role;
import ga.lephilo.smartstay.audit.AuditEntryRepository;
import ga.lephilo.smartstay.audit.Risk;
import jakarta.servlet.http.Cookie;

class AuthFlowTest extends ApiTestSupport {

	@Autowired
	AuditEntryRepository audit;

	@Test
	void guestSignsInWithPasswordOnly() throws Exception {
		AppUser guest = user(Role.GUEST, false);
		MvcResult r = login(guest.getEmail(), PASSWORD);

		assertThat(r.getResponse().getStatus()).isEqualTo(200);
		assertThat((String) read(r, "$.status")).isEqualTo("signed-in");
		assertThat((String) read(r, "$.user.role")).isEqualTo("guest");
		assertThat((String) read(r, "$.user.permissions.reservations")).isEqualTo("edit");
		assertThat((String) read(r, "$.user.permissions.security")).isEqualTo("none");

		Cookie session = r.getResponse().getCookie(SESSION_COOKIE);
		mvc.perform(get("/api/auth/me").cookie(session))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.email").value(guest.getEmail()))
			.andExpect(jsonPath("$.guestId").value(guest.getGuestId().toString()));
	}

	@Test
	void staffWithMfaNeedTheSmsCode() throws Exception {
		AppUser marc = user(Role.RECEPTIONIST, true);
		MvcResult r = login(marc.getEmail(), PASSWORD);

		assertThat((String) read(r, "$.status")).isEqualTo("mfa");
		assertThat((String) read(r, "$.challenge.channel")).isEqualTo("sms");
		assertThat((String) read(r, "$.challenge.destination")).startsWith("•• ");
		assertThat(r.getResponse().getCookie(SESSION_COOKIE)).isNull();
		String challengeId = read(r, "$.challenge.challengeId");

		String code = lastCode(marc.getPhone());
		String wrong = code.equals("000000") ? "111111" : "000000";
		mvc.perform(postJson("/api/auth/mfa", "{\"challengeId\":\"%s\",\"code\":\"%s\"}".formatted(challengeId, wrong)))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("invalid-code"));

		MvcResult ok = mvc.perform(postJson("/api/auth/mfa", "{\"challengeId\":\"%s\",\"code\":\"%s\"}".formatted(challengeId, code)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.role").value("receptionist"))
			.andReturn();

		mvc.perform(get("/api/auth/me").cookie(ok.getResponse().getCookie(SESSION_COOKIE)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.name").value(marc.getName()));
		assertThat(users.findById(marc.getId()).orElseThrow().getLastLogin()).isNotNull();
	}

	@Test
	void aCodeWorksOnlyOnce() throws Exception {
		AppUser u = user(Role.MANAGER, true);
		String challengeId = read(login(u.getEmail(), PASSWORD), "$.challenge.challengeId");
		String body = "{\"challengeId\":\"%s\",\"code\":\"%s\"}".formatted(challengeId, lastCode(u.getPhone()));

		mvc.perform(postJson("/api/auth/mfa", body)).andExpect(status().isOk());
		mvc.perform(postJson("/api/auth/mfa", body))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("code-expired"));
	}

	@Test
	void fiveWrongCodesBurnTheChallenge() throws Exception {
		AppUser u = user(Role.FINANCE, true);
		String challengeId = read(login(u.getEmail(), PASSWORD), "$.challenge.challengeId");
		String code = lastCode(u.getPhone());
		String wrong = code.equals("123456") ? "654321" : "123456";

		for (int i = 0; i < 4; i++) {
			mvc.perform(postJson("/api/auth/mfa", "{\"challengeId\":\"%s\",\"code\":\"%s\"}".formatted(challengeId, wrong)))
				.andExpect(jsonPath("$.code").value("invalid-code"));
		}
		mvc.perform(postJson("/api/auth/mfa", "{\"challengeId\":\"%s\",\"code\":\"%s\"}".formatted(challengeId, wrong)))
			.andExpect(status().isTooManyRequests())
			.andExpect(jsonPath("$.code").value("too-many-attempts"));
		mvc.perform(postJson("/api/auth/mfa", "{\"challengeId\":\"%s\",\"code\":\"%s\"}".formatted(challengeId, code)))
			.andExpect(status().isTooManyRequests());
	}

	@Test
	void resendingTooSoonIsRefused() throws Exception {
		AppUser u = user(Role.ADMIN, true);
		String challengeId = read(login(u.getEmail(), PASSWORD), "$.challenge.challengeId");
		mvc.perform(postJson("/api/auth/resend", "{\"challengeId\":\"%s\"}".formatted(challengeId)))
			.andExpect(status().isTooManyRequests())
			.andExpect(jsonPath("$.code").value("resend-too-soon"));
	}

	@Test
	void signingInAgainRightAfterASuccessfulSignInSendsANewCode() throws Exception {
		AppUser u = user(Role.MANAGER, true);
		String first = read(login(u.getEmail(), PASSWORD), "$.challenge.challengeId");
		mvc.perform(postJson("/api/auth/mfa", "{\"challengeId\":\"%s\",\"code\":\"%s\"}".formatted(first, lastCode(u.getPhone()))))
			.andExpect(status().isOk());

		MvcResult again = login(u.getEmail(), PASSWORD);
		assertThat(again.getResponse().getStatus()).as(again.getResponse().getContentAsString()).isEqualTo(200);
		String second = read(again, "$.challenge.challengeId");
		assertThat(second).isNotEqualTo(first);
		mvc.perform(postJson("/api/auth/mfa", "{\"challengeId\":\"%s\",\"code\":\"%s\"}".formatted(second, lastCode(u.getPhone()))))
			.andExpect(status().isOk());
	}

	@Test
	void signingInAgainAfterABurntCodeWaitsForTheCooldownWithAClearAnswer() throws Exception {
		AppUser u = user(Role.FINANCE, true);
		String challengeId = read(login(u.getEmail(), PASSWORD), "$.challenge.challengeId");
		String wrong = lastCode(u.getPhone()).equals("123456") ? "654321" : "123456";
		for (int i = 0; i < 5; i++) {
			mvc.perform(postJson("/api/auth/mfa", "{\"challengeId\":\"%s\",\"code\":\"%s\"}".formatted(challengeId, wrong)));
		}
		// Was a 401 "Sign in first": the refusal rolled the sign-in back and the error page needed a session.
		mvc.perform(postJson("/api/auth/login", "{\"email\":\"%s\",\"password\":\"%s\"}".formatted(u.getEmail(), PASSWORD)))
			.andExpect(status().isTooManyRequests())
			.andExpect(jsonPath("$.code").value("resend-too-soon"));
	}

	@Test
	void unknownEmailAndWrongPasswordGiveTheSameAnswer() throws Exception {
		AppUser u = user(Role.GUEST, false);
		MvcResult wrongPw = login(u.getEmail(), "Not-the-password-1");
		MvcResult unknown = login(uniqueEmail("nobody"), "Not-the-password-1");

		assertThat(wrongPw.getResponse().getStatus()).isEqualTo(401);
		assertThat(unknown.getResponse().getStatus()).isEqualTo(401);
		assertThat((String) read(wrongPw, "$.code")).isEqualTo("invalid-credentials");
		assertThat((String) read(unknown, "$.code")).isEqualTo("invalid-credentials");
	}

	@Test
	void fiveWrongPasswordsSuspendTheAccount() throws Exception {
		AppUser u = user(Role.RECEPTIONIST, false);
		for (int i = 0; i < 4; i++) {
			assertThat(login(u.getEmail(), "Wrong-pass-" + i).getResponse().getStatus()).isEqualTo(401);
		}
		MvcResult fifth = login(u.getEmail(), "Wrong-pass-5");
		assertThat(fifth.getResponse().getStatus()).isEqualTo(403);
		assertThat((String) read(fifth, "$.code")).isEqualTo("account-suspended");

		MvcResult right = login(u.getEmail(), PASSWORD);
		assertThat((String) read(right, "$.code")).isEqualTo("account-suspended");
		assertThat(users.findById(u.getId()).orElseThrow().getStatus()).isEqualTo(UserStatus.SUSPENDED);
		assertThat(audit.findAll()).anyMatch(e -> u.getId().toString().equals(e.getTarget())
				&& "auth.locked".equals(e.getAction()) && e.getRisk() == Risk.HIGH);
	}

	@Test
	void guestSignUpIsVerifiedByCodeThenSignedIn() throws Exception {
		String email = uniqueEmail("new-guest");
		String phone = "+241 06 55 44 33";
		String body = """
				{"name":"Awa Nguema","email":"%s","phone":"%s","password":"Philo-2026x","nationality":"Gabon",
				 "idType":"CNI","idNumber":"GA123","preferences":["Sea view"],"verifyBy":"sms","lang":"fr"}""".formatted(email, phone);

		MvcResult reg = mvc.perform(postJson("/api/auth/register", body))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.channel").value("sms"))
			.andReturn();
		String challengeId = read(reg, "$.challengeId");
		assertThat(messages.findFirstByRecipientOrderByAtDesc(phone).orElseThrow().getBody()).startsWith("Bienvenue Awa");

		MvcResult early = login(email, "Philo-2026x");
		assertThat((String) read(early, "$.code")).isEqualTo("account-not-verified");

		MvcResult done = mvc.perform(postJson("/api/auth/register/verify",
				"{\"challengeId\":\"%s\",\"code\":\"%s\"}".formatted(challengeId, lastCode(phone))))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.role").value("guest"))
			.andExpect(jsonPath("$.lang").value("fr"))
			.andReturn();
		UUID guestId = UUID.fromString(read(done, "$.guestId"));
		assertThat(guests.findById(guestId).orElseThrow().getLoyalty()).isEqualTo(AuthService.WELCOME_POINTS);
		assertThat(done.getResponse().getCookie(SESSION_COOKIE)).isNotNull();

		mvc.perform(postJson("/api/auth/register", body))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("email-taken"));
	}

	@Test
	void signUpRejectsWeakPasswords() throws Exception {
		String body = """
				{"name":"Weak","email":"%s","phone":"+241 06 00 00 01","password":"password"}""".formatted(uniqueEmail("weak"));
		mvc.perform(postJson("/api/auth/register", body))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("weak-password"));
	}

	@Test
	void logoutEndsTheSession() throws Exception {
		Cookie session = session(user(Role.GUEST, false));
		mvc.perform(postJson("/api/auth/logout", "").cookie(session)).andExpect(status().isNoContent());
		mvc.perform(get("/api/auth/me").cookie(session)).andExpect(status().isUnauthorized());
	}

	@Test
	void postsWithoutCsrfTokenAreRejected() throws Exception {
		mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/auth/login")
				.contentType("application/json").content("{\"email\":\"a@b.ga\",\"password\":\"x\"}"))
			.andExpect(status().isForbidden());
	}
}
