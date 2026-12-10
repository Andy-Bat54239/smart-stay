package ga.lephilo.smartstay.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import ga.lephilo.smartstay.ApiTestSupport;
import ga.lephilo.smartstay.access.Role;
import ga.lephilo.smartstay.audit.AuditEntryRepository;
import ga.lephilo.smartstay.audit.Risk;
import ga.lephilo.smartstay.common.HotelClock;
import ga.lephilo.smartstay.rooms.RoomStatus;
import ga.lephilo.smartstay.rooms.RoomType;
import jakarta.servlet.http.Cookie;

class PriceSettingsTest extends ApiTestSupport {

	@Autowired
	HotelClock clock;
	@Autowired
	AuditEntryRepository audit;

	Cookie desk;
	Cookie manager;

	@BeforeEach
	void staff() throws Exception {
		desk = session(user(Role.RECEPTIONIST, false));
		manager = session(user(Role.MANAGER, false));
	}

	@AfterEach
	void backToTheSeededRates() throws Exception {
		setTax(manager, "VAT", "{\"rate\":0.10,\"active\":true}");
		setTax(manager, "SERVICE", "{\"rate\":0.05,\"active\":false}");
	}

	private MvcResult setTax(Cookie who, String code, String json) throws Exception {
		return mvc.perform(put("/api/tax-lines/" + code).with(csrf()).cookie(who).contentType(MediaType.APPLICATION_JSON).content(json)).andReturn();
	}

	private String book(int inDays) throws Exception {
		var room = room(RoomType.DUO, RoomStatus.AVAILABLE);
		LocalDate in = clock.today().plusDays(inDays);
		MvcResult r = mvc.perform(postJson("/api/reservations", """
				{"guestId":"%s","roomType":"Duo","roomId":"%s","checkIn":"%s","checkOut":"%s","adults":2}"""
				.formatted(guestRecord("Tax Guest").getId(), room.getId(), in, in.plusDays(2))).cookie(desk)).andReturn();
		assertThat(r.getResponse().getStatus()).isEqualTo(201);
		return read(r, "$.id");
	}

	private MvcResult folio(String id) throws Exception {
		return mvc.perform(get("/api/reservations/" + id + "/folio").cookie(desk)).andReturn();
	}

	private static long num(MvcResult r, String path) throws Exception {
		return ((Number) read(r, path)).longValue();
	}

	@Test
	void aTaxChangeAppliesToNewBookingsOnly() throws Exception {
		String before = book(300);
		long oldTotal = num(folio(before), "$.total");

		assertThat(setTax(manager, "VAT", "{\"rate\":0.18,\"active\":true}").getResponse().getStatus()).isEqualTo(200);
		assertThat(setTax(manager, "service", "{\"rate\":0.05,\"active\":true}").getResponse().getStatus()).isEqualTo(200);
		String after = book(310);

		MvcResult old = folio(before);
		long subtotal = num(old, "$.subtotal");
		assertThat(num(old, "$.tax")).isEqualTo(Math.round(subtotal * 0.10));
		assertThat(num(old, "$.total")).isEqualTo(oldTotal);
		assertThat((List<String>) read(old, "$.taxes[*].code")).containsExactly("VAT");

		MvcResult now = folio(after);
		long sub = num(now, "$.subtotal");
		assertThat((List<String>) read(now, "$.taxes[*].code")).containsExactly("VAT", "SERVICE");
		assertThat(num(now, "$.tax")).isEqualTo(Math.round(sub * 0.18) + Math.round(sub * 0.05));
		assertThat(((Number) read(now, "$.taxRate")).doubleValue()).isEqualTo(0.23);
		MvcResult res = mvc.perform(get("/api/reservations/" + after).cookie(desk)).andReturn();
		assertThat(num(res, "$.total")).isEqualTo(num(now, "$.total"));

		LocalDate in = clock.today().plusDays(320);
		MvcResult q = mvc.perform(get("/api/quote?roomType=Duo&from=" + in + "&to=" + in.plusDays(1))).andReturn();
		assertThat(((Number) read(q, "$.taxRate")).doubleValue()).isEqualTo(0.23);
		assertThat((List<String>) read(q, "$.taxes[*].fr")).containsExactly("TVA", "Frais de service");

		assertThat(audit.findAll()).anyMatch(e -> "billing.tax".equals(e.getAction()) && e.getRisk() == Risk.MEDIUM && e.getEn().contains("10 % → 18 %"));
	}

	@Test
	void onlyFinanceManagersAndAdminsChangeTax() throws Exception {
		assertThat((String) read(setTax(desk, "VAT", "{\"rate\":0.2,\"active\":true}"), "$.code")).isEqualTo("billing-settings-not-allowed");
		assertThat(setTax(session(user(Role.FINANCE, false)), "VAT", "{\"rate\":0.1,\"active\":true}").getResponse().getStatus()).isEqualTo(200);
		assertThat(setTax(session(user(Role.HOUSEKEEPING, false)), "VAT", "{\"rate\":0.2,\"active\":true}").getResponse().getStatus()).isEqualTo(403);
		assertThat((String) read(setTax(manager, "VAT", "{\"rate\":0.5,\"active\":true}"), "$.code")).isEqualTo("invalid-tax");
		assertThat(setTax(manager, "NOPE", "{\"rate\":0.1,\"active\":true}").getResponse().getStatus()).isEqualTo(404);
		MvcResult list = mvc.perform(get("/api/tax-lines").cookie(desk)).andReturn();
		assertThat((List<String>) read(list, "$[*].code")).containsExactly("VAT", "SERVICE");
	}
}
