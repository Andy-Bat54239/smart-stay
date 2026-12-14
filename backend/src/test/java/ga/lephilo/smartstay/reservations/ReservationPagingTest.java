package ga.lephilo.smartstay.reservations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MvcResult;

import ga.lephilo.smartstay.ApiTestSupport;
import ga.lephilo.smartstay.access.Role;
import ga.lephilo.smartstay.auth.AppUser;
import ga.lephilo.smartstay.billing.Charge;
import ga.lephilo.smartstay.billing.ChargeKind;
import ga.lephilo.smartstay.billing.ChargeRepository;
import ga.lephilo.smartstay.billing.FolioBalance;
import ga.lephilo.smartstay.billing.FolioService;
import ga.lephilo.smartstay.billing.PayMethod;
import ga.lephilo.smartstay.billing.Payment;
import ga.lephilo.smartstay.billing.PaymentKind;
import ga.lephilo.smartstay.billing.PaymentRepository;
import ga.lephilo.smartstay.common.HotelClock;
import ga.lephilo.smartstay.guests.Guest;
import ga.lephilo.smartstay.pricing.AddOnPer;
import ga.lephilo.smartstay.pricing.Taxes;
import ga.lephilo.smartstay.rooms.RoomType;
import jakarta.persistence.EntityManager;
import jakarta.servlet.http.Cookie;

class ReservationPagingTest extends ApiTestSupport {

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
	EntityManager em;

	Cookie desk;
	LocalDate today;

	@BeforeEach
	void signIn() throws Exception {
		desk = session(user(Role.RECEPTIONIST, false));
		today = clock.today();
	}

	/** A booking written straight to the database (past dates are refused by the API). */
	private Reservation stay(Guest g, String ref, LocalDate in, int nights, ResStatus status) {
		Reservation r = new Reservation(ref, g.getId(), RoomType.DUO, in, in.plusDays(nights), 2, BookingChannel.DIRECT, 69995, null);
		r.setTaxRates(new Taxes.Rates(1000, 0));
		r.setStatus(status);
		return reservations.save(r);
	}

	private void pay(Reservation r, long amount) {
		payments.save(new Payment(r.getId(), Instant.now(), PayMethod.CASH, amount, "T" + UUID.randomUUID().toString().substring(0, 6),
				amount < 0 ? PaymentKind.REFUND : PaymentKind.PAYMENT, null, null, null, null));
	}

	private static String ref() {
		return "PG-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
	}

	private MvcResult get200(String url) throws Exception {
		MvcResult r = mvc.perform(get(url).cookie(desk)).andReturn();
		assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(200);
		return r;
	}

	@Test
	void theBalanceViewMatchesTheFolioService() {
		Guest g = guestRecord("Folio Check");
		Reservation odd = stay(g, ref(), today.minusDays(200), 3, ResStatus.CHECKED_OUT);
		odd.setTaxRates(new Taxes.Rates(1850, 333)); // rounding on both lines
		odd.getAddOns().add(new ga.lephilo.smartstay.reservations.BookedAddOn("buffet", 10001, AddOnPer.PERSON));
		odd.getAddOns().add(new ga.lephilo.smartstay.reservations.BookedAddOn("late", 9999, AddOnPer.STAY));
		odd.getAddOns().add(new ga.lephilo.smartstay.reservations.BookedAddOn("shuttle", 4999, AddOnPer.NIGHT));
		reservations.save(odd);
		charges.save(new Charge(odd.getId(), Instant.now(), "Minibar", "Minibar", 7333, ChargeKind.FNB, null, null));
		charges.save(new Charge(odd.getId(), Instant.now(), "Promo", "Promo", -5001, ChargeKind.DISCOUNT, null, null));
		pay(odd, 50000);
		pay(odd, -1234);

		List<Reservation> all = reservations.findAll();
		Map<UUID, FolioService.Summary> expected = folios.summaries(all);
		Map<UUID, FolioBalance> view = em.createQuery("select f from FolioBalance f", FolioBalance.class).getResultList().stream()
			.collect(java.util.stream.Collectors.toMap(FolioBalance::getReservationId, f -> f));
		assertThat(view).hasSize(all.size());
		for (Reservation r : all) {
			FolioService.Summary s = expected.get(r.getId());
			FolioBalance f = view.get(r.getId());
			assertThat(List.of(f.getSubtotal(), f.getTotal(), f.getPaid(), f.getBalance())).as(r.getRef())
				.containsExactly(s.subtotal(), s.total(), s.paid(), s.balance());
		}
	}

	@Test
	void theWorkingSetKeepsCurrentStaysAndOldOnesThatStillOwe() throws Exception {
		Guest g = guestRecord("Working Set");
		Reservation oldPaid = stay(g, ref(), today.minusDays(200), 2, ResStatus.CHECKED_OUT);
		pay(oldPaid, folios.summary(oldPaid).total());
		Reservation oldOwing = stay(g, ref(), today.minusDays(150), 2, ResStatus.CHECKED_OUT);
		pay(oldOwing, 1000);
		Reservation oldCancelled = stay(g, ref(), today.minusDays(120), 2, ResStatus.CANCELLED);
		Reservation recent = stay(g, ref(), today.minusDays(30), 2, ResStatus.CHECKED_OUT);
		pay(recent, folios.summary(recent).total());
		Reservation upcoming = stay(g, ref(), today.plusDays(10), 2, ResStatus.CONFIRMED);

		List<String> current = read(get200("/api/reservations?scope=current&guestId=" + g.getId()), "$[*].ref");
		assertThat(current).containsExactlyInAnyOrder(oldOwing.getRef(), recent.getRef(), upcoming.getRef());
		List<String> everything = read(get200("/api/reservations?guestId=" + g.getId()), "$[*].ref");
		assertThat(everything).contains(oldPaid.getRef(), oldCancelled.getRef()).hasSize(5);
	}

	@Test
	void historyComesAPageAtATimeWithSearchAndCounts() throws Exception {
		Guest g = guestRecord("Ondine Pagination");
		for (int i = 0; i < 5; i++) {
			stay(g, ref(), today.minusDays(400 - i * 30L), 2, ResStatus.CHECKED_OUT);
		}
		stay(g, ref(), today.minusDays(10), 1, ResStatus.CANCELLED);

		String base = "/api/reservations/page?guestId=" + g.getId();
		MvcResult first = get200(base + "&size=2");
		assertThat((Integer) read(first, "$.total")).isEqualTo(6);
		assertThat((Integer) read(first, "$.size")).isEqualTo(2);
		List<String> firstIns = read(first, "$.items[*].checkIn");
		assertThat(firstIns.getFirst()).isEqualTo(today.minusDays(10).toString()); // newest first
		assertThat((Integer) read(first, "$.counts['checked-out']")).isEqualTo(5);
		assertThat((Integer) read(first, "$.counts.cancelled")).isEqualTo(1);

		MvcResult last = get200(base + "&size=2&page=2&sort=checkIn");
		assertThat((List<?>) read(last, "$.items")).hasSize(2);
		assertThat((String) read(last, "$.items[1].checkIn")).isEqualTo(today.minusDays(10).toString());

		MvcResult cancelled = get200(base + "&status=cancelled");
		assertThat((Integer) read(cancelled, "$.total")).isEqualTo(1);
		assertThat((Integer) read(cancelled, "$.counts['checked-out']")).as("counts ignore the status filter").isEqualTo(5);

		assertThat((Integer) read(get200("/api/reservations/page?q=ondine"), "$.total")).isEqualTo(6);
		String oneRef = read(first, "$.items[1].ref");
		assertThat((List<String>) read(get200("/api/reservations/page?q=" + oneRef.toLowerCase()), "$.items[*].ref")).containsExactly(oneRef);
	}

	@Test
	void aGuestPagesOnlyTheirOwnBookings() throws Exception {
		AppUser me = user(Role.GUEST, false);
		Guest mine = guests.findById(me.getGuestId()).orElseThrow();
		stay(mine, ref(), today.minusDays(60), 2, ResStatus.CHECKED_OUT);
		stay(guestRecord("Someone Else"), ref(), today.minusDays(60), 2, ResStatus.CHECKED_OUT);

		MvcResult r = mvc.perform(get("/api/reservations/page?size=100").cookie(session(me))).andReturn();
		assertThat((Integer) read(r, "$.total")).isEqualTo(1);
		assertThat((String) read(r, "$.items[0].guestId")).isEqualTo(mine.getId().toString());
		assertThat(mvc.perform(get("/api/reservations/export.csv").cookie(session(me))).andReturn().getResponse().getStatus()).isEqualTo(403);
	}

	@Test
	void staffExportTheFilteredHistory() throws Exception {
		Guest g = guestRecord("Csv Export Guest");
		Reservation r = stay(g, ref(), today.minusDays(300), 2, ResStatus.CHECKED_OUT);
		String csv = get200("/api/reservations/export.csv?q=" + r.getRef()).getResponse().getContentAsString();
		assertThat(csv.lines().toList()).hasSize(2);
		assertThat(csv).contains(r.getRef(), "Csv Export Guest", "checked-out");
	}
}
