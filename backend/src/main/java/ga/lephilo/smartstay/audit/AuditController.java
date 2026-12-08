package ga.lephilo.smartstay.audit;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ga.lephilo.smartstay.access.Module;
import ga.lephilo.smartstay.access.RequiresPermission;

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

	public AuditController(AuditEntryRepository repository) {
		this.repository = repository;
	}

	@GetMapping
	public PageOf<Entry> list(
			@RequestParam(required = false) AuditCat cat,
			@RequestParam(required = false) Risk risk,
			@RequestParam(required = false) String q,
			@RequestParam(required = false) Instant from,
			@RequestParam(required = false) Instant to,
			@RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "50") int size) {
		Specification<AuditEntry> spec = (root, query, cb) -> cb.conjunction();
		if (cat != null) {
			spec = spec.and((r, qy, cb) -> cb.equal(r.get("cat"), cat));
		}
		if (risk != null) {
			spec = spec.and((r, qy, cb) -> cb.equal(r.get("risk"), risk));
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
		int n = Math.clamp(size, 1, 200);
		Page<AuditEntry> result = repository.findAll(spec, PageRequest.of(Math.max(page, 0), n, Sort.by(Sort.Direction.DESC, "at")));
		return new PageOf<>(result.map(Entry::of).getContent(), result.getTotalElements(), result.getNumber(), n);
	}
}
