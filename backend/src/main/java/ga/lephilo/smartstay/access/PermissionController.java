package ga.lephilo.smartstay.access;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import ga.lephilo.smartstay.audit.AuditCat;
import ga.lephilo.smartstay.audit.AuditService;
import ga.lephilo.smartstay.audit.AuditService.Text;
import ga.lephilo.smartstay.audit.Risk;
import ga.lephilo.smartstay.common.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

/** The permission matrix (Security → Permissions): role × module → none / view / edit. */
@RestController
@RequestMapping("/api/permissions")
@RequiresPermission(module = Module.SECURITY)
public class PermissionController {

	public record SetPerm(@NotNull Perm perm) {
	}

	private final PermissionService permissions;
	private final AuditService audit;

	public PermissionController(PermissionService permissions, AuditService audit) {
		this.permissions = permissions;
		this.audit = audit;
	}

	/** {@code {"receptionist": {"billing": "edit", …}, …}} */
	@GetMapping
	public Map<String, Map<String, String>> matrix() {
		Map<String, Map<String, String>> out = new LinkedHashMap<>();
		permissions.matrix().forEach((role, row) -> {
			Map<String, String> r = new LinkedHashMap<>();
			row.forEach((m, p) -> r.put(m.wire(), p.wire()));
			out.put(role.wire(), r);
		});
		return out;
	}

	@PutMapping("/{role}/{module}")
	@RequiresPermission(module = Module.SECURITY, level = Perm.EDIT)
	@Transactional
	public Map<String, Map<String, String>> set(@PathVariable Role role, @PathVariable Module module, @Valid @RequestBody SetPerm body) {
		if (role == Role.ADMIN && module == Module.SECURITY && body.perm() != Perm.EDIT) {
			throw ApiException.badRequest("locked-permission", "Administrators always keep full access to Security");
		}
		Perm before = permissions.get(role, module);
		if (before != body.perm()) {
			permissions.set(role, module, body.perm());
			audit.record(AuditCat.SETTINGS, "permission.set", role.wire() + "/" + module.wire(),
					new Text("Permission " + role.wire() + "/" + module.wire() + " → " + body.perm().wire(),
							"Permission " + role.wire() + "/" + module.wire() + " → " + body.perm().wire()), Risk.MEDIUM);
		}
		return matrix();
	}
}
