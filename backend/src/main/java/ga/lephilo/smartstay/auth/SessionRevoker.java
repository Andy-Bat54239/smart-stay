package ga.lephilo.smartstay.auth;

import java.util.UUID;

import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;
import org.springframework.stereotype.Component;

/** Signs a user out everywhere: used when an admin suspends them or changes their role. */
@Component
public class SessionRevoker {

	private final FindByIndexNameSessionRepository<? extends Session> sessions;

	public SessionRevoker(FindByIndexNameSessionRepository<? extends Session> sessions) {
		this.sessions = sessions;
	}

	/** Returns how many sessions were ended. */
	public int revokeAll(UUID userId) {
		var ids = sessions.findByPrincipalName(userId.toString()).keySet();
		ids.forEach(sessions::deleteById);
		return ids.size();
	}
}
