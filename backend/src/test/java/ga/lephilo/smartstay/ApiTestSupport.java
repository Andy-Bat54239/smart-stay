package ga.lephilo.smartstay;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.jayway.jsonpath.JsonPath;

import ga.lephilo.smartstay.access.Role;
import ga.lephilo.smartstay.auth.AppUser;
import ga.lephilo.smartstay.auth.AppUserRepository;
import ga.lephilo.smartstay.auth.UserStatus;
import ga.lephilo.smartstay.guests.Guest;
import ga.lephilo.smartstay.guests.GuestRepository;
import ga.lephilo.smartstay.messaging.OutboundMessageRepository;
import jakarta.servlet.http.Cookie;

/** Base for API tests: real PostgreSQL, MockMvc with the session filter, helpers to sign in. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@ActiveProfiles("test")
public abstract class ApiTestSupport {

	public static final String PASSWORD = "Test-pass-2026";
	public static final String SESSION_COOKIE = "SMARTSTAY_SESSION";
	private static final Pattern CODE = Pattern.compile("\\b(\\d{6})\\b");

	@Autowired
	protected MockMvc mvc;
	@Autowired
	protected AppUserRepository users;
	@Autowired
	protected GuestRepository guests;
	@Autowired
	protected PasswordEncoder encoder;
	@Autowired
	protected OutboundMessageRepository messages;

	protected static String uniqueEmail(String prefix) {
		return prefix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@test.ga";
	}

	/** An active account with {@link #PASSWORD}; staff get a phone so SMS codes can be sent. */
	protected AppUser user(Role role, boolean mfa) {
		AppUser u = new AppUser(role.wire() + " tester", uniqueEmail(role.wire()), "+241 07 00 00 " + (10 + (int) (Math.random() * 89)), role,
				UserStatus.ACTIVE);
		u.setPasswordHash(encoder.encode(PASSWORD));
		u.setMfaEnabled(mfa);
		if (role == Role.GUEST) {
			u.setGuestId(guests.save(new Guest("Guest tester", u.getEmail(), u.getPhone(), "Gabon")).getId());
		}
		return users.save(u);
	}

	protected static MockHttpServletRequestBuilder postJson(String url, String json) {
		return post(url).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(json);
	}

	protected MvcResult login(String email, String password) throws Exception {
		return mvc.perform(postJson("/api/auth/login", "{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, password))).andReturn();
	}

	/** Signs in an account without MFA and returns its session cookie. */
	protected Cookie session(AppUser u) throws Exception {
		MvcResult r = login(u.getEmail(), PASSWORD);
		if (r.getResponse().getStatus() != 200 || !"signed-in".equals(read(r, "$.status"))) {
			throw new IllegalStateException("Sign-in failed: " + r.getResponse().getContentAsString());
		}
		return r.getResponse().getCookie(SESSION_COOKIE);
	}

	/** The 6-digit code in the last message sent to this phone or email. */
	protected String lastCode(String recipient) {
		String body = messages.findFirstByRecipientOrderByAtDesc(recipient).orElseThrow().getBody();
		Matcher m = CODE.matcher(body);
		if (!m.find()) {
			throw new IllegalStateException("No code in: " + body);
		}
		return m.group(1);
	}

	protected static <T> T read(MvcResult r, String path) throws Exception {
		return JsonPath.read(r.getResponse().getContentAsString(), path);
	}
}
