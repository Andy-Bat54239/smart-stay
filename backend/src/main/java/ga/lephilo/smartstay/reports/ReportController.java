package ga.lephilo.smartstay.reports;

import java.time.LocalDate;
import java.util.List;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.format.annotation.DateTimeFormat.ISO;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ga.lephilo.smartstay.access.Module;
import ga.lephilo.smartstay.access.RequiresPermission;

/** Reports & BI over the days [from, to] (hotel time, both included). */
@RestController
@RequestMapping("/api/reports")
@RequiresPermission(module = Module.REPORTS)
public class ReportController {

	private final ReportService reports;

	public ReportController(ReportService reports) {
		this.reports = reports;
	}

	@GetMapping("/kpis")
	public ReportService.KpiReport kpis(@RequestParam @DateTimeFormat(iso = ISO.DATE) LocalDate from,
			@RequestParam @DateTimeFormat(iso = ISO.DATE) LocalDate to) {
		return reports.kpis(from, to);
	}

	@GetMapping("/revenue")
	public List<ReportService.Point> revenue(@RequestParam @DateTimeFormat(iso = ISO.DATE) LocalDate from,
			@RequestParam @DateTimeFormat(iso = ISO.DATE) LocalDate to, @RequestParam(defaultValue = "day") Grain grain) {
		return reports.revenue(from, to, grain);
	}

	@GetMapping("/mix")
	public ReportService.Mix mix(@RequestParam @DateTimeFormat(iso = ISO.DATE) LocalDate from,
			@RequestParam @DateTimeFormat(iso = ISO.DATE) LocalDate to) {
		return reports.mix(from, to);
	}

	@GetMapping("/breakdown")
	public List<ReportService.Row> breakdown(@RequestParam @DateTimeFormat(iso = ISO.DATE) LocalDate from,
			@RequestParam @DateTimeFormat(iso = ISO.DATE) LocalDate to, @RequestParam(defaultValue = "month") Dimension dim) {
		return reports.breakdown(from, to, dim);
	}
}
