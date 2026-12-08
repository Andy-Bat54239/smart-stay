package ga.lephilo.smartstay.reservations;

import java.util.UUID;

import org.springframework.stereotype.Component;

import ga.lephilo.smartstay.auth.CurrentUser;
import ga.lephilo.smartstay.auth.SessionUser;
import ga.lephilo.smartstay.common.ApiException;

/** Finds reservations for the signed-in user: staff see all, guests only their own (404 for anyone else's). */
@Component
public class ReservationAccess {

	private final ReservationRepository reservations;

	public ReservationAccess(ReservationRepository reservations) {
		this.reservations = reservations;
	}

	public Reservation find(UUID id) {
		return reservations.findById(id).orElseThrow(() -> ApiException.notFound("Reservation"));
	}

	public Reservation visible(UUID id) {
		SessionUser me = CurrentUser.require();
		Reservation r = find(id);
		if (!me.role().isStaff() && !r.getGuestId().equals(me.guestId())) {
			throw ApiException.notFound("Reservation");
		}
		return r;
	}
}
