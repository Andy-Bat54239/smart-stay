package ga.lephilo.smartstay.billing;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import ga.lephilo.smartstay.access.Module;
import ga.lephilo.smartstay.access.Perm;
import ga.lephilo.smartstay.access.PermissionService;
import ga.lephilo.smartstay.access.Role;
import ga.lephilo.smartstay.auth.CurrentUser;
import ga.lephilo.smartstay.auth.SessionUser;
import ga.lephilo.smartstay.common.ApiException;
import ga.lephilo.smartstay.reservations.Reservation;
import ga.lephilo.smartstay.reservations.ReservationAccess;

/**
 * Who may see or change a folio. Staff need the billing module at the given level; guests have no
 * billing access in the matrix but may read the folio of, and pay for, their own bookings.
 */
@Component
public class BillingAccess {

	private final ReservationAccess reservations;
	private final PermissionService permissions;

	public BillingAccess(ReservationAccess reservations, PermissionService permissions) {
		this.reservations = reservations;
		this.permissions = permissions;
	}

	public Reservation reservation(UUID id, Perm staffLevel) {
		SessionUser me = CurrentUser.require();
		if (me.role().isStaff()) {
			requireStaff(me, staffLevel);
			return reservations.find(id);
		}
		return reservations.visible(id);
	}

	public void requireStaff(SessionUser me, Perm level) {
		if (!me.role().isStaff() || !permissions.allows(me.role(), Module.BILLING, level)) {
			throw new ApiException(HttpStatus.FORBIDDEN, "forbidden", "Your role can't " + (level == Perm.EDIT ? "change" : "open") + " billing");
		}
	}

	/** Refunds: finance, manager and admin only, whatever the matrix says about billing. */
	/** Refunds, tax lines and promo codes: finance, managers and admins. */
	public static boolean mayRefund(Role role) {
		return role == Role.FINANCE || role == Role.MANAGER || role == Role.ADMIN;
	}
}
