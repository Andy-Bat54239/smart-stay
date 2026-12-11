package ga.lephilo.smartstay.housekeeping;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ga.lephilo.smartstay.audit.AuditCat;
import ga.lephilo.smartstay.audit.AuditService;
import ga.lephilo.smartstay.audit.AuditService.Text;
import ga.lephilo.smartstay.common.ApiException;
import ga.lephilo.smartstay.common.Csv;
import ga.lephilo.smartstay.common.HotelClock;
import ga.lephilo.smartstay.housekeeping.StockService.StockDto;
import ga.lephilo.smartstay.rooms.Room;
import ga.lephilo.smartstay.rooms.RoomRepository;

/** Team performance and the housekeeping CSV report. */
@Service
public class HousekeepingReports {

	/** Rooms inspected per cleaner per day, oldest day first; {@code avgMin}: start to "cleaned", null without data. */
	public record Cleaner(UUID id, String name, List<Integer> rooms, Integer avgMin) {
	}

	public record Performance(List<LocalDate> days, List<Cleaner> staff) {
	}

	private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

	private final HousekeepingTaskRepository tasks;
	private final TaskService taskService;
	private final StockService stock;
	private final RoomRepository rooms;
	private final AuditService audit;
	private final HotelClock clock;

	public HousekeepingReports(HousekeepingTaskRepository tasks, TaskService taskService, StockService stock, RoomRepository rooms,
			AuditService audit, HotelClock clock) {
		this.tasks = tasks;
		this.taskService = taskService;
		this.stock = stock;
		this.rooms = rooms;
		this.audit = audit;
		this.clock = clock;
	}

	@Transactional(readOnly = true)
	public Performance performance(int days) {
		checkDays(days);
		ZoneId zone = clock.zone();
		LocalDate first = clock.today().minusDays(days - 1L);
		List<LocalDate> dayList = first.datesUntil(clock.today().plusDays(1)).toList();
		List<HousekeepingTask> done = done(first);

		// The current team, plus anyone who cleaned rooms in the period and has left since.
		Map<UUID, String> staff = new LinkedHashMap<>();
		taskService.team().forEach(m -> staff.put(m.id(), m.name()));
		Set<UUID> others = done.stream().map(HousekeepingTask::getAssigneeId).filter(id -> id != null && !staff.containsKey(id))
				.collect(Collectors.toSet());
		staff.putAll(taskService.names(others));

		List<Cleaner> out = new ArrayList<>();
		staff.forEach((id, name) -> {
			List<HousekeepingTask> mine = done.stream().filter(t -> id.equals(t.getAssigneeId())).toList();
			List<Integer> perDay = dayList.stream()
					.map(d -> (int) mine.stream().filter(t -> t.getDoneAt().atZone(zone).toLocalDate().equals(d)).count())
					.toList();
			out.add(new Cleaner(id, name, perDay, avgMinutes(mine)));
		});
		return new Performance(dayList, out);
	}

	/** Rooms with their cleaning stage, stock levels, and the rooms inspected in the last {@code days} days. Audited. */
	@Transactional
	public byte[] csv(int days) {
		checkDays(days);
		ZoneId zone = clock.zone();
		Map<UUID, TaskService.TaskDto> open = taskService.open().stream()
				.collect(Collectors.toMap(TaskService.TaskDto::roomId, Function.identity()));
		Csv csv = new Csv().header("Room", "Type", "Floor", "Status", "Cleaning stage", "Assigned to", "Maintenance note");
		List<Room> all = rooms.findAllByOrderByNumber();
		for (Room r : all) {
			var t = open.get(r.getId());
			csv.row(r.getNumber(), r.getType().wire(), r.getFloor(), r.getStatus().wire(), t == null ? "" : t.stage().wire(),
					t == null ? "" : t.assignee(), r.getMaintenanceNote());
		}
		csv.row().header("Item", "Qty", "Par", "Unit", "Use per day", "Days left");
		for (StockDto s : stock.list()) {
			csv.row(s.en(), s.qty(), s.par(), s.unit(), s.usePerDay(), s.daysLeft());
		}
		LocalDate first = clock.today().minusDays(days - 1L);
		List<HousekeepingTask> done = done(first);
		Map<UUID, String> names = taskService.names(done.stream()
				.flatMap(t -> java.util.stream.Stream.of(t.getAssigneeId(), t.getInspectedBy())).collect(Collectors.toCollection(HashSet::new)));
		Map<UUID, String> numbers = all.stream().collect(Collectors.toMap(Room::getId, Room::getNumber));
		csv.row().header("Room", "Cleaned by", "Started", "Cleaned", "Inspected", "Inspected by", "Minutes");
		for (HousekeepingTask t : done) {
			csv.row(numbers.get(t.getRoomId()), names.get(t.getAssigneeId()), stamp(t.getStartedAt(), zone), stamp(t.getCleanedAt(), zone),
					stamp(t.getDoneAt(), zone), names.get(t.getInspectedBy()), minutes(t));
		}
		audit.record(AuditCat.ROOM, "housekeeping.export", null,
				new Text("Exported housekeeping report (CSV, " + days + " days)", "Rapport housekeeping exporté (CSV, " + days + " jours)"), null);
		return csv.bytes();
	}

	private List<HousekeepingTask> done(LocalDate first) {
		Instant from = first.atStartOfDay(clock.zone()).toInstant();
		return tasks.findByStageAndDoneAtGreaterThanEqualOrderByDoneAt(TaskStage.DONE, from);
	}

	private static void checkDays(int days) {
		if (days < 1 || days > 31) {
			throw ApiException.badRequest("invalid-range", "days must be between 1 and 31");
		}
	}

	private static Integer avgMinutes(List<HousekeepingTask> list) {
		var mins = list.stream().map(HousekeepingReports::minutes).filter(m -> m != null).mapToInt(Integer::intValue).summaryStatistics();
		return mins.getCount() == 0 ? null : (int) Math.round(mins.getAverage());
	}

	private static Integer minutes(HousekeepingTask t) {
		return t.getStartedAt() == null || t.getCleanedAt() == null ? null : (int) Duration.between(t.getStartedAt(), t.getCleanedAt()).toMinutes();
	}

	private static String stamp(Instant at, ZoneId zone) {
		return at == null ? "" : STAMP.format(at.atZone(zone));
	}
}
