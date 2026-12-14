package ga.lephilo.smartstay.audit;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ga.lephilo.smartstay.access.Module;
import ga.lephilo.smartstay.access.RequiresPermission;
import ga.lephilo.smartstay.audit.AuditService.Text;
import ga.lephilo.smartstay.common.Csv;

/** Audit log with the filters of Security → Audit log. */
@RestController
@RequestMapping("/api/audit")
@RequiresPermission(module = Module.SECURITY)
public class AuditController {

	/** Same shape as the frontend's {@code AuditEntry}. */
	public record Entry(UUID id, Instant at, String actor, String role, AuditCat cat, String en, String fr, String ip, Risk risk) {

		static Entry of(AuditEntry e) {
			return new Entry(e.getId(), e.getAt(), e.getActor(), e.getRole(), e.getCat(), e.getEn(), e.getFr(), e.getIp(), e.getRisk());
		}
	}

	public record PageOf<T>(List<T> items, long total, int page, int size) {
	}

	private final AuditEntryRepository repository;
	private final AuditService audit;

	public AuditController(AuditEntryRepository repository, AuditService audit) {
		this.repository = repository;
		this.audit = audit;
	}

	@GetMapping
	public PageOf<Entry> list(
			@RequestParam(required = false) AuditCat cat,
			@RequestParam(required = false) Risk risk,
			@RequestParam(required = false) Boolean flagged,
			@RequestParam(required = false) String q,
			@RequestParam(required = false) Instant from,
			@RequestParam(required = false) Instant to,
			@RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "50") int size) {
		Specification<AuditEntry> spec = filter(cat, risk, flagged, q, from, to);
		int n = Math.clamp(size, 1, 200);
		Page<AuditEntry> result = repository.findAll(spec, PageRequest.of(Math.max(page, 0), n, Sort.by(Sort.Direction.DESC, "at")));
		return new PageOf<>(result.map(Entry::of).getContent(), result.getTotalElements(), result.getNumber(), n);
	}

	/** Every entry matching the filters (up to 50 000), as CSV; the export itself is audited. */
	@GetMapping("/export.csv")
	@Transactional
	public ResponseEntity<byte[]> export(
			@RequestParam(required = false) AuditCat cat,
			@RequestParam(required = false) Risk risk,
			@RequestParam(required = false) Boolean flagged,
			@RequestParam(required = false) String q,
			@RequestParam(required = false) Instant from,
			@RequestParam(required = false) Instant to) {
		List<AuditEntry> rows = repository.findAll(filter(cat, risk, flagged, q, from, to), PageRequest.of(0, 50_000, Sort.by(Sort.Direction.DESC, "at")))
			.getContent();
		Csv csv = new Csv().header("time", "actor", "role", "category", "action", "en", "fr", "target", "ip", "risk");
		rows.forEach(e -> csv.row(e.getAt(), e.getActor(), e.getRole(), e.getCat().wire(), e.getAction(), e.getEn(), e.getFr(), e.getTarget(),
				e.getIp(), e.getRisk() == null ? null : e.getRisk().wire()));
		audit.record(AuditCat.USER, "audit.export", null,
				new Text("Exported the audit log (" + rows.size() + " entries)", "Journal d’audit exporté (" + rows.size() + " entrées)"), Risk.MEDIUM);
		return ResponseEntity.ok()
			.header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"audit-log.csv\"")
			.contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
			.body(csv.bytes());
	}

	/** {@code flagged}: entries with any risk (what the page's "Flagged only" shows). */
	private static Specification<AuditEntry> filter(AuditCat cat, Risk risk, Boolean flagged, String q, Instant from, Instant to) {
		Specification<AuditEntry> spec = (root, query, cb) -> cb.conjunction();
		if (cat != null) {
			spec = spec.and((r, qy, cb) -> cb.equal(r.get("cat"), cat));
		}
		if (risk != null) {
			spec = spec.and((r, qy, cb) -> cb.equal(r.get("risk"), risk));
		}
		if (Boolean.TRUE.equals(flagged)) {
			spec = spec.and((r, qy, cb) -> cb.isNotNull(r.get("risk")));
		}
		if (from != null) {
			spec = spec.and((r, qy, cb) -> cb.greaterThanOrEqualTo(r.get("at"), from));
		}
		if (to != null) {
			spec = spec.and((r, qy, cb) -> cb.lessThan(r.get("at"), to));
		}
		if (q != null && !q.isBlank()) {
			String like = "%" + q.trim().toLowerCase() + "%";
			spec = spec.and((r, qy, cb) -> cb.or(
					cb.like(cb.lower(r.get("actor")), like),
					cb.like(cb.lower(r.get("en")), like),
					cb.like(cb.lower(r.get("fr")), like)));
		}
		return spec;
	}
}
