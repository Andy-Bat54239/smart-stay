package ga.lephilo.smartstay.rooms;

import ga.lephilo.smartstay.notifications.NoticeService;
import ga.lephilo.smartstay.notifications.NoticeKind;
import ga.lephilo.smartstay.events.Topic;
import ga.lephilo.smartstay.events.Live;
import ga.lephilo.smartstay.access.Role;
import java.util.Set;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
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
			List<String> amenities, View view, String maintenanceNote) {

		public record View(String en, String fr) {
		}

		public static RoomDto of(Room r) {
			return new RoomDto(r.getId(), r.getNumber(), r.getType(), r.getFloor(), r.getPrice(), r.getCapacity(), r.getStatus(),
					List.copyOf(r.getAmenities()), r.getViewEn() == null ? null : new View(r.getViewEn(), r.getViewFr()), r.getMaintenanceNote());
		}
	}

	private final RoomRepository rooms;
	private final AuditService audit;
	private final ActivityService activity;
	private final NoticeService notices;
	private final Live live;
	private final ApplicationEventPublisher events;

	public RoomService(RoomRepository rooms, AuditService audit, ActivityService activity, NoticeService notices, Live live,
			ApplicationEventPublisher events) {
		this.events = events;
		this.notices = notices;
		this.live = live;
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

	@Transactional
	public RoomDto setStatus(UUID id, RoomStatus status) {
		return setStatus(id, status, null);
	}

	/**
	 * Housekeeping and front-desk status changes. "Occupied" only comes from a check-in, and an
	 * occupied room only leaves that state through a check-out or maintenance. A note says why a
	 * room goes into maintenance (shown on the board and in the notice).
	 */
	@Transactional
	public RoomDto setStatus(UUID id, RoomStatus status, String note) {
		Room room = get(id);
		String why = note == null || note.isBlank() ? null : note.strip();
		if (room.getStatus() == status) {
			if (status == RoomStatus.MAINTENANCE && why != null && !why.equals(room.getMaintenanceNote())) {
				room.setMaintenanceNote(why);
				live.changed(Topic.ROOMS, Topic.HOUSEKEEPING);
			}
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
		room.setMaintenanceNote(status == RoomStatus.MAINTENANCE ? why : null);
		String n = room.getNumber();
		String reason = status == RoomStatus.MAINTENANCE && why != null ? " (" + why + ")" : "";
		activity.log(ActivityKind.ROOM, "Room " + n + " → " + status.wire() + reason, "Chambre " + n + " → " + status.wire() + reason);
		audit.record(AuditCat.ROOM, "room.status", room.getId().toString(),
				new Text("Room " + n + ": " + before.wire() + " → " + status.wire() + reason,
						"Chambre " + n + " : " + before.wire() + " → " + status.wire() + reason), null);
		events.publishEvent(new RoomStatusChanged(room.getId(), before, status));
		if (status == RoomStatus.MAINTENANCE) {
			notices.post(NoticeKind.MAINTENANCE, union(NoticeService.FRONT_DESK, NoticeService.HOUSEKEEPING), true,
					"Room " + n + " is out of order" + (why == null ? " (maintenance)" : ": " + why),
					"Chambre " + n + " hors service" + (why == null ? " (maintenance)" : " : " + why), "/rooms");
		}
		else if (status == RoomStatus.AVAILABLE && before == RoomStatus.DIRTY) {
			notices.post(NoticeKind.HOUSEKEEPING, NoticeService.FRONT_DESK, "Room " + n + " is clean and ready", "Chambre " + n + " propre et prête");
		}
		else if (status == RoomStatus.AVAILABLE && before == RoomStatus.MAINTENANCE) {
			notices.post(NoticeKind.MAINTENANCE, NoticeService.FRONT_DESK, "Room " + n + " is back in service", "Chambre " + n + " de nouveau disponible");
		}
		live.changed(Topic.ROOMS, Topic.HOUSEKEEPING);
		return RoomDto.of(room);
	}

	private static Set<Role> union(Set<Role> a, Set<Role> b) {
		Set<Role> out = EnumSet.noneOf(Role.class);
		out.addAll(a);
		out.addAll(b);
		return out;
	}
}
