package ga.lephilo.smartstay.assistant;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import ga.lephilo.smartstay.auth.SessionUser;

/**
 * The credential the Python service uses to run one turn's tools: random, kept in memory only, tied to one
 * conversation and the person in it (no user for a visitor), and short-lived. Revoked when the turn ends.
 */
@Component
public class ToolTokens {

	/** Who a token acts for. {@code user} is null for a visitor. */
	public record Grant(UUID conversationId, Audience audience, SessionUser user, String lang, Instant expires) {
	}

	private final SecureRandom random = new SecureRandom();
	private final Map<String, Grant> grants = new ConcurrentHashMap<>();
	private final AssistantProperties props;

	public ToolTokens(AssistantProperties props) {
		this.props = props;
	}

	public String mint(UUID conversationId, Audience audience, SessionUser user, String lang) {
		byte[] bytes = new byte[32];
		random.nextBytes(bytes);
		String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
		grants.put(token, new Grant(conversationId, audience, user, lang, Instant.now().plus(props.toolTokenTtl())));
		return token;
	}

	public Optional<Grant> find(String token) {
		if (token == null) {
			return Optional.empty();
		}
		Grant g = grants.get(token);
		if (g == null || g.expires().isBefore(Instant.now())) {
			return Optional.empty();
		}
		return Optional.of(g);
	}

	public void revoke(String token) {
		grants.remove(token);
	}

	@Scheduled(fixedDelay = 60_000)
	void sweep() {
		Instant now = Instant.now();
		grants.values().removeIf(g -> g.expires().isBefore(now));
	}
}
