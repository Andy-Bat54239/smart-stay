package ga.lephilo.smartstay.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MvcResult;

import ga.lephilo.smartstay.ApiTestSupport;
import ga.lephilo.smartstay.access.Role;
import ga.lephilo.smartstay.audit.AuditEntryRepository;
import ga.lephilo.smartstay.audit.Risk;
import ga.lephilo.smartstay.auth.AppUser;
import ga.lephilo.smartstay.common.HotelClock;
import ga.lephilo.smartstay.guests.Guest;
import ga.lephilo.smartstay.messaging.Template;
import ga.lephilo.smartstay.rooms.Room;
import ga.lephilo.smartstay.rooms.RoomStatus;
import ga.lephilo.smartstay.rooms.RoomType;
import jakarta.servlet.http.Cookie;

class BillingFlowTest extends ApiTestSupport {

	@Autowired
	HotelClock clock;
	@Autowired
	AuditEntryRepository audit;

	Cookie desk;
	Guest guest;
	String resId;

	@BeforeEach
	void aTwoNightStay() throws Exception {
		desk = session(user(Role.RECEPTIONIST, false));
		guest = guestRecord("Nadia Ella");
		resId = book(guest.getId());
	}

	private String book(UUID guestId) throws Exception {
		Room room = room(RoomType.DUO, RoomStatus.AVAILABLE);
		LocalDate today = clock.today();
		MvcResult r = mvc.perform(postJson("/api/reservations", """
				{"guestId":"%s","roomType":"Duo","roomId":"%s","checkIn":"%s","checkOut":"%s","adults":2,"addOns":["late"]}"""
				.formatted(guestId, room.getId(), today, today.plusDays(2))).cookie(desk)).andReturn();
		assertThat(r.getResponse().getStatus()).isEqualTo(201);
		return read(r, "$.id");
	}

	private MvcResult post(Cookie who, String path, String json) throws Exception {
		return mvc.perform(postJson("/api/reservations/" + resId + path, json).cookie(who)).andReturn();
	}

	private MvcResult folio(Cookie who, String id) throws Exception {
		return mvc.perform(get("/api/reservations/" + id + "/folio").cookie(who)).andReturn();
	}

	private static long num(MvcResult r, String path) throws Exception {
		return ((Number) read(r, path)).longValue();
	}

	@Test
	void theFolioAddsChargesAndDiscountsThenTax() throws Exception {
		assertThat(post(desk, "/charges", "{\"kind\":\"fnb\",\"en\":\"Bar — drinks\",\"amount\":6500}").getResponse().getStatus()).isEqualTo(201);
		MvcResult d = post(desk, "/discounts", "{\"code\":\"philo10\"}");
		assertThat(d.getResponse().getStatus()).isEqualTo(201);
		long room = 2 * 69995, late = 10000, bar = 6500;
		long discount = Math.round((room + late + bar) * 0.10);
		assertThat(num(d, "$.amount")).isEqualTo(-discount);
		assertThat((String) read(d, "$.kind")).isEqualTo("discount");

		MvcResult f = folio(desk, resId);
		long subtotal = room + late + bar - discount;
		assertThat(num(f, "$.subtotal")).isEqualTo(subtotal);
		assertThat(num(f, "$.tax")).isEqualTo(Math.round(subtotal * 0.10));
		assertThat(num(f, "$.total")).isEqualTo(subtotal + Math.round(subtotal * 0.10));
		assertThat((List<String>) read(f, "$.lines[*].kind")).containsExactly("room", "addon", "fnb", "discount");
		assertThat((String) read(f, "$.status")).isEqualTo("unpaid");
		assertThat((String) read(f, "$.invoiceNo")).startsWith("FAC-");

		MvcResult res = mvc.perform(get("/api/reservations/" + resId).cookie(desk)).andReturn();
		assertThat(num(res, "$.total")).isEqualTo(num(f, "$.total"));
		assertThat(num(res, "$.balance")).isEqualTo(num(f, "$.total"));
		assertThat(audit.findAll()).anyMatch(e -> "billing.discount".equals(e.getAction()) && e.getRisk() == Risk.MEDIUM);
	}

	@Test
	void bigDiscountsAreHighRiskAndCodesMustExist() throws Exception {
		assertThat((String) read(post(desk, "/discounts", "{\"code\":\"NOPE\"}"), "$.code")).isEqualTo("unknown-promo-code");
		assertThat(post(desk, "/discounts", "{\"pct\":60}").getResponse().getStatus()).isEqualTo(400);
		assertThat(post(desk, "/discounts", "{\"pct\":20}").getResponse().getStatus()).isEqualTo(201);
		assertThat(audit.findAll()).anyMatch(e -> "billing.discount".equals(e.getAction()) && e.getRisk() == Risk.HIGH);
	}

	@Test
	void paymentsLowerTheBalanceButNeverBeyondIt() throws Exception {
		MvcResult p = post(desk, "/payments", "{\"method\":\"cash\",\"amount\":50000,\"payer\":\"Nadia\"}");
		assertThat(p.getResponse().getStatus()).isEqualTo(201);
		assertThat((String) read(p, "$.ref")).startsWith("TX");
		assertThat((String) read(p, "$.kind")).isEqualTo("payment");

		MvcResult f = folio(desk, resId);
		assertThat(num(f, "$.paid")).isEqualTo(50000);
		assertThat((String) read(f, "$.status")).isEqualTo("partial");

		long balance = num(f, "$.balance");
		assertThat((String) read(post(desk, "/payments", "{\"method\":\"card\",\"amount\":" + (balance + 1) + "}"), "$.code"))
				.isEqualTo("amount-exceeds-balance");
		assertThat((String) read(post(desk, "/payments", "{\"method\":\"airtel\",\"amount\":1000}"), "$.code")).isEqualTo("use-mobile-money");
		assertThat(post(desk, "/payments", "{\"method\":\"bank\",\"amount\":" + balance + ",\"ref\":\"VIR-2026-001\"}").getResponse().getStatus())
				.isEqualTo(201);
		assertThat((String) read(folio(desk, resId), "$.status")).isEqualTo("paid");
		assertThat((String) read(post(desk, "/payments", "{\"method\":\"cash\",\"amount\":1}"), "$.code")).isEqualTo("amount-exceeds-balance");

		// guests without an account get French messages, method included
		assertThat(messages.findAll()).anyMatch(m -> guest.getEmail().equals(m.getRecipient()) && m.getTemplate() == Template.PAYMENT_RECEIPT
				&& m.getBody().contains("Payé par: Espèces"));
	}

	@Test
	void onlyFinanceManagersAndAdminsRefundAndNeverMoreThanPaid() throws Exception {
		post(desk, "/payments", "{\"method\":\"cash\",\"amount\":40000}");
		assertThat((String) read(post(desk, "/refunds", "{\"method\":\"cash\",\"amount\":1000}"), "$.code")).isEqualTo("refund-not-allowed");

		Cookie finance = session(user(Role.FINANCE, false));
		assertThat((String) read(post(finance, "/refunds", "{\"method\":\"cash\",\"amount\":40001}"), "$.code")).isEqualTo("refund-exceeds-paid");
		MvcResult r = post(finance, "/refunds", "{\"method\":\"cash\",\"amount\":15000,\"reason\":\"Late check-in\"}");
		assertThat(r.getResponse().getStatus()).isEqualTo(201);
		assertThat(num(r, "$.amount")).isEqualTo(-15000);
		assertThat((String) read(r, "$.kind")).isEqualTo("refund");
		assertThat(num(folio(finance, resId), "$.paid")).isEqualTo(25000);
		assertThat(audit.findAll()).anyMatch(e -> "billing.refund".equals(e.getAction()) && e.getRisk() == Risk.MEDIUM);
	}

	@Test
	void guestsSeeOnlyTheirOwnFolioAndCantChangeIt() throws Exception {
		AppUser g = user(Role.GUEST, false);
		String mine = book(g.getGuestId());
		Cookie guestSession = session(g);
		assertThat(folio(guestSession, mine).getResponse().getStatus()).isEqualTo(200);
		assertThat(folio(guestSession, resId).getResponse().getStatus()).isEqualTo(404);
		assertThat(mvc.perform(postJson("/api/reservations/" + mine + "/charges", "{\"kind\":\"fnb\",\"en\":\"x\",\"amount\":1}").cookie(guestSession))
				.andReturn().getResponse().getStatus()).isEqualTo(403);
		assertThat(mvc.perform(get("/api/payments").cookie(guestSession)).andReturn().getResponse().getStatus()).isEqualTo(403);
	}

	@Test
	void housekeepingHasNoBilling() throws Exception {
		Cookie hk = session(user(Role.HOUSEKEEPING, false));
		assertThat(folio(hk, resId).getResponse().getStatus()).isEqualTo(403);
		assertThat(post(hk, "/charges", "{\"kind\":\"damage\",\"en\":\"Broken lamp\",\"amount\":5000}").getResponse().getStatus()).isEqualTo(403);
	}

	@Test
	void ledgerAndReconciliationAddUpByMethod() throws Exception {
		post(desk, "/payments", "{\"method\":\"card\",\"amount\":12345}");
		Cookie finance = session(user(Role.FINANCE, false));
		MvcResult ledger = mvc.perform(get("/api/payments?method=card").cookie(finance)).andReturn();
		assertThat((List<String>) read(ledger, "$[*].method")).isNotEmpty().allMatch("card"::equals);
		assertThat((List<String>) read(ledger, "$[*].guestName")).contains("Nadia Ella");

		MvcResult rec = mvc.perform(get("/api/billing/reconciliation").cookie(finance)).andReturn();
		assertThat(rec.getResponse().getStatus()).isEqualTo(200);
		assertThat((List<String>) read(rec, "$.byMethod[*].method")).containsExactly("airtel", "moov", "card", "cash", "bank");
		assertThat(num(rec, "$.collected")).isGreaterThanOrEqualTo(12345);
		assertThat(num(rec, "$.outstanding")).isPositive();
		assertThat((List<String>) read(mvc.perform(get("/api/promo-codes").cookie(finance)).andReturn(), "$[*].code"))
				.contains("PHILO10", "FIDELE15", "TOMBOLA");
	}

	@Test
	void chargesCanBeListedByStaffOnly() throws Exception {
		post(desk, "/charges", "{\"kind\":\"fnb\",\"en\":\"Bar\",\"fr\":\"Bar\",\"amount\":7000}");
		MvcResult all = mvc.perform(get("/api/charges").cookie(desk)).andReturn();
		assertThat(all.getResponse().getStatus()).isEqualTo(200);
		assertThat((List<String>) read(all, "$[*].resId")).contains(resId);
		MvcResult one = mvc.perform(get("/api/charges?reservationId=" + resId).cookie(desk)).andReturn();
		assertThat((List<String>) read(one, "$[*].resId")).isNotEmpty().allMatch(resId::equals);
		assertThat(mvc.perform(get("/api/charges").cookie(session(user(Role.HOUSEKEEPING, false)))).andReturn().getResponse().getStatus()).isEqualTo(403);
	}

	@Test
	void newBookingsAreConfirmedToTheGuest() {
		assertThat(messages.findAll()).anyMatch(m -> guest.getEmail().equals(m.getRecipient()) && m.getTemplate() == Template.BOOKING_CONFIRMATION
				&& m.getBody().contains("Nadia Ella"));
	}
}
