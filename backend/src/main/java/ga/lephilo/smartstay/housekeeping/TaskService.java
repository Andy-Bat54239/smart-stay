package ga.lephilo.smartstay.housekeeping;

import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ga.lephilo.smartstay.access.Role;
import ga.lephilo.smartstay.audit.AuditCat;
import ga.lephilo.smartstay.audit.AuditService;
import ga.lephilo.smartstay.audit.AuditService.Text;
import ga.lephilo.smartstay.auth.AppUser;
import ga.lephilo.smartstay.auth.AppUserRepository;
import ga.lephilo.smartstay.auth.CurrentUser;
import ga.lephilo.smartstay.auth.SessionUser;
import ga.lephilo.smartstay.auth.UserStatus;
import ga.lephilo.smartstay.common.ApiException;
import ga.lephilo.smartstay.common.HotelClock;
import ga.lephilo.smartstay.events.Live;
import ga.lephilo.smartstay.events.Topic;
import ga.lephilo.smartstay.reservations.ResStatus;
import ga.lephilo.smartstay.reservations.Reservation;
import ga.lephilo.smartstay.reservations.ReservationRepository;
import ga.lephilo.smartstay.rooms.Room;
import ga.lephilo.smartstay.rooms.RoomRepository;
import ga.lephilo.smartstay.rooms.RoomService;
import ga.lephilo.smartstay.rooms.RoomStatus;
import ga.lephilo.smartstay.rooms.RoomStatusChanged;
import ga.lephilo.smartstay.rooms.RoomType;

/**
 * The housekeeping board. Every dirty room has one open task; it moves to do → in progress →
 * inspection → done, and "done" (inspected) makes the room available through
 * {@link RoomService#setStatus}, which tells the front desk.
 */
@Service
public class TaskService {

	/** Frontend board card. {@code priority}: "high" (a guest arrives in this room today), "medium" (an unassigned arrival of this type today) or null. */
	public record TaskDto(UUID id, UUID roomId, String roomNumber, RoomType roomType, RoomStatus roomStatus, TaskStage stage, UUID assigneeId,
			String assignee, String priority, Instant createdAt, Instant startedAt, Instant cleanedAt) {
	}

	public record TeamMember(UUID id, String name, String shift) {
	}

	private static final Set<ResStatus> ARRIVING = Set.of(ResStatus.PENDING, ResStatus.CONFIRMED);

	private final HousekeepingTaskRepository tasks;
	private final RoomRepository rooms;
	private final RoomService roomService;
	private final AppUserRepository users;
	private final ReservationRepository reservations;
	private final AuditService audit;
	private final HotelClock clock;
	private final Live live;

	public TaskService(HousekeepingTaskRepository tasks, RoomRepository rooms, RoomService roomService, AppUserRepository users,
			ReservationRepository reservations, AuditService audit, HotelClock clock, Live live) {
		this.tasks = tasks;
		this.rooms = rooms;
		this.roomService = roomService;
		this.users = users;
		this.reservations = reservations;
		this.audit = audit;
		this.clock = clock;
		this.live = live;
	}

	// ── Following room status ────────────────────────────────────────────────

	/**
	 * Runs inside the transaction that changed the room. Dirty → a task (kept through maintenance);
	 * available, reserved or occupied without an inspection → the open task is cancelled.
	 */
	@EventListener
	public void onRoomStatus(RoomStatusChanged e) {
		var open = tasks.findFirstByRoomIdAndStageIn(e.roomId(), TaskStage.OPEN);
		if (e.after() == RoomStatus.DIRTY && open.isEmpty()) {
			tasks.save(new HousekeepingTask(e.roomId()));
		}
		else if (e.after() != RoomStatus.DIRTY && e.after() != RoomStatus.MAINTENANCE && open.isPresent()) {
			open.get().setStage(TaskStage.CANCELLED);
		}
		live.changed(Topic.HOUSEKEEPING);
	}

	// ── Board ────────────────────────────────────────────────────────────────

	@Transactional(readOnly = true)
	public List<TaskDto> open() {
		List<HousekeepingTask> list = tasks.findByStageIn(TaskStage.OPEN);
		Map<UUID, Room> roomById = rooms.findAllById(list.stream().map(HousekeepingTask::getRoomId).toList()).stream()
				.collect(Collectors.toMap(Room::getId, Function.identity()));
		Map<UUID, String> names = names(list.stream().map(HousekeepingTask::getAssigneeId).collect(Collectors.toSet()));
		List<Reservation> arrivals = reservations.findByCheckInAndStatusIn(clock.today(), ARRIVING);
		return list.stream()
				.filter(t -> roomById.containsKey(t.getRoomId()))
				.map(t -> toDto(t, roomById.get(t.getRoomId()), names, arrivals))
				.sorted((a, b) -> a.roomNumber().compareTo(b.roomNumber()))
				.toList();
	}

	@Transactional
	public TaskDto stage(UUID id, TaskStage next) {
		SessionUser me = CurrentUser.require();
		HousekeepingTask t = find(id);
		Room room = rooms.findById(t.getRoomId()).orElseThrow(() -> ApiException.notFound("Room"));
		TaskStage from = t.getStage();
		if (!from.isOpen()) {
			throw ApiException.conflict("task-closed", "This task is already " + from.wire());
		}
		if (from == next) {
			return toDto(t, room);
		}
		if (next == TaskStage.CANCELLED) {
			throw ApiException.badRequest("invalid-stage", "Tasks are cancelled by changing the room status");
		}
		if (room.getStatus() == RoomStatus.MAINTENANCE) {
			throw ApiException.conflict("room-in-maintenance", "Room " + room.getNumber() + " is in maintenance");
		}
		if (next == TaskStage.DONE && from != TaskStage.INSPECTION) {
			throw ApiException.conflict("inspect-first", "Room " + room.getNumber() + " must be inspected before it is ready");
		}

		Instant now = Instant.now();
		switch (next) {
			case TODO -> {
				t.setStartedAt(null);
				t.setCleanedAt(null);
			}
			case IN_PROGRESS -> {
				if (t.getStartedAt() == null) {
					t.setStartedAt(now);
				}
				t.setCleanedAt(null);
				if (t.getAssigneeId() == null && me.role() == Role.HOUSEKEEPING) {
					t.setAssigneeId(me.id());
				}
			}
			case INSPECTION -> {
				if (t.getStartedAt() == null) {
					t.setStartedAt(now);
				}
				t.setCleanedAt(now);
				if (t.getAssigneeId() == null && me.role() == Role.HOUSEKEEPING) {
					t.setAssigneeId(me.id());
				}
			}
			case DONE -> {
				t.setDoneAt(now);
				t.setInspectedBy(me.id());
			}
			default -> { }
		}
		t.setStage(next);
		tasks.flush(); // closed before the room change below looks for open tasks
		audit.record(AuditCat.ROOM, "housekeeping.stage", room.getId().toString(),
				new Text("Room " + room.getNumber() + " cleaning: " + from.wire() + " → " + next.wire(),
						"Ménage chambre " + room.getNumber() + " : " + from.wire() + " → " + next.wire()), null);
		if (next == TaskStage.DONE) {
			roomService.setStatus(room.getId(), RoomStatus.AVAILABLE);
		}
		live.changed(Topic.HOUSEKEEPING);
		return toDto(t, room);
	}

	/** Gives the task to a housekeeper, or to nobody ({@code assigneeId} null). */
	@Transactional
	public TaskDto assign(UUID id, UUID assigneeId) {
		HousekeepingTask t = find(id);
		if (!t.getStage().isOpen()) {
			throw ApiException.conflict("task-closed", "This task is already " + t.getStage().wire());
		}
		Room room = rooms.findById(t.getRoomId()).orElseThrow(() -> ApiException.notFound("Room"));
		String name = null;
		if (assigneeId != null) {
			AppUser u = users.findById(assigneeId)
					.filter(x -> x.getRole() == Role.HOUSEKEEPING && x.getStatus() == UserStatus.ACTIVE)
					.orElseThrow(() -> ApiException.badRequest("invalid-assignee", "Tasks go to active housekeeping staff"));
			name = u.getName();
		}
		if (java.util.Objects.equals(t.getAssigneeId(), assigneeId)) {
			return toDto(t, room);
		}
		t.setAssigneeId(assigneeId);
		audit.record(AuditCat.ROOM, "housekeeping.assign", room.getId().toString(),
				name == null ? new Text("Room " + room.getNumber() + " cleaning unassigned", "Ménage chambre " + room.getNumber() + " non attribué")
						: new Text("Room " + room.getNumber() + " cleaning assigned to " + name, "Ménage chambre " + room.getNumber() + " attribué à " + name),
				null);
		live.changed(Topic.HOUSEKEEPING);
		return toDto(t, room);
	}

	/** Active housekeeping staff (the housekeeping role can't read the staff list). */
	@Transactional(readOnly = true)
	public List<TeamMember> team() {
		return users.findByRoleAndStatusOrderByName(Role.HOUSEKEEPING, UserStatus.ACTIVE).stream()
				.map(u -> new TeamMember(u.getId(), u.getName(), u.getShift() == null ? null : u.getShift().wire()))
				.toList();
	}

	// ── Helpers ──────────────────────────────────────────────────────────────

	private HousekeepingTask find(UUID id) {
		return tasks.findById(id).orElseThrow(() -> ApiException.notFound("Task"));
	}

	Map<UUID, String> names(Set<UUID> ids) {
		Set<UUID> wanted = new HashSet<>(ids);
		wanted.remove(null);
		Map<UUID, String> out = new HashMap<>();
		users.findAllById(wanted).forEach(u -> out.put(u.getId(), u.getName()));
		return out;
	}

	private TaskDto toDto(HousekeepingTask t, Room room) {
		return toDto(t, room, names(t.getAssigneeId() == null ? Set.of() : Set.of(t.getAssigneeId())),
				reservations.findByCheckInAndStatusIn(clock.today(), ARRIVING));
	}

	private static TaskDto toDto(HousekeepingTask t, Room room, Map<UUID, String> names, List<Reservation> arrivals) {
		return new TaskDto(t.getId(), room.getId(), room.getNumber(), room.getType(), room.getStatus(), t.getStage(), t.getAssigneeId(),
				t.getAssigneeId() == null ? null : names.get(t.getAssigneeId()), priority(room, arrivals), t.getCreatedAt(), t.getStartedAt(),
				t.getCleanedAt());
	}

	/** Same rule as the demo board: someone arrives in this room today, or an arrival of this type still needs a room. */
	static String priority(Room room, List<Reservation> arrivals) {
		if (arrivals.stream().anyMatch(r -> room.getId().equals(r.getRoomId()))) {
			return "high";
		}
		if (arrivals.stream().anyMatch(r -> r.getRoomId() == null && r.getRoomType() == room.getType())) {
			return "medium";
		}
		return null;
	}
}
