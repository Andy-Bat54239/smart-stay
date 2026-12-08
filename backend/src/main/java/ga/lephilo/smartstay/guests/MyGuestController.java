package ga.lephilo.smartstay.guests;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import ga.lephilo.smartstay.guests.GuestDtos.GuestDto;

/** A signed-in guest's own profile (guests have no access to the directory). */
@RestController
public class MyGuestController {

	private final GuestService guests;

	public MyGuestController(GuestService guests) {
		this.guests = guests;
	}

	@GetMapping("/api/me/guest")
	public GuestDto mine() {
		return guests.mine();
	}
}
