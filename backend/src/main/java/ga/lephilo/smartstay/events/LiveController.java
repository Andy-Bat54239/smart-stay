package ga.lephilo.smartstay.events;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import ga.lephilo.smartstay.auth.CurrentUser;

@RestController
public class LiveController {

	private final LiveHub hub;

	public LiveController(LiveHub hub) {
		this.hub = hub;
	}

	/**
	 * Server-Sent Events for the signed-in user: {@code ready} on connect, {@code change}
	 * ({@code {topics: [...]}}) after data changes, {@code notice} ({@code {notice, mine}}) for new
	 * notifications, and a comment every 25 s.
	 */
	@GetMapping(path = "/api/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
	public SseEmitter events() {
		return hub.connect(CurrentUser.require());
	}
}
