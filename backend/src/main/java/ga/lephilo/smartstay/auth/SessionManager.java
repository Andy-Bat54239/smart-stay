package ga.lephilo.smartstay.auth;

import java.util.List;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.stereotype.Component;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import ga.lephilo.smartstay.security.DeviceSessions;

/** Starts and ends browser sessions (stored by Spring Session JDBC). */
@Component
public class SessionManager {

	private final SecurityContextRepository contexts;
	private final DeviceSessions devices;

	public SessionManager(SecurityContextRepository contexts, DeviceSessions devices) {
		this.contexts = contexts;
		this.devices = devices;
	}

	public void start(AppUser user, HttpServletRequest request, HttpServletResponse response) {
		if (request.getSession(false) != null) {
			request.changeSessionId(); // no session fixation
		}
		var auth = UsernamePasswordAuthenticationToken.authenticated(user.toSessionUser(), null,
				List.of(new SimpleGrantedAuthority("ROLE_" + user.getRole().name())));
		SecurityContext ctx = SecurityContextHolder.createEmptyContext();
		ctx.setAuthentication(auth);
		SecurityContextHolder.setContext(ctx);
		contexts.saveContext(ctx, request, response);
		devices.started(user, request); // idle timeout, device, new-device rule
	}

	public void end(HttpServletRequest request) {
		HttpSession session = request.getSession(false);
		if (session != null) {
			session.invalidate();
		}
		SecurityContextHolder.clearContext();
	}
}
