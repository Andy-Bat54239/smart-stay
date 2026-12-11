package ga.lephilo.smartstay.reports;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import ga.lephilo.smartstay.access.Module;
import ga.lephilo.smartstay.access.RequiresPermission;
import ga.lephilo.smartstay.reports.ReportScheduleService.Recipient;
import ga.lephilo.smartstay.reports.ReportScheduleService.ScheduleDto;
import ga.lephilo.smartstay.reports.ReportScheduleService.ScheduleRequest;

/** Scheduled reports: anyone who can view reports sees them; managers and administrators change them. */
@RestController
@RequestMapping("/api/report-schedules")
@RequiresPermission(module = Module.REPORTS)
public class ReportScheduleController {

	private final ReportScheduleService schedules;

	public ReportScheduleController(ReportScheduleService schedules) {
		this.schedules = schedules;
	}

	@GetMapping
	public List<ScheduleDto> list() {
		return schedules.list();
	}

	/** Staff a report can be sent to. */
	@GetMapping("/recipients")
	public List<Recipient> recipients() {
		return schedules.recipients();
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	public ScheduleDto create(@RequestBody ScheduleRequest req) {
		return schedules.create(req);
	}

	@PatchMapping("/{id}")
	public ScheduleDto update(@PathVariable UUID id, @RequestBody ScheduleRequest req) {
		return schedules.update(id, req);
	}

	@DeleteMapping("/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void delete(@PathVariable UUID id) {
		schedules.delete(id);
	}
}
