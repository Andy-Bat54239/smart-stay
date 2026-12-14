package ga.lephilo.smartstay.security;

import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import ga.lephilo.smartstay.access.Module;
import ga.lephilo.smartstay.access.Perm;
import ga.lephilo.smartstay.access.RequiresPermission;

/** Access requests (any staff member asks; admins decide) and the personal grants they create. */
@RestController
public class AccessController {

	private final AccessService access;

	public AccessController(AccessService access) {
		this.access = access;
	}

	@PostMapping("/api/access-requests")
	@ResponseStatus(HttpStatus.CREATED)
	public AccessService.RequestDto ask(@Valid @RequestBody AccessService.NewRequest body) {
		return access.ask(body);
	}

	@GetMapping("/api/access-requests/mine")
	public List<AccessService.RequestDto> mine() {
		return access.mine();
	}

	@DeleteMapping("/api/access-requests/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void withdraw(@PathVariable UUID id) {
		access.withdraw(id);
	}

	@GetMapping("/api/access-requests")
	@RequiresPermission(module = Module.SECURITY)
	public List<AccessService.RequestDto> list(@RequestParam(required = false) String status) {
		return access.list(status);
	}

	@PostMapping("/api/access-requests/{id}/approve")
	@RequiresPermission(module = Module.SECURITY, level = Perm.EDIT)
	public AccessService.GrantDto approve(@PathVariable UUID id, @RequestBody(required = false) AccessService.Approve body) {
		return access.approve(id, body);
	}

	@PostMapping("/api/access-requests/{id}/deny")
	@RequiresPermission(module = Module.SECURITY, level = Perm.EDIT)
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void deny(@PathVariable UUID id, @Valid @RequestBody(required = false) AccessService.Deny body) {
		access.deny(id, body);
	}

	@GetMapping("/api/access-grants")
	@RequiresPermission(module = Module.SECURITY)
	public List<AccessService.GrantDto> grants() {
		return access.activeGrants();
	}

	@DeleteMapping("/api/access-grants/{id}")
	@RequiresPermission(module = Module.SECURITY, level = Perm.EDIT)
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void revoke(@PathVariable UUID id) {
		access.revoke(id);
	}
}
