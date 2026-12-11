package ga.lephilo.smartstay.events;

import java.util.Set;
import java.util.UUID;

import ga.lephilo.smartstay.access.Module;
import ga.lephilo.smartstay.access.Perm;
import ga.lephilo.smartstay.access.PermissionService;
import ga.lephilo.smartstay.access.Role;
import ga.lephilo.smartstay.common.WireEnum;

/**
 * What changed, pushed to open pages over {@code /api/events} so they reload that data. A topic is
 * sent to a role only when it can view the module the data belongs to (guests also get their own
 * bookings and bills).
 */
public enum Topic implements WireEnum {
	ROOMS(Module.ROOMS),
	RESERVATIONS(Module.RESERVATIONS),
	GUESTS(Module.GUESTS),
	BILLING(Module.BILLING),
	HOUSEKEEPING(Module.HOUSEKEEPING),
	STOCK(Module.HOUSEKEEPING),
	LOST(Module.HOUSEKEEPING),
	/** Automated messages and broadcasts (staff only). */
	MESSAGING(Module.NOTIFICATIONS),
	/** Scheduled reports (their set-up and last runs). */
	REPORTS(Module.REPORTS),
	/** A new occupancy forecast, its events and price decisions. */
	FORECAST(Module.FORECASTING),
	/** Assistant conversations in the staff inbox, and the FAQ (staff only; a guest's own chat gets {@code chat}). */
	ASSISTANT(Module.ASSISTANT),
	/** Access requests, personal grants, signed-in devices, alerts and security settings (staff only). */
	SECURITY(Module.SECURITY);

	private static final Set<Topic> GUEST_OWN = Set.of(RESERVATIONS, BILLING);

	private final Module module;

	Topic(Module module) {
		this.module = module;
	}

	public boolean visibleTo(UUID userId, Role role, PermissionService permissions) {
		if ((this == MESSAGING || this == ASSISTANT || this == SECURITY) && !role.isStaff()) {
			return false;
		}
		if (permissions.allows(userId, role, module, Perm.VIEW) || (role == Role.GUEST && GUEST_OWN.contains(this))) {
			return true;
		}
		// billing's folio list follows the bookings (finance sees billing, not reservations)
		return this == RESERVATIONS && role.isStaff() && permissions.allows(userId, role, Module.BILLING, Perm.VIEW);
	}

	@Override
	public String wire() {
		return name().toLowerCase();
	}
}
