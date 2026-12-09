package ga.lephilo.smartstay.common;

import jakarta.servlet.DispatcherType;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.session.web.http.CookieSerializer;
import org.springframework.session.web.http.DefaultCookieSerializer;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;

import tools.jackson.databind.json.JsonMapper;

/**
 * Session cookie (Spring Session JDBC) + SPA-style CSRF cookie (XSRF-TOKEN cookie, X-XSRF-TOKEN header).
 * Sign-in endpoints are public; every other /api route needs a session, and module access is then
 * checked against the permission matrix by {@code PermissionInterceptor}.
 */
@Configuration
public class SecurityConfig {

	@Bean
	SecurityFilterChain api(HttpSecurity http, JsonMapper json, SecurityContextRepository contexts) throws Exception {
		http
			.securityContext(c -> c.securityContextRepository(contexts))
			.csrf(csrf -> csrf.spa().ignoringRequestMatchers("/api/payments/callback/**", "/internal/assistant/tools/**"))
			.formLogin(AbstractHttpConfigurer::disable)
			.httpBasic(AbstractHttpConfigurer::disable)
			.logout(AbstractHttpConfigurer::disable)
			.authorizeHttpRequests(auth -> auth
				// the end of a Server-Sent Events stream comes back as an async dispatch: the request was already checked
				.dispatcherTypeMatchers(DispatcherType.ASYNC).permitAll()
				// error pages: the request was already checked, and an anonymous request's 500 must not turn into a 401
				.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
				.requestMatchers("/api/auth/csrf", "/api/auth/login", "/api/auth/mfa", "/api/auth/resend",
						"/api/auth/register", "/api/auth/register/verify", "/api/auth/activate").permitAll()
				.requestMatchers(HttpMethod.GET, "/api/availability", "/api/add-ons", "/api/quote").permitAll()
				.requestMatchers(HttpMethod.POST, "/api/payments/callback/*").permitAll()
				// the assistant: visitors chat without signing in (the service checks who owns a conversation);
				// the Python service runs tools with a per-turn token
				.requestMatchers(HttpMethod.POST, "/api/assistant/conversations", "/api/assistant/conversations/*/messages",
						"/api/assistant/conversations/*/escalate", "/api/assistant/messages/*/rating", "/internal/assistant/tools/*").permitAll()
				.requestMatchers(HttpMethod.GET, "/api/assistant/conversations/*").permitAll()
				.requestMatchers("/api/meta", "/actuator/health", "/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
				.anyRequest().authenticated())
			.exceptionHandling(ex -> ex
				.authenticationEntryPoint((req, res, e) -> write(res, json, HttpStatus.UNAUTHORIZED, "unauthenticated", "Sign in first"))
				.accessDeniedHandler((req, res, e) -> write(res, json, HttpStatus.FORBIDDEN, "forbidden", "You don't have access to this")));
		return http.build();
	}

	/**
	 * The session cookie written by Spring Session (it does not use server.servlet.session.cookie.*):
	 * HttpOnly so scripts can't read it, SameSite=Lax against cross-site requests, Secure when served
	 * over HTTPS ({@code smartstay.session.secure-cookie}).
	 */
	@Bean
	CookieSerializer cookieSerializer(@Value("${smartstay.session.secure-cookie:false}") boolean secure) {
		DefaultCookieSerializer c = new DefaultCookieSerializer();
		c.setCookieName("SMARTSTAY_SESSION");
		c.setCookiePath("/");
		c.setUseHttpOnlyCookie(true);
		c.setSameSite("Lax");
		c.setUseSecureCookie(secure);
		return c;
	}

	/** Sessions hold the security context; {@code SessionManager} saves it at sign-in. */
	@Bean
	SecurityContextRepository securityContextRepository() {
		return new HttpSessionSecurityContextRepository();
	}

	/** BCrypt by default; the {id} prefix lets the algorithm be upgraded later. */
	@Bean
	PasswordEncoder passwordEncoder() {
		return PasswordEncoderFactories.createDelegatingPasswordEncoder();
	}

	private static void write(jakarta.servlet.http.HttpServletResponse res, JsonMapper json, HttpStatus status, String code, String detail)
			throws java.io.IOException {
		ProblemDetail pd = ApiExceptionHandler.problem(status, code, detail);
		res.setStatus(status.value());
		res.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
		json.writeValue(res.getOutputStream(), pd);
	}
}
