package ga.lephilo.smartstay.payments;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import ga.lephilo.smartstay.ApiTestSupport;
import ga.lephilo.smartstay.access.Role;
import ga.lephilo.smartstay.audit.AuditEntryRepository;
import ga.lephilo.smartstay.audit.Risk;
import ga.lephilo.smartstay.auth.AppUser;
import ga.lephilo.smartstay.billing.PaymentRepository;
import ga.lephilo.smartstay.common.HotelClock;
import ga.lephilo.smartstay.rooms.Room;
import ga.lephilo.smartstay.rooms.RoomStatus;
import ga.lephilo.smartstay.rooms.RoomType;
import jakarta.servlet.http.Cookie;

class MobileMoneyTest extends ApiTestSupport {

	@Autowired
	HotelClock clock;
	@Autowired
	PaymentIntentRepository intents;
	@Autowired
	PaymentRepository payments;
	@Autowired
	SandboxMobileMoneyGateway sandbox;
	@Autowired
	MobileMoneyService mobileMoney;
	@Autowired
	AuditEntryRepository audit;

	Cookie desk;
	String resId;

	@BeforeEach
	void aBooking() throws Exception {
		desk = session(user(Role.RECEPTIONIST, false));
		resId = book(desk, guestRecord("Ines Mouele").getId());
	}

	private String book(Cookie who, UUID guestId) throws Exception {
		Room room = room(RoomType.VIP, RoomStatus.AVAILABLE);
		LocalDate today = clock.today();
		MvcResult r = mvc.perform(postJson("/api/reservations", """
				{"guestId":%s,"roomType":"VIP","roomId":%s,"checkIn":"%s","checkOut":"%s","adults":2}"""
				.formatted(guestId == null ? null : "\"" + guestId + "\"", guestId == null ? null : "\"" + room.getId() + "\"", today, today.plusDays(3)))
				.cookie(who)).andReturn();
		assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(201);
		return read(r, "$.id");
	}

	private MvcResult start(Cookie who, String reservation, String phone, long amount, String key) throws Exception {
		var req = postJson("/api/payments/mobile-money", """
				{"reservationId":"%s","method":"airtel","amount":%d,"phone":"%s"}""".formatted(reservation, amount, phone)).cookie(who);
		if (key != null) {
			req.header("Idempotency-Key", key);
		}
		return mvc.perform(req).andReturn();
	}

	private MvcResult poll(Cookie who, String intentId) throws Exception {
		return mvc.perform(get("/api/payments/intents/" + intentId).cookie(who)).andReturn();
	}

	private MvcResult callback(String body, String signature) throws Exception {
		return mvc.perform(post("/api/payments/callback/sandbox").contentType(MediaType.APPLICATION_JSON).content(body)
				.header(SandboxMobileMoneyGateway.SIGNATURE_HEADER, signature)).andReturn();
	}

	private long paymentsFor(String intentId) {
		return payments.findAll().stream().filter(p -> UUID.fromString(intentId).equals(p.getIntentId())).count();
	}

	@Test
	void anAnsweredRequestBecomesOnePayment() throws Exception {
		MvcResult s = start(desk, resId, "+241 07 11 22 33", 30000, null);
		assertThat(s.getResponse().getStatus()).isEqualTo(201);
		assertThat((String) read(s, "$.status")).isEqualTo("pending");
		assertThat((String) read(s, "$.phoneHint")).isEqualTo("••• 233");
		String id = read(s, "$.id");

		assertThat((String) read(poll(desk, id), "$.status")).isEqualTo("succeeded");
		assertThat((String) read(poll(desk, id), "$.status")).isEqualTo("succeeded");
		assertThat(paymentsFor(id)).isEqualTo(1);

		MvcResult f = mvc.perform(get("/api/reservations/" + resId + "/folio").cookie(desk)).andReturn();
		assertThat(((Number) read(f, "$.paid")).longValue()).isEqualTo(30000);
		assertThat((String) read(f, "$.payments[0].source")).isEqualTo("mobile-money");
		assertThat((String) read(f, "$.payments[0].method")).isEqualTo("airtel");

		// a late callback from the provider changes nothing
		String ref = intents.findById(UUID.fromString(id)).orElseThrow().getProviderRef();
		String body = "{\"providerRef\":\"" + ref + "\",\"status\":\"succeeded\"}";
		assertThat(callback(body, sandbox.sign(body)).getResponse().getStatus()).isEqualTo(200);
		assertThat(paymentsFor(id)).isEqualTo(1);
	}

	@Test
	void aSignedCallbackSettlesTheRequestOnce() throws Exception {
		String id = read(start(desk, resId, "+241 07 11 22 99", 25000, null), "$.id"); // …99 never answers a poll
		assertThat((String) read(poll(desk, id), "$.status")).isEqualTo("pending");
		String ref = intents.findById(UUID.fromString(id)).orElseThrow().getProviderRef();
		String body = "{\"providerRef\":\"" + ref + "\",\"status\":\"succeeded\",\"operatorRef\":\"AM123\"}";

		MvcResult forged = callback(body, "0".repeat(64));
		assertThat(forged.getResponse().getStatus()).isEqualTo(401);
		assertThat((String) read(forged, "$.code")).isEqualTo("invalid-signature");
		assertThat(audit.findAll()).anyMatch(e -> "payment.callback.rejected".equals(e.getAction()) && e.getRisk() == Risk.HIGH);
		assertThat(paymentsFor(id)).isZero();

		assertThat((String) read(callback(body, sandbox.sign(body)), "$.status")).isEqualTo("succeeded");
		assertThat((String) read(callback(body, sandbox.sign(body)), "$.status")).isEqualTo("succeeded");
		assertThat(paymentsFor(id)).isEqualTo(1);
	}

	@Test
	void settlingAtTheSameTimeStillRecordsOnePayment() throws Exception {
		String id = read(start(desk, resId, "+241 07 44 55 66", 20000, null), "$.id");
		UUID intent = UUID.fromString(id);
		try (ExecutorService pool = Executors.newFixedThreadPool(6)) {
			var tasks = IntStream.range(0, 6).<Callable<Object>>mapToObj(i -> () -> mobileMoney.refresh(intent)).toList();
			for (var f : pool.invokeAll(tasks)) {
				f.get();
			}
		}
		assertThat(paymentsFor(id)).isEqualTo(1);
		assertThat(intents.findById(intent).orElseThrow().getStatus()).isEqualTo(IntentStatus.SUCCEEDED);
	}

	@Test
	void declinedRequestsRecordNoPayment() throws Exception {
		String id = read(start(desk, resId, "+241 07 11 22 00", 10000, null), "$.id");
		MvcResult p = poll(desk, id);
		assertThat((String) read(p, "$.status")).isEqualTo("failed");
		assertThat((String) read(p, "$.failureReason")).isEqualTo("insufficient-funds");
		assertThat(paymentsFor(id)).isZero();
	}

	@Test
	void retriesWithTheSameKeyDoNotChargeTwice() throws Exception {
		String key = UUID.randomUUID().toString();
		String first = read(start(desk, resId, "+241 07 11 22 99", 15000, key), "$.id");
		assertThat((String) read(start(desk, resId, "+241 07 11 22 99", 15000, key), "$.id")).isEqualTo(first);
		assertThat((String) read(start(desk, resId, "+241 07 11 22 99", 16000, key), "$.code")).isEqualTo("idempotency-key-reused");
		assertThat((String) read(start(desk, resId, "+241 07 11 22 99", 15000, null), "$.code")).isEqualTo("payment-in-progress");
	}

	@Test
	void aSplitBillSendsSeveralRequestsWithinTheBalance() throws Exception {
		long balance = ((Number) read(mvc.perform(get("/api/reservations/" + resId + "/folio").cookie(desk)).andReturn(), "$.balance")).longValue();
		long share = balance / 3;
		// phones ending 99 never answer, so the requests stay waiting
		assertThat(start(desk, resId, "+241 07 10 01 99", share, null).getResponse().getStatus()).isEqualTo(201);
		assertThat(start(desk, resId, "+241 07 10 02 99", share, null).getResponse().getStatus()).isEqualTo(201);
		assertThat((String) read(start(desk, resId, "+241 07 10 03 99", share + 3, null), "$.code")).isEqualTo("pending-exceeds-balance");
		assertThat((String) read(start(desk, resId, "+241 07 10 02 99", 100, null), "$.code")).isEqualTo("payment-in-progress");
		assertThat(start(desk, resId, "+241 07 10 03 99", balance - 2 * share, null).getResponse().getStatus()).isEqualTo(201);
	}

	@Test
	void amountsAreCheckedAgainstTheBalance() throws Exception {
		assertThat((String) read(start(desk, resId, "+241 07 11 22 33", 10_000_000, null), "$.code")).isEqualTo("amount-exceeds-balance");
	}

	@Test
	void guestsPayOnlyForTheirOwnBookings() throws Exception {
		AppUser g = user(Role.GUEST, false);
		Cookie guest = session(g);
		String mine = book(desk, g.getGuestId());
		MvcResult s = start(guest, mine, "+241 07 11 22 33", 5000, null);
		assertThat(s.getResponse().getStatus()).isEqualTo(201);
		assertThat((String) read(poll(guest, read(s, "$.id")), "$.status")).isEqualTo("succeeded");
		assertThat(start(guest, resId, "+241 07 11 22 33", 5000, null).getResponse().getStatus()).isEqualTo(404);
		assertThat(poll(session(user(Role.HOUSEKEEPING, false)), read(s, "$.id")).getResponse().getStatus()).isEqualTo(403);
	}
}
