package ga.lephilo.smartstay.loyalty;

import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import ga.lephilo.smartstay.access.Module;
import ga.lephilo.smartstay.access.Perm;
import ga.lephilo.smartstay.access.RequiresPermission;
import ga.lephilo.smartstay.loyalty.LoyaltyService.Goodwill;
import ga.lephilo.smartstay.loyalty.LoyaltyService.History;

@RestController
public class LoyaltyController {

	private final LoyaltyService loyalty;

	public LoyaltyController(LoyaltyService loyalty) {
		this.loyalty = loyalty;
	}

	@GetMapping("/api/guests/{id}/loyalty")
	@RequiresPermission(module = Module.GUESTS)
	public History history(@PathVariable UUID id) {
		return loyalty.forGuest(id);
	}

	@PostMapping("/api/guests/{id}/loyalty")
	@RequiresPermission(module = Module.GUESTS, level = Perm.EDIT)
	public History goodwill(@PathVariable UUID id, @RequestBody Goodwill body) {
		return loyalty.goodwill(id, body);
	}

	@GetMapping("/api/me/loyalty")
	public History mine() {
		return loyalty.mine();
	}
}
