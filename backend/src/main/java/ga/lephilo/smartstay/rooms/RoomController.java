package ga.lephilo.smartstay.rooms;

import java.util.List;
import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import ga.lephilo.smartstay.access.Module;
import ga.lephilo.smartstay.access.Perm;
import ga.lephilo.smartstay.access.RequiresPermission;
import ga.lephilo.smartstay.rooms.RoomService.RoomDto;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

@RestController
@RequestMapping("/api/rooms")
@RequiresPermission(module = Module.ROOMS)
public class RoomController {

	public record SetStatus(@NotNull RoomStatus status) {
	}

	private final RoomService rooms;

	public RoomController(RoomService rooms) {
		this.rooms = rooms;
	}

	@GetMapping
	public List<RoomDto> list() {
		return rooms.list();
	}

	@PatchMapping("/{id}/status")
	@RequiresPermission(module = Module.ROOMS, level = Perm.EDIT)
	public RoomDto setStatus(@PathVariable UUID id, @Valid @RequestBody SetStatus body) {
		return rooms.setStatus(id, body.status());
	}
}
