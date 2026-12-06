package ga.lephilo.smartstay.common;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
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
			.csrf(csrf -> csrf.spa())
			.formLogin(AbstractHttpConfigurer::disable)
			.httpBasic(AbstractHttpConfigurer::disable)
			.logout(AbstractHttpConfigurer::disable)
			.authorizeHttpRequests(auth -> auth
				.requestMatchers("/api/auth/csrf", "/api/auth/login", "/api/auth/mfa", "/api/auth/resend",
						"/api/auth/register", "/api/auth/register/verify", "/api/auth/activate").permitAll()
				.requestMatchers("/api/meta", "/actuator/health", "/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
				.anyRequest().authenticated())
			.exceptionHandling(ex -> ex
				.authenticationEntryPoint((req, res, e) -> write(res, json, HttpStatus.UNAUTHORIZED, "unauthenticated", "Sign in first"))
				.accessDeniedHandler((req, res, e) -> write(res, json, HttpStatus.FORBIDDEN, "forbidden", "You don't have access to this")));
		return http.build();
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
