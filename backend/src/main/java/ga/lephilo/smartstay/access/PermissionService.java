package ga.lephilo.smartstay.access;

import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The editable permission matrix (Security → Permissions in the frontend), cached in memory
 * because every API call checks it.
 */
@Service
public class PermissionService {

	private final RolePermissionRepository repository;
	private final AtomicReference<Map<Role, Map<Module, Perm>>> cache = new AtomicReference<>();

	public PermissionService(RolePermissionRepository repository) {
		this.repository = repository;
	}

	public Map<Role, Map<Module, Perm>> matrix() {
		Map<Role, Map<Module, Perm>> m = cache.get();
		if (m == null) {
			m = load();
			cache.set(m);
		}
		return m;
	}

	public Map<Module, Perm> forRole(Role role) {
		return matrix().get(role);
	}

	public Perm get(Role role, Module module) {
		return forRole(role).getOrDefault(module, Perm.NONE);
	}

	public boolean allows(Role role, Module module, Perm needed) {
		return get(role, module).allows(needed);
	}

	@Transactional
	public void set(Role role, Module module, Perm perm) {
		RolePermission rp = repository.findById(new RolePermission.Key(role, module))
				.orElseGet(() -> new RolePermission(role, module, perm));
		rp.setPerm(perm);
		repository.save(rp);
		cache.set(null);
	}

	private Map<Role, Map<Module, Perm>> load() {
		Map<Role, Map<Module, Perm>> m = new EnumMap<>(Role.class);
		for (Role r : Role.values()) {
			Map<Module, Perm> row = new EnumMap<>(Module.class);
			for (Module mod : Module.values()) {
				row.put(mod, Perm.NONE);
			}
			m.put(r, row);
		}
		repository.findAll().forEach(rp -> m.get(rp.getRole()).put(rp.getModule(), rp.getPerm()));
		return m;
	}
}
