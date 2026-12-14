package ga.lephilo.smartstay.housekeeping;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ga.lephilo.smartstay.access.Module;
import ga.lephilo.smartstay.access.Perm;
import ga.lephilo.smartstay.access.RequiresPermission;
import ga.lephilo.smartstay.housekeeping.HousekeepingReports.Performance;
import ga.lephilo.smartstay.housekeeping.TaskService.TaskDto;
import ga.lephilo.smartstay.housekeeping.TaskService.TeamMember;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

@RestController
@RequestMapping("/api/housekeeping")
@RequiresPermission(module = Module.HOUSEKEEPING)
public class HousekeepingController {

	public record SetStage(@NotNull TaskStage stage) {
	}

	/** {@code assigneeId} null = unassigned. */
	public record Assign(UUID assigneeId) {
	}

	private final TaskService tasks;
	private final HousekeepingReports reports;

	public HousekeepingController(TaskService tasks, HousekeepingReports reports) {
		this.tasks = tasks;
		this.reports = reports;
	}

	/** Open cleaning tasks (one per dirty room). */
	@GetMapping("/tasks")
	public List<TaskDto> tasks() {
		return tasks.open();
	}

	@PostMapping("/tasks/{id}/stage")
	@RequiresPermission(module = Module.HOUSEKEEPING, level = Perm.EDIT)
	public TaskDto stage(@PathVariable UUID id, @Valid @RequestBody SetStage body) {
		return tasks.stage(id, body.stage());
	}

	@PostMapping("/tasks/{id}/assign")
	@RequiresPermission(module = Module.HOUSEKEEPING, level = Perm.EDIT)
	public TaskDto assign(@PathVariable UUID id, @RequestBody Assign body) {
		return tasks.assign(id, body.assigneeId());
	}

	@GetMapping("/team")
	public List<TeamMember> team() {
		return tasks.team();
	}

	@GetMapping("/performance")
	public Performance performance(@RequestParam(defaultValue = "7") int days) {
		return reports.performance(days);
	}

	@GetMapping("/report.csv")
	public ResponseEntity<byte[]> report(@RequestParam(defaultValue = "7") int days) {
		return ResponseEntity.ok()
				.header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"housekeeping-report.csv\"")
				.contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
				.body(reports.csv(days));
	}
}
