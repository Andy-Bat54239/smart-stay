package ga.lephilo.smartstay.reservations;

import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ga.lephilo.smartstay.common.ApiException;
import ga.lephilo.smartstay.rooms.Room;
import ga.lephilo.smartstay.rooms.RoomRepository;
import ga.lephilo.smartstay.rooms.RoomType;

/** Which rooms and room types are free for a range of nights. */
@Service
public class AvailabilityService {

	/** Free units of a room type for the whole stay, with its lowest price and largest capacity. */
	public record TypeAvailability(RoomType type, int available, long price, int capacity) {
	}

	private static final UUID NONE = new UUID(0, 0);
	public static final int MAX_NIGHTS = 60;

	private final RoomRepository rooms;
	private final ReservationRepository reservations;

	public AvailabilityService(RoomRepository rooms, ReservationRepository reservations) {
		this.rooms = rooms;
		this.reservations = reservations;
	}

	public static void checkRange(LocalDate from, LocalDate to) {
		if (from == null || to == null || !to.isAfter(from)) {
			throw ApiException.badRequest("invalid-dates", "The departure date must be after the arrival date");
		}
		if (from.plusDays(MAX_NIGHTS).isBefore(to)) {
			throw ApiException.badRequest("stay-too-long", "Stays are limited to " + MAX_NIGHTS + " nights");
		}
	}

	/** Port of {@code availableRooms()}: bookable rooms with no live reservation on those nights. */
	@Transactional(readOnly = true)
	public List<Room> freeRooms(LocalDate from, LocalDate to, UUID ignoreReservation) {
		checkRange(from, to);
		UUID ignore = ignoreReservation == null ? NONE : ignoreReservation;
		var held = reservations.findOverlapping(from, to, ResStatus.LIVE).stream()
				.filter(r -> r.getRoomId() != null && !r.getId().equals(ignore))
				.map(Reservation::getRoomId)
				.toList();
		return rooms.findAllByOrderByNumber().stream().filter(Room::isBookable).filter(r -> !held.contains(r.getId())).toList();
	}

	public boolean isRoomFree(UUID roomId, LocalDate from, LocalDate to, UUID ignoreReservation) {
		return reservations.findRoomConflicts(roomId, from, to, ResStatus.LIVE, ignoreReservation == null ? NONE : ignoreReservation).isEmpty();
	}

	/**
	 * Per type, the number of rooms still free on every night of the stay: bookable rooms minus the
	 * live reservations of that type (assigned or not) on the busiest night.
	 */
	@Transactional(readOnly = true)
	public List<TypeAvailability> byType(LocalDate from, LocalDate to) {
		checkRange(from, to);
		List<Room> all = rooms.findAllByOrderByNumber();
		List<Reservation> live = reservations.findOverlapping(from, to, ResStatus.LIVE);
		Map<RoomType, TypeAvailability> out = new EnumMap<>(RoomType.class);
		for (RoomType type : RoomType.values()) {
			List<Room> ofType = all.stream().filter(r -> r.getType() == type).toList();
			if (ofType.isEmpty()) {
				continue;
			}
			long bookable = ofType.stream().filter(Room::isBookable).count();
			long busiest = 0;
			for (LocalDate d = from; d.isBefore(to); d = d.plusDays(1)) {
				LocalDate night = d;
				busiest = Math.max(busiest, live.stream().filter(r -> r.getRoomType() == type && r.coversNight(night)).count());
			}
			out.put(type, new TypeAvailability(type, (int) Math.max(0, bookable - busiest),
					ofType.stream().mapToLong(Room::getPrice).min().orElse(0),
					ofType.stream().mapToInt(Room::getCapacity).max().orElse(0)));
		}
		return List.copyOf(out.values());
	}

	public TypeAvailability forType(RoomType type, LocalDate from, LocalDate to) {
		return byType(from, to).stream().filter(t -> t.type() == type).findFirst()
				.orElseThrow(() -> ApiException.badRequest("unknown-room-type", "The auberge has no " + type.wire() + " rooms"));
	}
}
