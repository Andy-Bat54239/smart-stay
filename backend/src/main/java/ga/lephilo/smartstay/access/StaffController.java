package ga.lephilo.smartstay.access;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import ga.lephilo.smartstay.access.StaffDtos.CreateStaff;
import ga.lephilo.smartstay.access.StaffDtos.Staff;
import ga.lephilo.smartstay.access.StaffDtos.UpdateStaff;
import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/staff")
@RequiresPermission(module = Module.SECURITY)
public class StaffController {

	private final StaffService staff;

	public StaffController(StaffService staff) {
		this.staff = staff;
	}

	@GetMapping
	public List<Staff> list() {
		return staff.list();
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	@RequiresPermission(module = Module.SECURITY, level = Perm.EDIT)
	public Staff create(@Valid @RequestBody CreateStaff body) {
		return staff.create(body);
	}

	@PatchMapping("/{id}")
	@RequiresPermission(module = Module.SECURITY, level = Perm.EDIT)
	public Staff update(@PathVariable UUID id, @Valid @RequestBody UpdateStaff body) {
		return staff.update(id, body);
	}

	@PostMapping("/{id}/invite")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@RequiresPermission(module = Module.SECURITY, level = Perm.EDIT)
	public void reinvite(@PathVariable UUID id) {
		staff.reinvite(id);
	}

	@PostMapping("/{id}/revoke-sessions")
	@RequiresPermission(module = Module.SECURITY, level = Perm.EDIT)
	public Map<String, Integer> revokeSessions(@PathVariable UUID id) {
		return Map.of("revoked", staff.revokeSessions(id));
	}
}
