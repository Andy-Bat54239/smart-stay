package ga.lephilo.smartstay.notifications;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Every signed-in user has a notification centre: it only lists notices addressed to them. */
@RestController
public class NoticeController {

	private final NoticeService notices;

	public NoticeController(NoticeService notices) {
		this.notices = notices;
	}

	@GetMapping("/api/notices")
	public List<NoticeService.NoticeDto> mine() {
		return notices.mine();
	}

	@PostMapping("/api/notices/{id}/read")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void read(@PathVariable UUID id) {
		notices.markRead(id);
	}

	@PostMapping("/api/notices/read-all")
	public Map<String, Integer> readAll() {
		return Map.of("marked", notices.markAllRead());
	}
}
