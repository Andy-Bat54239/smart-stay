package ga.lephilo.smartstay.housekeeping;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import ga.lephilo.smartstay.ApiTestSupport;
import ga.lephilo.smartstay.access.Role;
import ga.lephilo.smartstay.audit.AuditEntryRepository;
import ga.lephilo.smartstay.auth.AppUser;
import ga.lephilo.smartstay.common.HotelClock;
import ga.lephilo.smartstay.reservations.BookingChannel;
import ga.lephilo.smartstay.reservations.ResStatus;
import ga.lephilo.smartstay.reservations.Reservation;
import ga.lephilo.smartstay.reservations.ReservationRepository;
import ga.lephilo.smartstay.rooms.Room;
import ga.lephilo.smartstay.rooms.RoomStatus;
import ga.lephilo.smartstay.rooms.RoomType;
import jakarta.servlet.http.Cookie;

@SuppressWarnings("unchecked")
class HousekeepingTest extends ApiTestSupport {

	@Autowired
	ReservationRepository reservations;
	@Autowired
	HousekeepingTaskRepository tasks;
	@Autowired
	StockItemRepository stock;
	@Autowired
	AuditEntryRepository auditLog;
	@Autowired
	HotelClock clock;

	// ── helpers ──────────────────────────────────────────────────────────────

	private Reservation stay(Room room, ResStatus status, int inOffset) {
		LocalDate in = clock.today().plusDays(inOffset);
		Reservation r = new Reservation("LP-T" + UUID.randomUUID(), guestRecord("Hk guest").getId(), room.getType(), in, in.plusDays(2), 1,
				BookingChannel.DIRECT, room.getPrice(), null);
		r.setRoomId(room.getId());
		r.setStatus(status);
		return reservations.saveAndFlush(r);
	}

	private ResultActions setRoom(Cookie who, Room room, String json) throws Exception {
		return mvc.perform(patch("/api/rooms/" + room.getId() + "/status").with(csrf()).cookie(who).contentType(MediaType.APPLICATION_JSON).content(json));
	}

	private Map<String, Object> taskFor(Cookie who, Room room) throws Exception {
		MvcResult r = mvc.perform(get("/api/housekeeping/tasks").cookie(who)).andExpect(status().isOk()).andReturn();
		List<Map<String, Object>> all = read(r, "$");
		return all.stream().filter(t -> room.getId().toString().equals(t.get("roomId"))).findFirst().orElse(null);
	}

	private ResultActions stage(Cookie who, Object taskId, String stage) throws Exception {
		return mvc.perform(postJson("/api/housekeeping/tasks/" + taskId + "/stage", "{\"stage\":\"" + stage + "\"}").cookie(who));
	}

	private boolean audited(String action, String target) {
		return auditLog.findAll().stream().anyMatch(a -> action.equals(a.getAction()) && (target == null || target.equals(a.getTarget())));
	}

	private List<Map<String, Object>> notices(Cookie who, String containing) throws Exception {
		MvcResult r = mvc.perform(get("/api/notices").cookie(who)).andExpect(status().isOk()).andReturn();
		List<Map<String, Object>> all = read(r, "$");
		return all.stream().filter(n -> ((String) n.get("en")).contains(containing)).toList();
	}

	// ── tests ────────────────────────────────────────────────────────────────

	@Test
	void aCheckOutStartsACleaningTaskThatEndsWithAnInspectedRoom() throws Exception {
		Room room = room(RoomType.DUO, RoomStatus.OCCUPIED);
		Reservation res = stay(room, ResStatus.CHECKED_IN, -2);
		Cookie desk = session(user(Role.RECEPTIONIST, false));
		AppUser amina = user(Role.HOUSEKEEPING, false);
		Cookie cleaner = session(amina);
		Cookie manager = session(user(Role.MANAGER, false));

		mvc.perform(postJson("/api/reservations/" + res.getId() + "/status", "{\"status\":\"checked-out\"}").cookie(desk)).andExpect(status().isOk());
		Map<String, Object> task = taskFor(cleaner, room);
		assertThat(task).isNotNull();
		assertThat(task.get("stage")).isEqualTo("todo");
		Object id = task.get("id");

		// Can't skip inspection.
		stage(cleaner, id, "done").andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("inspect-first"));

		// Starting it gives it to the housekeeper who started it.
		stage(cleaner, id, "in-progress").andExpect(status().isOk())
			.andExpect(jsonPath("$.assigneeId").value(amina.getId().toString()))
			.andExpect(jsonPath("$.assignee").value(amina.getName()));
		stage(cleaner, id, "inspection").andExpect(status().isOk()).andExpect(jsonPath("$.cleanedAt").isNotEmpty());
		stage(manager, id, "done").andExpect(status().isOk()).andExpect(jsonPath("$.stage").value("done"));

		assertThat(rooms.findById(room.getId()).orElseThrow().getStatus()).isEqualTo(RoomStatus.AVAILABLE);
		assertThat(taskFor(cleaner, room)).isNull();
		assertThat(notices(desk, "Room " + room.getNumber() + " is clean and ready")).hasSize(1);
		assertThat(audited("housekeeping.stage", room.getId().toString())).isTrue();
		stage(cleaner, id, "todo").andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("task-closed"));

		// The inspected room counts for Amina today.
		MvcResult perf = mvc.perform(get("/api/housekeeping/performance").param("days", "7").cookie(manager)).andExpect(status().isOk()).andReturn();
		List<Map<String, Object>> staff = read(perf, "$.staff");
		Map<String, Object> mine = staff.stream().filter(s -> amina.getId().toString().equals(s.get("id"))).findFirst().orElseThrow();
		assertThat((List<Integer>) mine.get("rooms")).hasSize(7).last().isEqualTo(1);
		assertThat((List<String>) read(perf, "$.days")).last().isEqualTo(clock.today().toString());
	}

	@Test
	void tasksFollowRoomStatusChangesFromTheRoomMap() throws Exception {
		Room room = room(RoomType.SOLO, RoomStatus.AVAILABLE);
		Cookie desk = session(user(Role.RECEPTIONIST, false));

		setRoom(desk, room, "{\"status\":\"dirty\"}").andExpect(status().isOk());
		Object id = taskFor(desk, room).get("id");

		// Maintenance keeps the task, with the reason on the room; back to dirty, it's the same task.
		setRoom(desk, room, "{\"status\":\"maintenance\",\"note\":\"Leaking shower\"}").andExpect(status().isOk())
			.andExpect(jsonPath("$.maintenanceNote").value("Leaking shower"));
		assertThat(notices(desk, "Room " + room.getNumber() + " is out of order: Leaking shower")).hasSize(1);
		Map<String, Object> frozen = taskFor(desk, room);
		assertThat(frozen.get("id")).isEqualTo(id);
		assertThat(frozen.get("roomStatus")).isEqualTo("maintenance");
		Cookie cleaner = session(user(Role.HOUSEKEEPING, false));
		stage(cleaner, id, "in-progress").andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("room-in-maintenance"));

		setRoom(desk, room, "{\"status\":\"dirty\"}").andExpect(status().isOk()).andExpect(jsonPath("$.maintenanceNote").doesNotExist());
		assertThat(taskFor(desk, room).get("id")).isEqualTo(id);

		// Made available from the room map: the task is cancelled, not counted as cleaned.
		setRoom(desk, room, "{\"status\":\"available\"}").andExpect(status().isOk());
		assertThat(taskFor(desk, room)).isNull();
		assertThat(tasks.findById(UUID.fromString((String) id)).orElseThrow().getStage()).isEqualTo(TaskStage.CANCELLED);
	}

	@Test
	void aRoomSomeoneArrivesInTodayIsUrgent() throws Exception {
		Room room = room(RoomType.VIP, RoomStatus.DIRTY);
		tasks.saveAndFlush(new HousekeepingTask(room.getId()));
		stay(room, ResStatus.CONFIRMED, 0);
		Cookie cleaner = session(user(Role.HOUSEKEEPING, false));
		assertThat(taskFor(cleaner, room).get("priority")).isEqualTo("high");
	}

	@Test
	void tasksGoOnlyToActiveHousekeepers() throws Exception {
		Room room = room(RoomType.SOLO, RoomStatus.DIRTY);
		HousekeepingTask t = tasks.saveAndFlush(new HousekeepingTask(room.getId()));
		Cookie manager = session(user(Role.MANAGER, false));
		AppUser cleaner = user(Role.HOUSEKEEPING, false);
		AppUser desk = user(Role.RECEPTIONIST, false);

		mvc.perform(postJson("/api/housekeeping/tasks/" + t.getId() + "/assign", "{\"assigneeId\":\"" + desk.getId() + "\"}").cookie(manager))
			.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("invalid-assignee"));
		mvc.perform(postJson("/api/housekeeping/tasks/" + t.getId() + "/assign", "{\"assigneeId\":\"" + cleaner.getId() + "\"}").cookie(manager))
			.andExpect(status().isOk()).andExpect(jsonPath("$.assignee").value(cleaner.getName()));
		assertThat(audited("housekeeping.assign", room.getId().toString())).isTrue();

		MvcResult team = mvc.perform(get("/api/housekeeping/team").cookie(session(cleaner))).andExpect(status().isOk()).andReturn();
		assertThat((List<String>) read(team, "$[*].id")).contains(cleaner.getId().toString()).doesNotContain(desk.getId().toString());
	}

	@Test
	void theMatrixDecidesWhoSeesAndChangesHousekeeping() throws Exception {
		Room room = room(RoomType.SOLO, RoomStatus.DIRTY);
		HousekeepingTask t = tasks.saveAndFlush(new HousekeepingTask(room.getId()));
		Cookie desk = session(user(Role.RECEPTIONIST, false)); // housekeeping: view
		Cookie finance = session(user(Role.FINANCE, false)); // housekeeping: none
		Cookie guest = session(user(Role.GUEST, false));

		mvc.perform(get("/api/housekeeping/tasks").cookie(desk)).andExpect(status().isOk());
		mvc.perform(get("/api/stock").cookie(desk)).andExpect(status().isOk());
		stage(desk, t.getId(), "in-progress").andExpect(status().isForbidden());
		mvc.perform(postJson("/api/lost-found", "{\"room\":\"101\",\"en\":\"Umbrella\"}").cookie(desk)).andExpect(status().isForbidden());
		for (String path : List.of("/api/housekeeping/tasks", "/api/lost-found", "/api/stock", "/api/housekeeping/team")) {
			mvc.perform(get(path).cookie(finance)).andExpect(status().isForbidden());
			mvc.perform(get(path).cookie(guest)).andExpect(status().isForbidden());
		}
	}

	@Test
	void lostItemsAreLoggedReturnedAndAudited() throws Exception {
		AppUser who = user(Role.HOUSEKEEPING, false);
		Cookie cleaner = session(who);
		MvcResult r = mvc.perform(postJson("/api/lost-found", "{\"room\":\"204\",\"en\":\"Blue cap\"}").cookie(cleaner))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.status").value("stored"))
			.andExpect(jsonPath("$.fr").value("Blue cap"))
			.andExpect(jsonPath("$.by").value(who.getName()))
			.andReturn();
		String id = read(r, "$.id");
		mvc.perform(patch("/api/lost-found/" + id).with(csrf()).cookie(cleaner).contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"claimed\"}"))
			.andExpect(status().isOk()).andExpect(jsonPath("$.status").value("claimed"));
		assertThat(audited("lost.log", id)).isTrue();
		assertThat(audited("lost.status", id)).isTrue();
		mvc.perform(postJson("/api/lost-found", "{\"room\":\"204\",\"en\":\"x\"}").cookie(cleaner)).andExpect(status().isBadRequest());
	}

	@Test
	void stockMovesWarnOnceWhenItRunsLow() throws Exception {
		StockItem towels = stock.saveAndFlush(new StockItem("Test towels " + UUID.randomUUID(), "Serviettes test", "pcs", 40, 60, BigDecimal.TEN, 99));
		Cookie cleaner = session(user(Role.HOUSEKEEPING, false));
		Cookie manager = session(user(Role.MANAGER, false));
		String url = "/api/stock/" + towels.getId() + "/movements";

		mvc.perform(postJson(url, "{\"delta\":-5,\"reason\":\"restock\"}").cookie(cleaner)).andExpect(status().isBadRequest());
		mvc.perform(postJson(url, "{\"delta\":-41,\"reason\":\"use\"}").cookie(cleaner))
			.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("not-enough-stock"));
		mvc.perform(postJson(url, "{\"delta\":20,\"reason\":\"restock\"}").cookie(cleaner))
			.andExpect(status().isOk()).andExpect(jsonPath("$.qty").value(60)).andExpect(jsonPath("$.daysLeft").value(6));

		// 60 → 25 (2 days at 10 a day): one notice; using more doesn't repeat it.
		mvc.perform(postJson(url, "{\"delta\":-35,\"reason\":\"use\"}").cookie(cleaner)).andExpect(status().isOk()).andExpect(jsonPath("$.daysLeft").value(2));
		mvc.perform(postJson(url, "{\"delta\":-5,\"reason\":\"use\"}").cookie(cleaner)).andExpect(status().isOk());
		assertThat(notices(manager, "Low stock: " + towels.getEn())).hasSize(1);
		assertThat(audited("stock.restock", towels.getId().toString())).isTrue();
	}

	@Test
	void theCsvReportIsAudited() throws Exception {
		Cookie manager = session(user(Role.MANAGER, false));
		mvc.perform(get("/api/housekeeping/report.csv").cookie(manager))
			.andExpect(status().isOk())
			.andExpect(content().contentTypeCompatibleWith("text/csv"));
		assertThat(audited("housekeeping.export", null)).isTrue();
		mvc.perform(get("/api/housekeeping/performance").param("days", "90").cookie(manager)).andExpect(status().isBadRequest());
	}
}
