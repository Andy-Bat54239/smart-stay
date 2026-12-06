package ga.lephilo.smartstay.auth;

import java.util.Optional;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import ga.lephilo.smartstay.common.ApiException;
import org.springframework.http.HttpStatus;

/** Access to the signed-in {@link SessionUser} from services. */
public final class CurrentUser {

	private CurrentUser() {
	}

	public static Optional<SessionUser> find() {
		Authentication auth = SecurityContextHolder.getContext().getAuthentication();
		if (auth != null && auth.getPrincipal() instanceof SessionUser user) {
			return Optional.of(user);
		}
		return Optional.empty();
	}

	public static SessionUser require() {
		return find().orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "unauthenticated", "Sign in first"));
	}
}
