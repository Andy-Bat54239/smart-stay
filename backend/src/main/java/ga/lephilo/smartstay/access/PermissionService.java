package ga.lephilo.smartstay.access;

import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The editable permission matrix (Security → Permissions in the frontend), cached in memory
 * because every API call checks it, plus the personal grants approved from access requests: a staff member's
 * effective access is the higher of their role's and their active grants'.
 */
@Service
public class PermissionService {

	/** Extra access for one person; it ends after {@code until} (hotel time), or never when null. */
	public record ActiveGrant(UUID id, Module module, Perm level, LocalDate until) {
	}

	private final RolePermissionRepository repository;
	private final JdbcClient jdbc;
	private final ga.lephilo.smartstay.common.HotelClock clock;
	private final AtomicReference<Map<Role, Map<Module, Perm>>> cache = new AtomicReference<>();
	private final Map<UUID, List<ActiveGrant>> grants = new ConcurrentHashMap<>();

	public PermissionService(RolePermissionRepository repository, JdbcClient jdbc, ga.lephilo.smartstay.common.HotelClock clock) {
		this.repository = repository;
		this.jdbc = jdbc;
		this.clock = clock;
	}

	/** The role's access, or more through one of the person's active grants (staff only). */
	public boolean allows(UUID userId, Role role, Module module, Perm needed) {
		if (allows(role, module, needed)) {
			return true;
		}
		return userId != null && role.isStaff() && activeGrants(userId).stream().anyMatch(g -> g.module() == module && g.level().allows(needed));
	}

	public boolean allows(ga.lephilo.smartstay.auth.SessionUser user, Module module, Perm needed) {
		return allows(user.id(), user.role(), module, needed);
	}

	/** The person's access to every module: their role's, raised by their active grants. */
	public Map<Module, Perm> effective(UUID userId, Role role) {
		Map<Module, Perm> m = new EnumMap<>(forRole(role));
		if (role.isStaff()) {
			activeGrants(userId).forEach(g -> m.merge(g.module(), g.level(), (a, b) -> a.allows(b) ? a : b));
		}
		return m;
	}

	/** Grants not revoked and not past their last day. Never the Security module. */
	public List<ActiveGrant> activeGrants(UUID userId) {
		LocalDate today = clock.today();
		return grants.computeIfAbsent(userId, id -> jdbc.sql("""
				SELECT id, module, level, until FROM access_grant
				WHERE user_id = ? AND revoked_at IS NULL AND module <> 'SECURITY' ORDER BY created_at""")
			.param(id)
			.query((rs, i) -> new ActiveGrant(rs.getObject("id", UUID.class), Module.valueOf(rs.getString("module")),
					Perm.valueOf(rs.getString("level")), rs.getObject("until", LocalDate.class)))
			.list())
			.stream().filter(g -> g.until() == null || !g.until().isBefore(today)).toList();
	}

	/** Call after a grant of this person is added, revoked or ends. */
	public void grantsChanged(UUID userId) {
		grants.remove(userId);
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
