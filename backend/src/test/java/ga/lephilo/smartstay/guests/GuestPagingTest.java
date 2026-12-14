package ga.lephilo.smartstay.guests;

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
import ga.lephilo.smartstay.billing.FolioService;
import ga.lephilo.smartstay.common.HotelClock;
import ga.lephilo.smartstay.reservations.BookingChannel;
import ga.lephilo.smartstay.reservations.ResStatus;
import ga.lephilo.smartstay.reservations.Reservation;
import ga.lephilo.smartstay.reservations.ReservationRepository;
import ga.lephilo.smartstay.rooms.RoomType;
import jakarta.servlet.http.Cookie;

class GuestPagingTest extends ApiTestSupport {

	@Autowired
	HotelClock clock;
	@Autowired
	ReservationRepository reservations;
	@Autowired
	FolioService folios;

	Cookie desk;
	LocalDate today;
	/** A word only this test's guests have in their name, so other tests' guests don't count. */
	String tag;

	@BeforeEach
	void signIn() throws Exception {
		desk = session(user(Role.RECEPTIONIST, false));
		today = clock.today();
		tag = "Zq" + UUID.randomUUID().toString().substring(0, 6);
	}

	private Guest guest(String first, String nationality, int loyalty) {
		return guests.save(unsaved(first, nationality, loyalty));
	}

	private Guest unsaved(String first, String nationality, int loyalty) {
		Guest g = new Guest(first + " " + tag, uniqueEmail("pg"), "+241 06 00 00 00", nationality);
		g.setLoyalty(loyalty);
		return g;
	}

	private Reservation stay(Guest g, LocalDate in, int nights, ResStatus status) {
		Reservation r = new Reservation("PG-" + UUID.randomUUID().toString().substring(0, 8), g.getId(), RoomType.DUO, in, in.plusDays(nights), 2,
				BookingChannel.DIRECT, 69995, null);
		r.setStatus(status);
		return reservations.save(r);
	}

	private MvcResult get200(String url) throws Exception {
		MvcResult r = mvc.perform(get(url).cookie(desk)).andReturn();
		assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(200);
		return r;
	}

	@Test
	void eachRowCarriesTheGuestsStayFigures() throws Exception {
		Guest awa = guest("Awa", "Gabon", 0);
		Reservation past = stay(awa, today.minusDays(300), 3, ResStatus.CHECKED_OUT);
		Reservation now = stay(awa, today.minusDays(1), 2, ResStatus.CHECKED_IN);
		Reservation next = stay(awa, today.plusDays(20), 1, ResStatus.CONFIRMED);
		stay(awa, today.plusDays(40), 4, ResStatus.CANCELLED);

		MvcResult r = get200("/api/guests/page?q=" + tag + "&sort=name");
		assertThat((Integer) read(r, "$.total")).isEqualTo(1);
		long spent = folios.summary(past).total() + folios.summary(now).total() + folios.summary(next).total();
		assertThat(((Number) read(r, "$.items[0].spent")).longValue()).isEqualTo(spent);
		assertThat((Integer) read(r, "$.items[0].nights")).isEqualTo(6);
		assertThat((Boolean) read(r, "$.items[0].inHouse")).isTrue();
		assertThat((String) read(r, "$.items[0].next")).isEqualTo(today.plusDays(20).toString());
		assertThat((String) read(r, "$.items[0].last")).isEqualTo(today.minusDays(1).toString());
		assertThat((String) read(r, "$.items[0].guest.name")).isEqualTo("Awa " + tag);

		MvcResult one = get200("/api/guests/" + awa.getId() + "/row");
		assertThat(((Number) read(one, "$.spent")).longValue()).isEqualTo(spent);
		assertThat((Boolean) read(one, "$.inHouse")).isTrue();
		MvcResult summary = get200("/api/guests/summary");
		assertThat(((Number) read(summary, "$.inHouse")).longValue()).isPositive();
		assertThat(((Number) read(summary, "$.total")).longValue()).isGreaterThanOrEqualTo(1);
	}

	@Test
	void filtersSortsAndPages() throws Exception {
		Guest big = guest("Big", "Gabon", 10);
		stay(big, today.minusDays(200), 5, ResStatus.CHECKED_OUT);
		Guest small = guest("Small", "Cameroun", 900);
		stay(small, today.plusDays(5), 1, ResStatus.CONFIRMED);
		Guest none = guest("None", "Gabon", 50);
		none.setVip(true);
		guests.save(none);

		String base = "/api/guests/page?q=" + tag;
		assertThat((List<String>) read(get200(base), "$.items[*].guest.name"))
			.containsExactly("Big " + tag, "Small " + tag, "None " + tag); // most spent first
		assertThat((List<String>) read(get200(base + "&sort=loyalty"), "$.items[*].guest.name"))
			.containsExactly("Small " + tag, "None " + tag, "Big " + tag);
		assertThat((List<String>) read(get200(base + "&filter=upcoming"), "$.items[*].guest.name")).containsExactly("Small " + tag);
		assertThat((List<String>) read(get200(base + "&filter=vip"), "$.items[*].guest.name")).containsExactly("None " + tag);
		assertThat((List<String>) read(get200(base + "&nationality=Cameroun"), "$.items[*].guest.name")).containsExactly("Small " + tag);

		MvcResult page2 = get200(base + "&sort=name&size=2&page=1");
		assertThat((Integer) read(page2, "$.total")).isEqualTo(3);
		assertThat((List<String>) read(page2, "$.items[*].guest.name")).containsExactly("Small " + tag);
		assertThat((List<String>) read(get200("/api/guests/nationalities"), "$")).contains("Cameroun", "Gabon");
	}

	@Test
	void theStoreGetsOnlyCurrentGuests() throws Exception {
		Guest old = longAgo(unsaved("Old", "Gabon", 0));
		paidInFull(stay(old, today.minusDays(400), 2, ResStatus.CHECKED_OUT));
		Guest coming = longAgo(unsaved("Coming", "Gabon", 0));
		stay(coming, today.plusDays(3), 2, ResStatus.CONFIRMED);
		Guest fresh = guest("Fresh", "Gabon", 0); // added today, no booking yet

		List<String> names = read(get200("/api/guests?scope=current"), "$[*].name");
		assertThat(names).contains("Coming " + tag, "Fresh " + tag).doesNotContain("Old " + tag);
	}

	/** Saves the guest record as if created 500 days ago (created_at is written once). */
	private Guest longAgo(Guest g) {
		org.springframework.test.util.ReflectionTestUtils.setField(g, "createdAt", today.minusDays(500).atStartOfDay(clock.zone()).toInstant());
		return guests.save(g);
	}

	@Autowired
	ga.lephilo.smartstay.billing.PaymentRepository payments;

	private void paidInFull(Reservation r) {
		payments.save(new ga.lephilo.smartstay.billing.Payment(r.getId(), java.time.Instant.now(), ga.lephilo.smartstay.billing.PayMethod.CASH,
				folios.summary(r).total(), "T" + UUID.randomUUID().toString().substring(0, 6), ga.lephilo.smartstay.billing.PaymentKind.PAYMENT,
				null, null, null, null));
	}
}
