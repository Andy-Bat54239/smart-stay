package ga.lephilo.smartstay.auth;

import java.io.Serializable;
import java.util.UUID;

import org.springframework.security.core.AuthenticatedPrincipal;

import ga.lephilo.smartstay.access.Role;

/**
 * The signed-in user kept in the session (serialised by Spring Session JDBC).
 * {@link #getName()} is the user id, which is also the session's principal name, so all
 * sessions of a user can be revoked when an admin suspends them or changes their role.
 */
public record SessionUser(UUID id, String name, String email, Role role, UUID guestId) implements AuthenticatedPrincipal, Serializable {

	@Override
	public String getName() {
		return id.toString();
	}
}
