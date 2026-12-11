package ga.lephilo.smartstay.automations;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import ga.lephilo.smartstay.access.Module;
import ga.lephilo.smartstay.access.RequiresPermission;
import ga.lephilo.smartstay.messaging.Channel;

/** The automated guest messages: staff can read them, managers and administrators change them. */
@RestController
@RequiresPermission(module = Module.NOTIFICATIONS)
public class AutomationController {

	/** Either or both; {@code channels} in the order they are tried. */
	public record RulePatch(Boolean on, List<Channel> channels) {
	}

	private final AutomationService automations;

	public AutomationController(AutomationService automations) {
		this.automations = automations;
	}

	@GetMapping("/api/automations")
	public List<AutomationService.RuleDto> list() {
		AutomationService.requireStaff();
		return automations.list();
	}

	@PatchMapping("/api/automations/{id}")
	public AutomationService.RuleDto update(@PathVariable RuleId id, @RequestBody RulePatch patch) {
		return automations.update(id, patch.on(), patch.channels());
	}
}
