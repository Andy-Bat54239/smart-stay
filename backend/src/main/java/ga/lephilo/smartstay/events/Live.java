package ga.lephilo.smartstay.events;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Tells open pages that data changed. Call it inside the change's transaction: the event is pushed
 * only after the commit, so a page never reloads before the data is there (and never for a change
 * that rolled back).
 */
@Component
public class Live {

	/** Spring application event carrying the changed topics. */
	public record Changed(Set<Topic> topics) {
	}

	/** A signed-in person's assistant conversation changed (a staff reply, a takeover). */
	public record Chat(UUID userId, UUID conversationId) {
	}

	private final ApplicationEventPublisher publisher;
	private final LiveHub hub;

	public Live(ApplicationEventPublisher publisher, LiveHub hub) {
		this.publisher = publisher;
		this.hub = hub;
	}

	public void changed(Topic first, Topic... more) {
		publisher.publishEvent(new Changed(EnumSet.of(first, more)));
	}

	/** A person's access changed (a grant approved, revoked or ended): their app reloads its permissions. */
	public record Permissions(UUID userId) {
	}

	public void permissions(UUID userId) {
		publisher.publishEvent(new Permissions(userId));
	}

	public void chat(UUID userId, UUID conversationId) {
		publisher.publishEvent(new Chat(userId, conversationId));
	}

	@TransactionalEventListener(fallbackExecution = true)
	void afterCommit(Changed event) {
		hub.changed(event.topics());
	}

	@TransactionalEventListener(fallbackExecution = true)
	void afterCommit(Chat event) {
		hub.toUser(event.userId(), "chat", Map.of("conversationId", event.conversationId()));
	}

	@TransactionalEventListener(fallbackExecution = true)
	void afterCommit(Permissions event) {
		hub.toUser(event.userId(), "permissions", Map.of());
	}
}
