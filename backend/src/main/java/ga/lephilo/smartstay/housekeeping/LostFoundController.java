package ga.lephilo.smartstay.housekeeping;

import java.util.List;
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

import ga.lephilo.smartstay.access.Module;
import ga.lephilo.smartstay.access.Perm;
import ga.lephilo.smartstay.access.RequiresPermission;
import ga.lephilo.smartstay.housekeeping.LostFoundService.LostDto;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

@RestController
@RequestMapping("/api/lost-found")
@RequiresPermission(module = Module.HOUSEKEEPING)
public class LostFoundController {

	/** {@code room}: a room number or a place such as "Common area". */
	public record NewItem(@NotBlank @Size(max = 40) String room, @NotBlank @Size(min = 3, max = 200) String en, @Size(max = 200) String fr) {
	}

	public record SetStatus(@NotNull LostStatus status) {
	}

	private final LostFoundService lost;

	public LostFoundController(LostFoundService lost) {
		this.lost = lost;
	}

	@GetMapping
	public List<LostDto> list() {
		return lost.list();
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	@RequiresPermission(module = Module.HOUSEKEEPING, level = Perm.EDIT)
	public LostDto log(@Valid @RequestBody NewItem body) {
		return lost.log(body.room(), body.en(), body.fr());
	}

	@PatchMapping("/{id}")
	@RequiresPermission(module = Module.HOUSEKEEPING, level = Perm.EDIT)
	public LostDto setStatus(@PathVariable UUID id, @Valid @RequestBody SetStatus body) {
		return lost.setStatus(id, body.status());
	}
}
