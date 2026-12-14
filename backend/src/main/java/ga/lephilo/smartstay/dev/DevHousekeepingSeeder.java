package ga.lephilo.smartstay.dev;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import ga.lephilo.smartstay.auth.AppUser;
import ga.lephilo.smartstay.auth.AppUserRepository;
import ga.lephilo.smartstay.common.HotelClock;
import ga.lephilo.smartstay.housekeeping.HousekeepingTask;
import ga.lephilo.smartstay.housekeeping.HousekeepingTaskRepository;
import ga.lephilo.smartstay.housekeeping.LostItem;
import ga.lephilo.smartstay.housekeeping.LostItemRepository;
import ga.lephilo.smartstay.housekeeping.LostStatus;
import ga.lephilo.smartstay.housekeeping.StockItem;
import ga.lephilo.smartstay.housekeeping.StockItemRepository;
import ga.lephilo.smartstay.housekeeping.TaskStage;
import ga.lephilo.smartstay.rooms.Room;
import ga.lephilo.smartstay.rooms.RoomRepository;
import ga.lephilo.smartstay.rooms.RoomStatus;

/**
 * The demo housekeeping data (frontend seed2.ts {@code seedStock}, {@code seedLost},
 * {@code cleanerStats}): linen and supplies, lost & found, a week of inspected rooms per cleaner, and
 * a task for every dirty room. Runs once, when there is no stock; after {@link DevBillingSeeder}.
 */
@Component
@Profile("dev")
@Order(4)
public class DevHousekeepingSeeder implements ApplicationRunner {

	private static final Logger log = LoggerFactory.getLogger(DevHousekeepingSeeder.class);

	/** Rooms inspected per day over the last 7 days (today last) and average minutes, as in the demo. */
	private record CleanerSeed(String email, int[] rooms, int avgMin) {
	}

	private static final List<CleanerSeed> CLEANERS = List.of(
			new CleanerSeed("amina@lephilo.ga", new int[] { 6, 7, 5, 8, 7, 6, 4 }, 31),
			new CleanerSeed("rodrigue@lephilo.ga", new int[] { 5, 5, 6, 4, 6, 7, 3 }, 36),
			new CleanerSeed("estelle@lephilo.ga", new int[] { 4, 6, 5, 5, 3, 5, 2 }, 34));

	private final StockItemRepository stock;
	private final LostItemRepository lost;
	private final HousekeepingTaskRepository tasks;
	private final RoomRepository rooms;
	private final AppUserRepository users;
	private final HotelClock clock;

	public DevHousekeepingSeeder(StockItemRepository stock, LostItemRepository lost, HousekeepingTaskRepository tasks, RoomRepository rooms,
			AppUserRepository users, HotelClock clock) {
		this.stock = stock;
		this.lost = lost;
		this.tasks = tasks;
		this.rooms = rooms;
		this.users = users;
		this.clock = clock;
	}

	@Override
	@Transactional
	public void run(ApplicationArguments args) {
		if (stock.count() > 0) {
			return;
		}
		int p = 0;
		stock.save(new StockItem("Bed sheets (sets)", "Draps (parures)", "sets", 46, 60, BigDecimal.valueOf(6), ++p));
		stock.save(new StockItem("Bath towels", "Serviettes de bain", "pcs", 22, 72, BigDecimal.valueOf(9), ++p));
		stock.save(new StockItem("Toilet paper", "Papier toilette", "rolls", 140, 200, BigDecimal.valueOf(12), ++p));
		stock.save(new StockItem("Soap & shampoo kits", "Kits savon & shampoing", "kits", 18, 80, BigDecimal.valueOf(7), ++p));
		stock.save(new StockItem("Mosquito repellent", "Anti-moustique", "cans", 35, 30, BigDecimal.valueOf(2), ++p));
		stock.save(new StockItem("Drinking water (1.5 L)", "Eau minérale (1,5 L)", "btl", 96, 120, BigDecimal.valueOf(14), ++p));

		Map<String, AppUser> staff = users.findAll().stream().collect(Collectors.toMap(u -> u.getEmail().toLowerCase(), u -> u));
		lostItem(0, 9, "102", "Phone charger (USB-C)", "Chargeur de téléphone (USB-C)", staff.get("amina@lephilo.ga"), LostStatus.STORED);
		lostItem(3, 11, "301", "Sunglasses, black case", "Lunettes de soleil, étui noir", staff.get("rodrigue@lephilo.ga"), LostStatus.STORED);
		lostItem(6, 12, "205", "Children’s sandals", "Sandales d’enfant", staff.get("estelle@lephilo.ga"), LostStatus.CLAIMED);
		lostItem(40, 10, "401", "Paperback novel", "Roman de poche", staff.get("amina@lephilo.ga"), LostStatus.DISPOSED);

		// A week of inspected rooms, spread over the rooms, inspected by the manager.
		List<Room> all = rooms.findAllByOrderByNumber();
		UUID inspector = Optional.ofNullable(staff.get("sophie@lephilo.ga")).map(AppUser::getId).orElse(null);
		ZoneId zone = clock.zone();
		LocalDate today = clock.today();
		Instant now = Instant.now();
		int history = 0;
		for (int c = 0; c < CLEANERS.size(); c++) {
			CleanerSeed seed = CLEANERS.get(c);
			AppUser cleaner = staff.get(seed.email());
			if (cleaner == null) {
				continue;
			}
			for (int d = 0; d < 7; d++) {
				LocalDate day = today.minusDays(6 - d);
				for (int k = 0; k < seed.rooms()[d]; k++) {
					Instant start = day.atTime(8, 0).plusMinutes(c * 15L + k * 45L).atZone(zone).toInstant();
					Instant cleaned = start.plusSeconds(60L * (seed.avgMin() + ((k * 7 + d * 3) % 9) - 4));
					Instant done = cleaned.plusSeconds(600);
					if (done.isAfter(now)) {
						break;
					}
					HousekeepingTask t = new HousekeepingTask(all.get((c * 5 + d * 3 + k) % all.size()).getId());
					t.setAssigneeId(cleaner.getId());
					t.setCreatedAt(start.minusSeconds(3600));
					t.setStartedAt(start);
					t.setCleanedAt(cleaned);
					t.setDoneAt(done);
					t.setInspectedBy(inspector);
					t.setStage(TaskStage.DONE);
					tasks.save(t);
					history++;
				}
			}
		}

		// Today's board: every dirty room has its task; room 102 is Amina's, as in the demo.
		for (Room r : all) {
			if (r.getStatus() == RoomStatus.DIRTY && tasks.findFirstByRoomIdAndStageIn(r.getId(), TaskStage.OPEN).isEmpty()) {
				HousekeepingTask t = new HousekeepingTask(r.getId());
				if ("102".equals(r.getNumber()) && staff.containsKey("amina@lephilo.ga")) {
					t.setAssigneeId(staff.get("amina@lephilo.ga").getId());
				}
				tasks.save(t);
			}
			if (r.getStatus() == RoomStatus.MAINTENANCE && r.getMaintenanceNote() == null) {
				r.setMaintenanceNote("A/C repair");
			}
		}
		log.info("Dev housekeeping data: {} stock items, {} lost items, {} inspected rooms of history", stock.count(), lost.count(), history);
	}

	private void lostItem(int daysAgo, int hour, String room, String en, String fr, AppUser by, LostStatus status) {
		LostItem l = new LostItem(room, en, fr, by == null ? null : by.getId(), by == null ? "—" : by.getName());
		l.setFoundAt(clock.today().minusDays(daysAgo).atTime(hour, 0).atZone(clock.zone()).toInstant());
		l.setStatus(status);
		lost.save(l);
	}
}
