package ga.lephilo.smartstay.forecasting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MvcResult;

import ga.lephilo.smartstay.ApiTestSupport;
import ga.lephilo.smartstay.access.Role;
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

class ForecastTest extends ApiTestSupport {

	@Autowired
	StubForecastClient ai;
	@Autowired
	ForecastService forecast;
	@Autowired
	ReservationRepository reservations;
	@Autowired
	HotelClock clock;
	@Autowired
	JdbcClient jdbc;

	LocalDate today;

	@BeforeEach
	void setUp() {
		ai.reset();
		today = clock.today();
		for (RoomType t : RoomType.values()) {
			room(t, RoomStatus.AVAILABLE); // every type has rooms, whatever ran before
		}
		jdbc.sql("DELETE FROM forecast_risk_notice").update();
		jdbc.sql("DELETE FROM price_decision").update();
		jdbc.sql("DELETE FROM forecast_event").update();
	}

	private int notices(String like) {
		return jdbc.sql("SELECT count(*) FROM notice WHERE en LIKE ?").params(like).query(Integer.class).single();
	}

	private List<String> audit(AppUser who) {
		return jdbc.sql("SELECT action FROM audit_entry WHERE actor_id = ? AND action LIKE 'forecast%' ORDER BY at")
			.params(who.getId()).query(String.class).list();
	}

	private MvcResult getOk(Cookie c, String url) throws Exception {
		return mvc.perform(get(url).cookie(c)).andExpect(status().isOk()).andReturn();
	}

	@Test
	void onlyRolesThatCanViewForecastingReadItAndOnlyEditorsChangeIt() throws Exception {
		Cookie finance = session(user(Role.FINANCE, false));
		mvc.perform(get("/api/forecast").cookie(finance)).andExpect(status().isOk());
		mvc.perform(post("/api/forecast/refresh").with(csrf()).cookie(finance)).andExpect(status().isForbidden());
		mvc.perform(postJson("/api/forecast/events", "{\"name\":\"Fair\",\"start\":\"" + today.plusDays(3) + "\",\"points\":10}").cookie(finance))
			.andExpect(status().isForbidden());
		for (Role role : List.of(Role.RECEPTIONIST, Role.HOUSEKEEPING, Role.GUEST)) {
			mvc.perform(get("/api/forecast").cookie(session(user(role, false)))).andExpect(status().isForbidden());
		}
		mvc.perform(post("/api/forecast/refresh").with(csrf()).cookie(session(user(Role.MANAGER, false)))).andExpect(status().isOk());
	}

	@Test
	void aRefreshSendsTheBookingsAndServesTheForecastWithSuggestionsAndStaffing() throws Exception {
		Room duo = room(RoomType.DUO, RoomStatus.AVAILABLE);
		Reservation r = new Reservation("LP-T" + UUID.randomUUID().toString().substring(0, 6), guestRecord("Forecast guest").getId(), RoomType.DUO,
				today.plusDays(2), today.plusDays(4), 2, BookingChannel.DIRECT, 69995, null);
		r.setRoomId(duo.getId());
		r.setStatus(ResStatus.CONFIRMED);
		reservations.save(r);
		ai.occupancy = (d, t) -> t.equals("Duo") ? 90.0 : 60.0;

		assertThat(forecast.refresh(Trigger.MANUAL)).isTrue();
		assertThat(ai.last.today()).isEqualTo(today);
		assertThat(ai.last.horizon()).isEqualTo(90);
		assertThat(ai.last.rooms()).containsKeys("Solo", "Duo", "VIP", "Standard");
		assertThat(ai.last.stays()).contains(new ForecastClient.Stay("Duo", today.plusDays(2), today.plusDays(4), today, "confirmed"));

		Cookie manager = session(user(Role.MANAGER, false));
		MvcResult week = getOk(manager, "/api/forecast?days=7");
		assertThat((List<?>) read(week, "$.days")).hasSize(7);
		assertThat((String) read(week, "$.days[0].date")).isEqualTo(today.toString());
		assertThat((Boolean) read(week, "$.stale")).isFalse();
		assertThat((String) read(week, "$.method")).isEqualTo("seasonality+pickup");
		assertThat((Double) read(week, "$.accuracy")).isEqualTo(87.5);
		assertThat((Double) read(week, "$.days[0].types.Duo.occupancy")).isEqualTo(90.0);
		assertThat((Double) read(week, "$.elasticity")).isEqualTo(-0.9);
		// Duo at 90 % → +10 % for the next 14 nights; others at 60 % → nothing.
		List<Integer> changes = read(week, "$.recommendations[?(@.roomType == 'Duo')].change");
		assertThat(changes).hasSize(14).containsOnly(10);
		assertThat((List<?>) read(week, "$.recommendations[?(@.roomType != 'Duo')]")).isEmpty();
		assertThat((Integer) read(week, "$.recommendations[0].suggested")).isEqualTo(76995); // 69 995 + 10 %
		assertThat((List<?>) read(week, "$.staffing")).hasSize(7);
		assertThat((List<?>) read(getOk(manager, "/api/forecast"), "$.days")).hasSize(90);
	}

	@Test
	void whenTheServiceIsDownTheLastForecastStaysAndManagersAreToldOnce() throws Exception {
		assertThat(forecast.refresh(Trigger.MANUAL)).isTrue();
		Cookie manager = session(user(Role.MANAGER, false));
		String asOf = read(getOk(manager, "/api/forecast?days=7"), "$.asOf");
		int before = notices("The forecasting service can%");

		ai.down = true;
		mvc.perform(post("/api/forecast/refresh").with(csrf()).cookie(manager))
			.andExpect(status().isServiceUnavailable())
			.andExpect(jsonPath("$.code").value("forecast-unavailable"));
		assertThat(forecast.refresh(Trigger.CATCH_UP)).isFalse();
		assertThat(forecast.ensureFresh()).isFalse(); // today's forecast exists: nothing to catch up
		assertThat(notices("The forecasting service can%")).isEqualTo(before + 1);

		MvcResult stale = getOk(manager, "/api/forecast?days=7");
		assertThat((Boolean) read(stale, "$.stale")).isTrue();
		assertThat((Boolean) read(stale, "$.lastAttemptFailed")).isTrue();
		assertThat((String) read(stale, "$.asOf")).isEqualTo(asOf);
		assertThat((List<?>) read(stale, "$.days")).hasSize(7);

		ai.down = false;
		assertThat(forecast.refresh(Trigger.MANUAL)).isTrue();
		assertThat((Boolean) read(getOk(manager, "/api/forecast?days=7"), "$.stale")).isFalse();
		ai.down = true;
		assertThat(forecast.refresh(Trigger.MANUAL)).isFalse();
		assertThat(notices("The forecasting service can%")).isEqualTo(before + 2); // down again: told again
	}

	@Test
	void eventsAreCheckedAuditedAndRefreshTheForecast() throws Exception {
		AppUser who = user(Role.MANAGER, false);
		Cookie manager = session(who);
		String url = "/api/forecast/events";
		mvc.perform(postJson(url, "{\"name\":\" \",\"start\":\"" + today.plusDays(3) + "\",\"points\":10}").cookie(manager))
			.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("event-name-required"));
		mvc.perform(postJson(url, "{\"name\":\"Fair\",\"start\":\"" + today.plusDays(3) + "\",\"end\":\"" + today.plusDays(2) + "\",\"points\":10}").cookie(manager))
			.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("invalid-event-dates"));
		mvc.perform(postJson(url, "{\"name\":\"Fair\",\"start\":\"" + today.minusDays(1) + "\",\"points\":10}").cookie(manager))
			.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("invalid-event-dates"));
		mvc.perform(postJson(url, "{\"name\":\"Fair\",\"start\":\"" + today.plusDays(3) + "\",\"points\":50}").cookie(manager))
			.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("invalid-event-points"));

		int calls = ai.calls.get();
		MvcResult created = mvc.perform(postJson(url, "{\"name\":\"Oil & gas fair\",\"start\":\"" + today.plusDays(10) + "\",\"end\":\""
				+ today.plusDays(11) + "\",\"points\":15}").cookie(manager)).andExpect(status().isCreated()).andReturn();
		String id = read(created, "$.id");
		assertThat(ai.calls.get()).isEqualTo(calls + 1);
		assertThat(ai.last.events()).containsExactly(new ForecastClient.Event(today.plusDays(10), today.plusDays(11), 15));
		MvcResult view = getOk(manager, "/api/forecast?days=30");
		assertThat((Double) read(view, "$.days[10].total.occupancy")).isGreaterThan(read(view, "$.days[9].total.occupancy"));
		assertThat((Integer) read(view, "$.days[11].eventPoints")).isEqualTo(15);
		assertThat((String) read(view, "$.events[0].name")).isEqualTo("Oil & gas fair");

		mvc.perform(delete(url + "/" + id).with(csrf()).cookie(manager)).andExpect(status().isNoContent());
		assertThat(ai.calls.get()).isEqualTo(calls + 2);
		assertThat(ai.last.events()).isEmpty();
		assertThat((List<?>) read(getOk(manager, "/api/forecast?days=7"), "$.events")).isEmpty();
		assertThat(audit(who)).containsExactly("forecast.event.create", "forecast.event.delete");

		ai.down = true; // an event is kept even when the forecast can't be refreshed
		mvc.perform(postJson(url, "{\"name\":\"Concert\",\"start\":\"" + today.plusDays(5) + "\",\"points\":8}").cookie(manager))
			.andExpect(status().isCreated());
		assertThat((Boolean) read(getOk(manager, "/api/forecast?days=7"), "$.stale")).isTrue();
	}

	@Test
	void priceDecisionsAreRecordedAndAuditedButPricesStayTheSame() throws Exception {
		ai.occupancy = (d, t) -> t.equals("VIP") ? 30.0 : 60.0;
		assertThat(forecast.refresh(Trigger.MANUAL)).isTrue();
		AppUser who = user(Role.MANAGER, false);
		Cookie manager = session(who);
		LocalDate day = today.plusDays(3);
		String body = "{\"date\":\"%s\",\"roomType\":\"VIP\",\"change\":-15,\"decision\":\"%s\"}";

		mvc.perform(postJson("/api/forecast/recommendations", body.formatted(day, "accepted")).cookie(session(user(Role.FINANCE, false))))
			.andExpect(status().isForbidden());
		mvc.perform(postJson("/api/forecast/recommendations", body.formatted(today.plusDays(20), "accepted")).cookie(manager))
			.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("invalid-recommendation"));
		mvc.perform(postJson("/api/forecast/recommendations", body.formatted(day, "maybe")).cookie(manager))
			.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("invalid-decision"));
		mvc.perform(postJson("/api/forecast/recommendations", body.formatted(day, "accepted")).cookie(manager)).andExpect(status().isNoContent());
		mvc.perform(postJson("/api/forecast/recommendations", body.formatted(today, "dismissed")).cookie(manager)).andExpect(status().isNoContent());

		MvcResult view = getOk(manager, "/api/forecast?days=7");
		List<String> decisions = read(view, "$.recommendations[?(@.roomType == 'VIP' && @.date == '" + day + "')].decision");
		assertThat(decisions).containsExactly("accepted");
		assertThat((List<String>) read(view, "$.recommendations[?(@.roomType == 'VIP' && @.date == '" + today + "')].decision")).containsExactly("dismissed");
		assertThat(rooms.findByTypeOrderByNumber(RoomType.VIP)).allMatch(r -> r.getPrice() == 79995);
		assertThat(audit(who)).containsExactly("forecast.price.accepted", "forecast.price.dismissed");
	}

	@Test
	void aNewOverbookingRiskIsNoticedOnceAndASoldOutNightIsNotARisk() throws Exception {
		LocalDate busy = today.plusDays(5);
		LocalDate soldOut = today.plusDays(6);
		int vip = rooms.findByTypeOrderByNumber(RoomType.VIP).size();
		ai.occupancy = (d, t) -> t.equals("VIP") && (d.equals(busy) || d.equals(soldOut)) ? 97.0 : 50.0;
		ai.onBooks = (d, t) -> t.equals("VIP") && d.equals(soldOut) ? vip : 0;
		int before = notices("Overbooking risk%");

		assertThat(forecast.refresh(Trigger.MANUAL)).isTrue();
		assertThat(notices("Overbooking risk%")).isEqualTo(before + 1);
		assertThat(forecast.refresh(Trigger.MANUAL)).isTrue();
		assertThat(notices("Overbooking risk%")).isEqualTo(before + 1);

		MvcResult view = getOk(session(user(Role.MANAGER, false)), "/api/forecast?days=7");
		assertThat((List<String>) read(view, "$.risks[*].date")).containsExactly(busy.toString());
		assertThat((List<?>) read(view, "$.recommendations[?(@.roomType == 'VIP' && @.date == '" + soldOut + "')]")).isEmpty();
	}

	@Test
	void theForecastReportIsAFileAndCanBeScheduled() throws Exception {
		assertThat(forecast.refresh(Trigger.MANUAL)).isTrue();
		AppUser who = user(Role.MANAGER, false);
		Cookie manager = session(who);
		String range = "from=" + today + "&to=" + today.plusDays(27);
		MvcResult pdf = getOk(manager, "/api/reports/export?report=forecast&format=pdf&lang=fr&" + range);
		assertThat(new String(pdf.getResponse().getContentAsByteArray(), 0, 5, StandardCharsets.US_ASCII)).isEqualTo("%PDF-");
		MvcResult xlsx = getOk(manager, "/api/reports/export?report=forecast&format=xlsx&" + range);
		assertThat(new String(xlsx.getResponse().getContentAsByteArray(), 0, 2, StandardCharsets.US_ASCII)).isEqualTo("PK");
		mvc.perform(postJson("/api/report-schedules", """
				{"name":"Weekly forecast","report":"forecast","frequency":"weekly","time":"07:00","format":"pdf","recipients":["%s"]}"""
			.formatted(who.getId())).cookie(manager)).andExpect(status().isCreated());
	}
}
