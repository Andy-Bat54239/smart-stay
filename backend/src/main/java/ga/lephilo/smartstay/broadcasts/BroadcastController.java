package ga.lephilo.smartstay.broadcasts;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ga.lephilo.smartstay.access.Module;
import ga.lephilo.smartstay.access.RequiresPermission;
import ga.lephilo.smartstay.automations.AutomationService;
import ga.lephilo.smartstay.messaging.Channel;

/** Broadcasts: staff can read the history, managers and administrators send, schedule and cancel. */
@RestController
@RequiresPermission(module = Module.NOTIFICATIONS)
public class BroadcastController {

	private final BroadcastService broadcasts;

	public BroadcastController(BroadcastService broadcasts) {
		this.broadcasts = broadcasts;
	}

	@GetMapping("/api/broadcasts")
	public List<BroadcastService.BroadcastDto> list() {
		AutomationService.requireStaff();
		return broadcasts.list();
	}

	/** Recipients per audience for a broadcast of this kind on these channels. */
	@GetMapping("/api/broadcasts/reach")
	public Map<String, Integer> reach(@RequestParam(defaultValue = "notice") BroadcastKind kind,
			@RequestParam(required = false) List<Channel> channels) {
		AutomationService.requireManager();
		Map<String, Integer> out = new java.util.LinkedHashMap<>();
		broadcasts.reach(kind, channels).forEach((a, n) -> out.put(a.wire(), n));
		return out;
	}

	/** Without {@code scheduledAt} it is sent now and comes back with its counts. */
	@PostMapping("/api/broadcasts")
	public BroadcastService.BroadcastDto create(@RequestBody BroadcastService.NewBroadcast body) {
		return broadcasts.create(body);
	}

	@DeleteMapping("/api/broadcasts/{id}")
	public BroadcastService.BroadcastDto cancel(@PathVariable UUID id) {
		return broadcasts.cancel(id);
	}
}
