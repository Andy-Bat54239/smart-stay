package ga.lephilo.smartstay.reports;

import java.time.LocalDate;
import java.util.List;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.format.annotation.DateTimeFormat.ISO;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ga.lephilo.smartstay.access.Module;
import ga.lephilo.smartstay.access.RequiresPermission;
import ga.lephilo.smartstay.auth.AppUserRepository;
import ga.lephilo.smartstay.auth.CurrentUser;
import ga.lephilo.smartstay.auth.Lang;

/** Reports & BI over the days [from, to] (hotel time, both included). */
@RestController
@RequestMapping("/api/reports")
@RequiresPermission(module = Module.REPORTS)
public class ReportController {

	private final ReportService reports;
	private final ReportExports exports;
	private final AppUserRepository users;

	public ReportController(ReportService reports, ReportExports exports, AppUserRepository users) {
		this.reports = reports;
		this.exports = exports;
		this.users = users;
	}

	/**
	 * A report as a PDF or Excel file, in {@code lang} (the user's language by default). ARRIVALS covers the
	 * day {@code from}; CUSTOM takes the builder's {@code dim} and {@code metrics}. Audited.
	 */
	@GetMapping("/export")
	public ResponseEntity<byte[]> export(@RequestParam ReportKind report, @RequestParam @DateTimeFormat(iso = ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate to, @RequestParam(required = false) Dimension dim,
			@RequestParam(required = false) List<String> metrics, @RequestParam(defaultValue = "pdf") ExportFormat format,
			@RequestParam(required = false) Lang lang) {
		Lang l = lang != null ? lang : users.findById(CurrentUser.require().id()).map(u -> u.getLang()).orElse(Lang.EN);
		ReportExports.Export e = exports.download(report, from, to, dim, metrics, format, l);
		return ResponseEntity.ok()
				.header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(e.fileName()).build().toString())
				.contentType(MediaType.parseMediaType(e.mediaType()))
				.body(e.bytes());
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
