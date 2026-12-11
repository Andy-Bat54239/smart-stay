package ga.lephilo.smartstay.reports;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MvcResult;

import ga.lephilo.smartstay.ApiTestSupport;
import ga.lephilo.smartstay.access.Role;
import ga.lephilo.smartstay.auth.AppUser;
import ga.lephilo.smartstay.auth.UserStatus;
import ga.lephilo.smartstay.common.HotelClock;
import ga.lephilo.smartstay.guests.Guest;
import ga.lephilo.smartstay.reservations.BookingChannel;
import ga.lephilo.smartstay.reservations.ResStatus;
import ga.lephilo.smartstay.reservations.Reservation;
import ga.lephilo.smartstay.reservations.ReservationRepository;
import ga.lephilo.smartstay.rooms.RoomType;
import jakarta.servlet.http.Cookie;

@ExtendWith(OutputCaptureExtension.class)
class ReportsTest extends ApiTestSupport {

	@Autowired
	ReservationRepository reservations;
	@Autowired
	ReportScheduleService schedules;
	@Autowired
	HotelClock clock;
	@Autowired
	JdbcClient jdbc;

	// ── A small known month (each test uses its own year, so they don't see each other's data) ──

	private Reservation stay(Guest g, LocalDate in, LocalDate out, RoomType type, int adults, BookingChannel channel, long rate, ResStatus status) {
		Reservation r = new Reservation("LP-" + reservations.nextRef(), g.getId(), type, in, out, adults, channel, rate, null);
		r.setStatus(status);
		return reservations.save(r);
	}

	private void charge(Reservation r, String kind, long amount, LocalDate day, int hour, int minute) {
		Instant at = day.atTime(LocalTime.of(hour, minute)).atZone(clock.zone()).toInstant();
		jdbc.sql("INSERT INTO charge (reservation_id, at, en, fr, amount, kind) VALUES (?, ?, 'Test', 'Test', ?, ?)")
			.params(r.getId(), java.sql.Timestamp.from(at), amount, kind).update();
	}

	/**
	 * March of {@code year}, read for 1–10 March:
	 * <ul>
	 * <li>A (France, direct): checked out 1→4 March at 50 000, a 15 000 discount, a buffet for 2 (20 000 on arrival),
	 * bar charges of 20 000 (2nd), 7 000 (1st 00:30), 5 000 (10th 23:30) and 9 000 (11th 00:30, outside);
	 * <li>B (Gabon, OTA): checked in 9→12 March at 40 000 (2 of its nights inside), a charge on the 11th (outside);
	 * <li>C: cancelled, never counts; D (phone): checked out 27 Feb→2 March at 30 000 (1 night inside, arrived before).
	 * </ul>
	 */
	private LocalDate month(int year) {
		LocalDate m = LocalDate.of(year, 3, 1);
		Guest france = guests.save(new Guest("Report France", uniqueEmail("rf"), null, "France"));
		Guest gabon = guests.save(new Guest("Report Gabon", uniqueEmail("rg"), null, "Gabon"));
		Reservation a = stay(france, m, m.plusDays(3), RoomType.DUO, 2, BookingChannel.DIRECT, 50_000, ResStatus.CHECKED_OUT);
		jdbc.sql("INSERT INTO reservation_add_on (reservation_id, add_on_id, unit_price, per) VALUES (?, 'buffet', 10000, 'PERSON')")
			.params(a.getId()).update();
		charge(a, "DISCOUNT", -15_000, m.plusDays(2), 10, 0);
		charge(a, "FNB", 20_000, m.plusDays(1), 12, 0);
		charge(a, "FNB", 7_000, m, 0, 30);
		charge(a, "FNB", 5_000, m.plusDays(9), 23, 30);
		charge(a, "FNB", 9_000, m.plusDays(10), 0, 30);
		Reservation b = stay(gabon, m.plusDays(8), m.plusDays(11), RoomType.SOLO, 1, BookingChannel.OTA, 40_000, ResStatus.CHECKED_IN);
		charge(b, "SERVICE", 10_000, m.plusDays(10), 9, 0);
		stay(gabon, m.plusDays(4), m.plusDays(6), RoomType.VIP, 2, BookingChannel.DIRECT, 99_999, ResStatus.CANCELLED);
		stay(gabon, m.minusDays(2), m.plusDays(1), RoomType.DUO, 2, BookingChannel.PHONE, 30_000, ResStatus.CHECKED_OUT);
		return m;
	}

	private MvcResult getOk(Cookie who, String url) throws Exception {
		return mvc.perform(get(url).cookie(who)).andExpect(status().isOk()).andReturn();
	}

	// ── Figures ──────────────────────────────────────────────────────────────

	@Test
	void kpisCountRevenueWhenEarnedAndCompareWithThePreviousPeriod() throws Exception {
		LocalDate m = month(2011);
		room(RoomType.DUO, ga.lephilo.smartstay.rooms.RoomStatus.AVAILABLE); // every room counts as available, whatever the test order
		Cookie manager = session(user(Role.MANAGER, false));
		MvcResult r = getOk(manager, "/api/reports/kpis?from=" + m + "&to=" + m.plusDays(9));

		int rooms = read(r, "$.current.rooms");
		assertThat((int) read(r, "$.current.days")).isEqualTo(10);
		assertThat((int) read(r, "$.current.nightsSold")).isEqualTo(6);         // A 3 + B 2 + D 1
		assertThat((int) read(r, "$.current.bookings")).isEqualTo(2);           // A and B arrive inside
		assertThat((int) read(r, "$.current.roomRevenue")).isEqualTo(245_000);  // 150 000 − 15 000 + 80 000 + 30 000
		assertThat((int) read(r, "$.current.servicesRevenue")).isEqualTo(52_000); // buffet 20 000 + bar 20 000 + 7 000 + 5 000
		assertThat((int) read(r, "$.current.revenue")).isEqualTo(297_000);
		assertThat((int) read(r, "$.current.adr")).isEqualTo(40_833);
		assertThat((double) read(r, "$.current.occupancy")).isCloseTo(100.0 * 6 / (rooms * 10), org.assertj.core.data.Offset.offset(0.001));
		assertThat((int) read(r, "$.current.revpar")).isEqualTo(Math.round(245_000f / (rooms * 10)));
		assertThat((int) read(r, "$.current.goppar")).isEqualTo((int) Math.round(297_000 * 0.42 / (rooms * 10)));

		// 19–28 February: D's first two nights, its arrival.
		assertThat((String) read(r, "$.previous.from")).isEqualTo(m.minusDays(10).toString());
		assertThat((String) read(r, "$.previous.to")).isEqualTo(m.minusDays(1).toString());
		assertThat((int) read(r, "$.previous.nightsSold")).isEqualTo(2);
		assertThat((int) read(r, "$.previous.roomRevenue")).isEqualTo(60_000);
		assertThat((int) read(r, "$.previous.bookings")).isEqualTo(1);
	}

	@Test
	void revenueByDayMixesAndBreakdowns() throws Exception {
		LocalDate m = month(2012);
		Cookie finance = session(user(Role.FINANCE, false));
		String range = "from=" + m + "&to=" + m.plusDays(9);

		MvcResult days = getOk(finance, "/api/reports/revenue?grain=day&" + range);
		assertThat((List<?>) read(days, "$")).hasSize(10);
		assertThat((int) read(days, "$[0].rooms")).isEqualTo(75_000);    // A 45 000 + D 30 000
		assertThat((int) read(days, "$[0].services")).isEqualTo(27_000); // buffet + 00:30 bar charge
		assertThat((int) read(days, "$[9].rooms")).isEqualTo(40_000);
		assertThat((int) read(days, "$[9].services")).isEqualTo(5_000);  // 23:30 hotel time is still the 10th

		MvcResult month = getOk(finance, "/api/reports/revenue?grain=month&" + range);
		assertThat((List<?>) read(month, "$")).hasSize(1);
		assertThat((int) read(month, "$[0].rooms")).isEqualTo(245_000);

		MvcResult mix = getOk(finance, "/api/reports/mix?" + range);
		assertThat((int) read(mix, "$.bookings")).isEqualTo(2);
		assertThat((double) read(mix, "$.averageNights")).isEqualTo(3.0);
		// Every channel is listed, even without bookings.
		assertThat((List<String>) read(mix, "$.channels[?(@.bookings > 0)].key")).containsExactlyInAnyOrder("direct", "ota");
		assertThat((List<Double>) read(mix, "$.channels[?(@.key == 'ota')].commission")).containsExactly(0.15); // a fraction, from config
		assertThat((List<String>) read(mix, "$.nationalities[*].key")).containsExactlyInAnyOrder("France", "Gabon");

		MvcResult byType = getOk(finance, "/api/reports/breakdown?dim=type&" + range);
		assertThat((List<String>) read(byType, "$[*].key")).contains("Duo", "Solo").doesNotContain("VIP");

		mvc.perform(get("/api/reports/kpis?from=" + m.plusDays(9) + "&to=" + m).cookie(finance))
			.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("invalid-range"));
		mvc.perform(get("/api/reports/kpis?from=2000-01-01&to=2010-01-01").cookie(finance))
			.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("range-too-long"));
	}

	@Test
	void onlyRolesThatCanViewReportsReadThem() throws Exception {
		for (Role role : List.of(Role.HOUSEKEEPING, Role.RECEPTIONIST, Role.GUEST)) {
			Cookie c = session(user(role, false));
			mvc.perform(get("/api/reports/kpis?from=2026-01-01&to=2026-01-31").cookie(c)).andExpect(status().isForbidden());
			mvc.perform(get("/api/reports/export?report=revenue&from=2026-01-01&to=2026-01-31").cookie(c)).andExpect(status().isForbidden());
			mvc.perform(get("/api/report-schedules").cookie(c)).andExpect(status().isForbidden());
		}
	}

	// ── Files ────────────────────────────────────────────────────────────────

	@Test
	void exportsArePdfOrExcelFilesAndAreAudited() throws Exception {
		LocalDate m = month(2013);
		AppUser who = user(Role.MANAGER, false);
		Cookie manager = session(who);
		String range = "from=" + m + "&to=" + m.plusDays(9);

		MvcResult pdf = getOk(manager, "/api/reports/export?report=performance&format=pdf&lang=fr&" + range);
		assertThat(pdf.getResponse().getContentType()).isEqualTo("application/pdf");
		assertThat(new String(pdf.getResponse().getContentAsByteArray(), 0, 5, StandardCharsets.US_ASCII)).isEqualTo("%PDF-");
		assertThat(pdf.getResponse().getHeader("Content-Disposition")).contains("lephilo-performance-2013-03-01-2013-03-10.pdf");

		for (String report : List.of("revenue", "arrivals", "custom")) {
			MvcResult xlsx = getOk(manager, "/api/reports/export?report=" + report + "&format=xlsx&dim=channel&metrics=revenue,nights&" + range);
			byte[] bytes = xlsx.getResponse().getContentAsByteArray();
			assertThat(new String(bytes, 0, 2, StandardCharsets.US_ASCII)).as(report).isEqualTo("PK"); // a zip: .xlsx
		}

		List<String> audit = jdbc.sql("SELECT action || ' ' || target FROM audit_entry WHERE actor_id = ? AND action LIKE 'report%' ORDER BY at")
			.params(who.getId()).query(String.class).list();
		assertThat(audit).containsExactly("report.export performance", "report.export revenue", "report.export arrivals", "report.export custom");
	}

	// ── Scheduled reports ────────────────────────────────────────────────────

	private static String schedule(String name, String report, List<UUID> to) {
		return """
				{"name":"%s","report":"%s","frequency":"daily","time":"06:30","format":"xlsx","recipients":[%s]}"""
			.formatted(name, report, String.join(",", to.stream().map(id -> "\"" + id + "\"").toList()));
	}

	@Test
	void onlyManagersAndAdminsSetUpSchedulesAndOnlyForStaffWhoCanViewReports() throws Exception {
		AppUser manager = user(Role.MANAGER, false);
		AppUser finance = user(Role.FINANCE, false);
		AppUser desk = user(Role.RECEPTIONIST, false);
		Cookie m = session(manager);
		Cookie f = session(finance);

		mvc.perform(postJson("/api/report-schedules", schedule("Nope", "revenue", List.of(finance.getId()))).cookie(f))
			.andExpect(status().isForbidden());
		mvc.perform(postJson("/api/report-schedules", schedule("Desk", "arrivals", List.of(desk.getId()))).cookie(m))
			.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("invalid-recipient"));
		mvc.perform(postJson("/api/report-schedules", schedule("Builder", "custom", List.of(manager.getId()))).cookie(m))
			.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("invalid-report"));
		mvc.perform(postJson("/api/report-schedules", schedule("Nobody", "revenue", List.of())).cookie(m))
			.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("recipients-required"));
		mvc.perform(postJson("/api/report-schedules", schedule("Bad time", "revenue", List.of(manager.getId())).replace("06:30", "25:00")).cookie(m))
			.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("invalid-time"));

		MvcResult created = mvc.perform(postJson("/api/report-schedules", schedule("Finance daily", "revenue", List.of(finance.getId()))).cookie(m))
			.andExpect(status().isCreated()).andReturn();
		String id = read(created, "$.id");
		assertThat((String) read(created, "$.time")).isEqualTo("06:30");
		assertThat((String) read(created, "$.recipients[0].name")).isEqualTo(finance.getName());

		// Finance can see the schedules and who they can go to, but not change them.
		MvcResult list = getOk(f, "/api/report-schedules");
		assertThat((List<String>) read(list, "$[*].id")).contains(id);
		MvcResult recipients = getOk(f, "/api/report-schedules/recipients");
		assertThat((List<String>) read(recipients, "$[*].id")).contains(manager.getId().toString(), finance.getId().toString())
			.doesNotContain(desk.getId().toString());
		mvc.perform(patch("/api/report-schedules/" + id).with(csrf()).cookie(f).contentType(MediaType.APPLICATION_JSON).content("{\"active\":false}"))
			.andExpect(status().isForbidden());

		mvc.perform(patch("/api/report-schedules/" + id).with(csrf()).cookie(m).contentType(MediaType.APPLICATION_JSON).content("{\"active\":false}"))
			.andExpect(status().isOk()).andExpect(jsonPath("$.active").value(false)).andExpect(jsonPath("$.nextRunAt").doesNotExist());
		mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/report-schedules/" + id).with(csrf()).cookie(m))
			.andExpect(status().isNoContent());

		List<String> audit = jdbc.sql("SELECT action FROM audit_entry WHERE actor_id = ? AND action LIKE 'report%' ORDER BY at").params(manager.getId()).query(String.class).list();
		assertThat(audit).containsExactly("report-schedule.create", "report-schedule.update", "report-schedule.delete");
	}

	@Test
	void aDueScheduleIsEmailedOnceWithItsFileToRecipientsWhoMayStillReadReports(CapturedOutput output) throws Exception {
		AppUser manager = user(Role.MANAGER, false);
		AppUser finance = user(Role.FINANCE, false);
		AppUser leaver = user(Role.FINANCE, false);
		Cookie m = session(manager);
		MvcResult created = mvc.perform(postJson("/api/report-schedules",
				schedule("Night audit", "revenue", List.of(manager.getId(), finance.getId(), leaver.getId()))).cookie(m))
			.andExpect(status().isCreated()).andReturn();
		UUID id = UUID.fromString(read(created, "$.id"));

		leaver.setStatus(UserStatus.SUSPENDED);
		users.save(leaver);
		// Due at 06:30 this morning (hotel time).
		LocalDate today = clock.today();
		Instant due = today.atTime(6, 30).atZone(clock.zone()).toInstant();
		jdbc.sql("UPDATE report_schedule SET next_run_at = ? WHERE id = ?").params(java.sql.Timestamp.from(due), id).update();

		Instant now = due.plusSeconds(90);
		assertThat(schedules.sendDue(now)).isGreaterThanOrEqualTo(1);
		assertThat(schedules.sendDue(now)).isZero(); // each run once

		List<String> to = jdbc.sql("SELECT recipient FROM outbound_message WHERE template = 'REPORT' AND recipient IN (?, ?, ?) ORDER BY recipient")
			.params(manager.getEmail(), finance.getEmail(), leaver.getEmail()).query(String.class).list();
		assertThat(to).containsExactlyInAnyOrder(manager.getEmail(), finance.getEmail());
		String file = "lephilo-revenue-" + today.minusDays(1) + ".xlsx";
		assertThat(output.getOut()).contains("Email to " + finance.getEmail()).contains("[attached: " + file);

		MvcResult after = getOk(m, "/api/report-schedules");
		List<Integer> sent = read(after, "$[?(@.id == '" + id + "')].lastSent");
		assertThat(sent).containsExactly(2);
		List<String> next = read(after, "$[?(@.id == '" + id + "')].nextRunAt");
		assertThat(Instant.parse(next.get(0))).isEqualTo(today.plusDays(1).atTime(6, 30).atZone(clock.zone()).toInstant());
		assertThat(jdbc.sql("SELECT count(*) FROM audit_entry WHERE action = 'report.scheduled' AND target = ?").params(id.toString())
			.query(Integer.class).single()).isEqualTo(1);
	}
}
