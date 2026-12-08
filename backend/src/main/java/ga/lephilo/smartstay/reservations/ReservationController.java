package ga.lephilo.smartstay.reservations;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import ga.lephilo.smartstay.access.Module;
import ga.lephilo.smartstay.access.Perm;
import ga.lephilo.smartstay.access.RequiresPermission;
import ga.lephilo.smartstay.reservations.ReservationDtos.AssignRoom;
import ga.lephilo.smartstay.reservations.ReservationDtos.ChangeStatus;
import ga.lephilo.smartstay.reservations.ReservationDtos.NewReservation;
import ga.lephilo.smartstay.reservations.ReservationDtos.ReservationDto;
import jakarta.validation.Valid;

/** Guests have "edit" on reservations by default, but the service limits them to their own bookings. */
@RestController
@RequestMapping("/api/reservations")
@RequiresPermission(module = Module.RESERVATIONS)
public class ReservationController {

	private final ReservationService reservations;

	public ReservationController(ReservationService reservations) {
		this.reservations = reservations;
	}

	@GetMapping
	public List<ReservationDto> list(@RequestParam(required = false) LocalDate from, @RequestParam(required = false) LocalDate to,
			@RequestParam(required = false) ResStatus status, @RequestParam(required = false) UUID guestId) {
		return reservations.list(from, to, status, guestId);
	}

	@GetMapping("/{id}")
	public ReservationDto get(@PathVariable UUID id) {
		return reservations.get(id);
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	@RequiresPermission(module = Module.RESERVATIONS, level = Perm.EDIT)
	public ReservationDto create(@Valid @RequestBody NewReservation body) {
		return reservations.create(body);
	}

	@PostMapping("/{id}/assign")
	@RequiresPermission(module = Module.RESERVATIONS, level = Perm.EDIT)
	public ReservationDto assign(@PathVariable UUID id, @Valid @RequestBody AssignRoom body) {
		requireStaff();
		return reservations.assign(id, body.roomId());
	}

	@PostMapping("/{id}/status")
	@RequiresPermission(module = Module.RESERVATIONS, level = Perm.EDIT)
	public ReservationDto status(@PathVariable UUID id, @Valid @RequestBody ChangeStatus body) {
		return reservations.changeStatus(id, body.status());
	}

	private static void requireStaff() {
		if (!ga.lephilo.smartstay.auth.CurrentUser.require().role().isStaff()) {
			throw new ga.lephilo.smartstay.common.ApiException(HttpStatus.FORBIDDEN, "forbidden", "Only staff assign rooms");
		}
	}
}
