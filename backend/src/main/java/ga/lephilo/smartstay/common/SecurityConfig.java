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

import tools.jackson.databind.json.JsonMapper;

/**
 * Baseline security: session cookie (Spring Session JDBC) + SPA-style CSRF cookie.
 * Login endpoints and the permission matrix arrive in the auth step; until then every
 * /api route except /api/meta answers 401.
 */
@Configuration
public class SecurityConfig {

	@Bean
	SecurityFilterChain api(HttpSecurity http, JsonMapper json) throws Exception {
		http
			.csrf(csrf -> csrf.spa())
			.formLogin(AbstractHttpConfigurer::disable)
			.httpBasic(AbstractHttpConfigurer::disable)
			.logout(AbstractHttpConfigurer::disable)
			.authorizeHttpRequests(auth -> auth
				.requestMatchers("/api/meta", "/actuator/health", "/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
				.anyRequest().authenticated())
			.exceptionHandling(ex -> ex
				.authenticationEntryPoint((req, res, e) -> write(res, json, HttpStatus.UNAUTHORIZED, "unauthenticated", "Sign in first"))
				.accessDeniedHandler((req, res, e) -> write(res, json, HttpStatus.FORBIDDEN, "forbidden", "You don't have access to this")));
		return http.build();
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
