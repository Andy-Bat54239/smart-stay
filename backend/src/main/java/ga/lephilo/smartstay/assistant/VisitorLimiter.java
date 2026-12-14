package ga.lephilo.smartstay.assistant;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Messages per IP address over the last hour, for visitors who aren't signed in (in memory, one instance). */
@Component
class VisitorLimiter {

	private static final Duration WINDOW = Duration.ofHours(1);

	private final Map<String, Deque<Instant>> hits = new ConcurrentHashMap<>();
	private final AssistantProperties props;

	VisitorLimiter(AssistantProperties props) {
		this.props = props;
	}

	/** Counts one message; false when the address already sent its share this hour. */
	boolean allow(String ip) {
		Instant now = Instant.now();
		Deque<Instant> q = hits.computeIfAbsent(ip == null ? "?" : ip, k -> new ArrayDeque<>());
		synchronized (q) {
			while (!q.isEmpty() && q.peekFirst().isBefore(now.minus(WINDOW))) {
				q.pollFirst();
			}
			if (q.size() >= props.visitorPerHour()) {
				return false;
			}
			q.addLast(now);
			return true;
		}
	}

	@Scheduled(fixedDelay = 600_000)
	void sweep() {
		Instant cutoff = Instant.now().minus(WINDOW);
		hits.entrySet().removeIf(e -> {
			synchronized (e.getValue()) {
				return e.getValue().isEmpty() || e.getValue().peekLast().isBefore(cutoff);
			}
		});
	}
}
