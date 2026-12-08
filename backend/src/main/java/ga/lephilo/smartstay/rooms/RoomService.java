package ga.lephilo.smartstay.rooms;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ga.lephilo.smartstay.activity.ActivityKind;
import ga.lephilo.smartstay.activity.ActivityService;
import ga.lephilo.smartstay.audit.AuditCat;
import ga.lephilo.smartstay.audit.AuditService;
import ga.lephilo.smartstay.audit.AuditService.Text;
import ga.lephilo.smartstay.common.ApiException;

@Service
public class RoomService {

	/** Frontend {@code Room}. */
	public record RoomDto(UUID id, String number, RoomType type, int floor, long price, int capacity, RoomStatus status,
			List<String> amenities, View view) {

		public record View(String en, String fr) {
		}

		public static RoomDto of(Room r) {
			return new RoomDto(r.getId(), r.getNumber(), r.getType(), r.getFloor(), r.getPrice(), r.getCapacity(), r.getStatus(),
					List.copyOf(r.getAmenities()), r.getViewEn() == null ? null : new View(r.getViewEn(), r.getViewFr()));
		}
	}

	private final RoomRepository rooms;
	private final AuditService audit;
	private final ActivityService activity;

	public RoomService(RoomRepository rooms, AuditService audit, ActivityService activity) {
		this.rooms = rooms;
		this.audit = audit;
		this.activity = activity;
	}

	@Transactional(readOnly = true)
	public List<RoomDto> list() {
		return rooms.findAllByOrderByNumber().stream().map(RoomDto::of).toList();
	}

	public Room get(UUID id) {
		return rooms.findById(id).orElseThrow(() -> ApiException.notFound("Room"));
	}

	/**
	 * Housekeeping and front-desk status changes. "Occupied" only comes from a check-in, and an
	 * occupied room only leaves that state through a check-out or maintenance.
	 */
	@Transactional
	public RoomDto setStatus(UUID id, RoomStatus status) {
		Room room = get(id);
		if (room.getStatus() == status) {
			return RoomDto.of(room);
		}
		if (status == RoomStatus.OCCUPIED) {
			throw ApiException.badRequest("use-check-in", "A room becomes occupied when a guest checks in");
		}
		if (room.getStatus() == RoomStatus.OCCUPIED && status != RoomStatus.MAINTENANCE) {
			throw ApiException.conflict("room-occupied", "Room " + room.getNumber() + " is occupied: check the guest out first");
		}
		RoomStatus before = room.getStatus();
		room.setStatus(status);
		activity.log(ActivityKind.ROOM, "Room " + room.getNumber() + " → " + status.wire(), "Chambre " + room.getNumber() + " → " + status.wire());
		audit.record(AuditCat.ROOM, "room.status", room.getId().toString(),
				new Text("Room " + room.getNumber() + ": " + before.wire() + " → " + status.wire(),
						"Chambre " + room.getNumber() + " : " + before.wire() + " → " + status.wire()), null);
		return RoomDto.of(room);
	}
}
