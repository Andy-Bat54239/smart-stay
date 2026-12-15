package ga.lephilo.smartstay.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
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
import ga.lephilo.smartstay.common.HotelClock;
import ga.lephilo.smartstay.guests.Guest;
import ga.lephilo.smartstay.reservations.BookingChannel;
import ga.lephilo.smartstay.reservations.ResStatus;
import ga.lephilo.smartstay.reservations.Reservation;
import ga.lephilo.smartstay.reservations.ReservationRepository;
import ga.lephilo.smartstay.rooms.RoomType;
import jakarta.servlet.http.Cookie;

class BillingPagingTest extends ApiTestSupport {

	@Autowired
	HotelClock clock;
	@Autowired
	ReservationRepository reservations;
	@Autowired
	PaymentRepository payments;
	@Autowired
	ChargeRepository charges;
	@Autowired
	FolioService folios;
	@Autowired
	AuditEntryRepository audit;

	Cookie finance;
	LocalDate today;

	@BeforeEach
	void signIn() throws Exception {
		finance = session(user(Role.FINANCE, false));
		today = clock.today();
	}

	private Reservation stay(Guest g, LocalDate in, ResStatus status) {
		Reservation r = new Reservation("PB-" + UUID.randomUUID().toString().substring(0, 8), g.getId(), RoomType.SOLO, in, in.plusDays(1), 1,
				BookingChannel.DIRECT, 49995, null);
		r.setStatus(status);
		return reservations.save(r);
	}

	private Payment pay(Reservation r, long amount, Instant at) {
		return payments.save(new Payment(r.getId(), at, PayMethod.CARD, amount, "T" + UUID.randomUUID().toString().substring(0, 6), PaymentKind.PAYMENT,
				null, null, null, null));
	}

	private MvcResult get200(String url) throws Exception {
		MvcResult r = mvc.perform(get(url).cookie(finance)).andReturn();
		assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(200);
		return r;
	}

	@Test
	void theStoreGetsTheMoneyOfCurrentBookingsOnly() throws Exception {
		Guest g = guestRecord("Ledger Scope");
		Reservation old = stay(g, today.minusDays(300), ResStatus.CHECKED_OUT);
		Payment oldPay = pay(old, folios.summary(old).total(), Instant.now().minusSeconds(300L * 86400));
		Charge oldCharge = charges.save(new Charge(old.getId(), Instant.now(), "Minibar", "Minibar", 1000, ChargeKind.FNB, null, null));
		pay(old, 1100, Instant.now()); // the minibar, with tax: nothing owed
		Reservation recent = stay(g, today.minusDays(5), ResStatus.CHECKED_OUT);
		Payment recentPay = pay(recent, 20000, Instant.now());

		List<String> current = read(get200("/api/payments?scope=current"), "$[*].id");
		assertThat(current).contains(recentPay.getId().toString()).doesNotContain(oldPay.getId().toString());
		List<String> all = read(get200("/api/payments"), "$[*].id");
		assertThat(all).contains(oldPay.getId().toString(), recentPay.getId().toString());
		List<String> chargeIds = read(get200("/api/charges?scope=current"), "$[*].id");
		assertThat(chargeIds).doesNotContain(oldCharge.getId().toString());
		List<String> folioRefs = read(get200("/api/billing/folios?scope=current"), "$[*].ref");
		assertThat(folioRefs).contains(recent.getRef()).doesNotContain(old.getRef());
	}

	@Test
	void anOldFolioIsFoundAndOpenedWithItsMoneyButNotItsNote() throws Exception {
		Guest g = guestRecord("Ancien Dossier");
		Reservation old = new Reservation("PB-" + UUID.randomUUID().toString().substring(0, 8), g.getId(), RoomType.SOLO, today.minusDays(300),
				today.minusDays(299), 1, BookingChannel.DIRECT, 49995, "Private note");
		old.setStatus(ResStatus.CHECKED_OUT);
		old = reservations.save(old);
		Charge charge = charges.save(new Charge(old.getId(), Instant.now(), "Minibar", "Minibar", 1000, ChargeKind.FNB, null, null));
		Payment paid = pay(old, folios.summary(old).total(), Instant.now());

		MvcResult found = get200("/api/billing/folios/page?size=5&q=" + old.getRef());
		assertThat((List<String>) read(found, "$.items[*].ref")).containsExactly(old.getRef());
		assertThat((Object) read(found, "$.items[0].note")).isNull();

		MvcResult one = get200("/api/billing/folios/" + old.getId());
		assertThat((String) read(one, "$.reservation.guestName")).isEqualTo("Ancien Dossier");
		assertThat((Object) read(one, "$.reservation.note")).isNull();
		assertThat((Integer) read(one, "$.reservation.balance")).isZero();
		assertThat((List<String>) read(one, "$.charges[*].id")).containsExactly(charge.getId().toString());
		assertThat((List<String>) read(one, "$.payments[*].id")).containsExactly(paid.getId().toString());

		Cookie housekeeping = session(user(Role.HOUSEKEEPING, false));
		for (String path : List.of("/api/billing/folios/" + old.getId(), "/api/billing/folios/page")) {
			assertThat(mvc.perform(get(path).cookie(housekeeping)).andReturn().getResponse().getStatus()).isEqualTo(403);
		}
		assertThat(mvc.perform(get("/api/billing/folios/" + UUID.randomUUID()).cookie(finance)).andReturn().getResponse().getStatus()).isEqualTo(404);
	}

	@Test
	void theFolioListIsFilteredAndSortedByBalanceOverTheWholeHistory() throws Exception {
		String name = "Filtre " + UUID.randomUUID().toString().substring(0, 8);
		Guest g = guestRecord(name);
		Reservation oldPaid = stay(g, today.minusDays(300), ResStatus.CHECKED_OUT);
		pay(oldPaid, folios.summary(oldPaid).total(), Instant.now());
		Reservation newerPaid = stay(g, today.minusDays(200), ResStatus.CHECKED_OUT);
		pay(newerPaid, folios.summary(newerPaid).total(), Instant.now());
		Reservation partlyPaid = stay(g, today.minusDays(250), ResStatus.CHECKED_OUT);
		pay(partlyPaid, 10000, Instant.now());
		Reservation upcoming = stay(g, today.plusDays(400), ResStatus.CONFIRMED);
		stay(g, today.minusDays(100), ResStatus.CANCELLED);

		String url = "/api/billing/folios/page?q=" + name + "&filter=";
		assertThat((List<String>) read(get200(url + "all"), "$.items[*].ref"))
				.containsExactly(upcoming.getRef(), partlyPaid.getRef(), newerPaid.getRef(), oldPaid.getRef());
		assertThat((List<String>) read(get200(url + "open"), "$.items[*].ref")).containsExactly(upcoming.getRef());
		assertThat((List<String>) read(get200(url + "due"), "$.items[*].ref")).containsExactly(upcoming.getRef(), partlyPaid.getRef());
		assertThat((List<String>) read(get200(url + "paid"), "$.items[*].ref")).containsExactly(newerPaid.getRef(), oldPaid.getRef());

		MvcResult second = get200(url + "all&size=3&page=1");
		assertThat((Integer) read(second, "$.total")).isEqualTo(4);
		assertThat((List<String>) read(second, "$.items[*].ref")).containsExactly(oldPaid.getRef());
		assertThat(mvc.perform(get(url + "nonsense").cookie(finance)).andReturn().getResponse().getStatus()).isEqualTo(400);
	}

	@Test
	void theFinancialReportHoldsEveryFolioAndPaymentAndIsAudited() throws Exception {
		Guest g = guestRecord("Rapport Complet");
		Reservation old = stay(g, today.minusDays(300), ResStatus.CHECKED_OUT);
		FolioService.Summary f = folios.summary(old);
		Payment paid = pay(old, f.total(), Instant.parse("2020-05-01T23:30:00Z")); // 00:30 the next day at the hotel
		Reservation cancelled = stay(g, today.minusDays(250), ResStatus.CANCELLED);

		MvcResult r = get200("/api/billing/export.csv");
		assertThat(r.getResponse().getHeader("Content-Disposition")).contains("financial-report-" + today + ".csv");
		String csv = new String(r.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
		assertThat(csv.lines()).contains(
				"\"%s\",\"Rapport Complet\",\"%s\",\"%s\",\"%d\",\"%d\",\"%d\",\"%d\",\"0\",\"checked-out\"".formatted(old.getRef(), old.getCheckIn(),
						old.getCheckOut(), f.subtotal(), f.tax(), f.total(), f.total()),
				"Date,Ref,Method,Type,Amount,Transaction",
				"\"2020-05-02 00:30\",\"%s\",\"card\",\"payment\",\"%d\",\"%s\"".formatted(old.getRef(), f.total(), paid.getRef()));
		assertThat(csv).doesNotContain(cancelled.getRef());
		assertThat(audit.findAll()).anyMatch(e -> "billing.export".equals(e.getAction()));
		for (Role role : List.of(Role.HOUSEKEEPING, Role.GUEST)) {
			assertThat(mvc.perform(get("/api/billing/export.csv").cookie(session(user(role, false)))).andReturn().getResponse().getStatus()).isEqualTo(403);
		}
	}

	@Test
	void theLedgerComesAPageAtATimeNewestFirst() throws Exception {
		Guest g = guestRecord("Ledger Pages");
		Reservation r = stay(g, today.minusDays(2), ResStatus.CHECKED_OUT);
		Instant base = Instant.parse("2020-03-01T10:00:00Z");
		for (int i = 0; i < 5; i++) {
			pay(r, 1000 + i, base.plusSeconds(i * 3600L));
		}

		String url = "/api/payments/page?from=2020-03-01&to=2020-03-01&size=2";
		MvcResult first = get200(url);
		assertThat((Integer) read(first, "$.total")).isEqualTo(5);
		assertThat((List<Integer>) read(first, "$.items[*].amount")).containsExactly(1004, 1003);
		assertThat((String) read(first, "$.items[0].reservationRef")).isEqualTo(r.getRef());
		assertThat((List<Integer>) read(get200(url + "&page=2"), "$.items[*].amount")).containsExactly(1000);
		assertThat((Integer) read(get200(url + "&method=cash"), "$.total")).isZero();
	}
}
