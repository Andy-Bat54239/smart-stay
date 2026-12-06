package ga.lephilo.smartstay.activity;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The dashboards' activity feed. Unlike the audit log it holds no actor or IP: it is for the team, not for security. */
@Service
public class ActivityService {

	public record Item(UUID id, Instant at, String en, String fr, ActivityKind kind) {
	}

	private final ActivityEventRepository events;

	public ActivityService(ActivityEventRepository events) {
		this.events = events;
	}

	@Transactional
	public void log(ActivityKind kind, String en, String fr) {
		events.save(new ActivityEvent(Instant.now(), kind, en, fr));
	}

	@Transactional(readOnly = true)
	public List<Item> latest(int limit) {
		return events.findAllByOrderByAtDesc(PageRequest.of(0, Math.clamp(limit, 1, 100))).stream()
				.map(e -> new Item(e.getId(), e.getAt(), e.getEn(), e.getFr(), e.getKind()))
				.toList();
	}
}
