package ga.lephilo.smartstay.auth;

import java.util.UUID;

import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;
import org.springframework.stereotype.Component;

import ga.lephilo.smartstay.events.LiveHub;

/** Signs a user out everywhere: used when an admin suspends them or changes their role. */
@Component
public class SessionRevoker {

	private final FindByIndexNameSessionRepository<? extends Session> sessions;
	private final LiveHub live;

	public SessionRevoker(FindByIndexNameSessionRepository<? extends Session> sessions, LiveHub live) {
		this.sessions = sessions;
		this.live = live;
	}

	/** Returns how many sessions were ended. */
	public int revokeAll(UUID userId) {
		var ids = sessions.findByPrincipalName(userId.toString()).keySet();
		ids.forEach(sessions::deleteById);
		live.disconnect(userId);
		return ids.size();
	}
}
