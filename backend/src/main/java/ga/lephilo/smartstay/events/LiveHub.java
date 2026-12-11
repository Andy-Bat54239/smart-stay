package ga.lephilo.smartstay.events;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import ga.lephilo.smartstay.access.PermissionService;
import ga.lephilo.smartstay.access.Role;
import ga.lephilo.smartstay.auth.SessionUser;

/**
 * The open {@code /api/events} streams, per user. Events only name what changed ({@code change}) or
 * carry a notice addressed to that user ({@code notice}); pages then reload through the normal,
 * permission-checked endpoints.
 */
@Component
public class LiveHub {

	private static final Logger log = LoggerFactory.getLogger(LiveHub.class);
	/** The browser reconnects by itself when a stream ends; this bounds how long one request stays open. */
	static final long STREAM_TIMEOUT = Duration.ofMinutes(30).toMillis();

	record Conn(UUID userId, Role role, SseEmitter emitter) {
	}

	private final Map<UUID, List<Conn>> conns = new ConcurrentHashMap<>();
	private final PermissionService permissions;

	public LiveHub(PermissionService permissions) {
		this.permissions = permissions;
	}

	public SseEmitter connect(SessionUser user) {
		SseEmitter emitter = new SseEmitter(STREAM_TIMEOUT);
		Conn c = new Conn(user.id(), user.role(), emitter);
		conns.computeIfAbsent(user.id(), k -> new CopyOnWriteArrayList<>()).add(c);
		emitter.onCompletion(() -> remove(c));
		emitter.onTimeout(() -> remove(c));
		emitter.onError(ex -> remove(c));
		send(c, SseEmitter.event().name("ready").reconnectTime(5_000).data(Map.of("role", user.role())));
		return emitter;
	}

	/** Sends {@code change} with the topics each connection's role may see. */
	public void changed(Set<Topic> topics) {
		forEach(c -> {
			List<Topic> visible = topics.stream().filter(t -> t.visibleTo(c.userId(), c.role(), permissions)).toList();
			return visible.isEmpty() ? null : SseEmitter.event().name("change").data(Map.of("topics", visible));
		});
	}

	/** Sends {@code notice} to the connections the notice is for; {@code mine} marks the person who caused it. */
	public void notice(Object notice, Set<Role> roles, UUID userId, UUID actorId) {
		forEach(c -> roles.contains(c.role()) || c.userId().equals(userId)
				? SseEmitter.event().name("notice").data(Map.of("notice", notice, "mine", c.userId().equals(actorId)))
				: null);
	}

	/** Sends an event to one user's open streams. */
	public void toUser(UUID userId, String name, Object data) {
		List<Conn> list = conns.get(userId);
		if (list != null) {
			list.forEach(c -> send(c, SseEmitter.event().name(name).data(data)));
		}
	}

	/** Ends a user's streams (signed out everywhere, suspended, role changed). */
	public void disconnect(UUID userId) {
		List<Conn> list = conns.remove(userId);
		if (list != null) {
			list.forEach(c -> c.emitter().complete());
		}
	}

	public int connections() {
		return conns.values().stream().mapToInt(List::size).sum();
	}

	/** Keeps idle streams open through proxies, and finds closed ones. */
	@Scheduled(fixedDelay = 25_000, initialDelay = 25_000)
	void heartbeat() {
		forEach(c -> SseEmitter.event().comment("hb"));
	}

	private void forEach(Function<Conn, SseEmitter.SseEventBuilder> event) {
		conns.values().forEach(list -> list.forEach(c -> {
			SseEmitter.SseEventBuilder e = event.apply(c);
			if (e != null) {
				send(c, e);
			}
		}));
	}

	private void send(Conn c, SseEmitter.SseEventBuilder event) {
		try {
			c.emitter().send(event);
		}
		catch (IOException | IllegalStateException ex) {
			log.debug("Live stream of {} closed: {}", c.userId(), ex.getMessage());
			remove(c);
		}
	}

	private void remove(Conn c) {
		conns.computeIfPresent(c.userId(), (k, list) -> {
			list.remove(c);
			return list.isEmpty() ? null : list;
		});
	}
}
