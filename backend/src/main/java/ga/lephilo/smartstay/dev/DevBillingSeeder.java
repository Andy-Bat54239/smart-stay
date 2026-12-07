package ga.lephilo.smartstay.dev;

import java.time.Instant;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import ga.lephilo.smartstay.billing.Charge;
import ga.lephilo.smartstay.billing.ChargeKind;
import ga.lephilo.smartstay.billing.ChargeRepository;
import ga.lephilo.smartstay.billing.PayMethod;
import ga.lephilo.smartstay.billing.Payment;
import ga.lephilo.smartstay.billing.PaymentKind;
import ga.lephilo.smartstay.billing.PaymentRepository;
import ga.lephilo.smartstay.common.HotelClock;
import ga.lephilo.smartstay.reservations.ResStatus;
import ga.lephilo.smartstay.reservations.Reservation;
import ga.lephilo.smartstay.reservations.ReservationRepository;

/**
 * The frontend's demo ledger ({@code seedCharges} in seed2.ts and the payments built from each
 * booking's {@code paidRatio} in seed.ts) for the {@code dev} profile. The 16 demo bookings are
 * LP-4810 to LP-4825 ({@link DevHotelSeeder} creates them first on a new database). Runs once, while
 * there are no charges or payments.
 */
@Component
@Profile("dev")
@Order(3)
public class DevBillingSeeder implements ApplicationRunner {

	private static final Logger log = LoggerFactory.getLogger(DevBillingSeeder.class);

	/** Share of the room price (with tax) already paid on B01…B16, as in seed.ts. */
	private static final double[] PAID = { 1, 0.5, 1, 0.5, 0.25, 1, 0, 0, 1, 0.3, 0.5, 0, 0.5, 0, 0.25, 0.5 };
	private static final PayMethod[] METHODS = { PayMethod.AIRTEL, PayMethod.MOOV, PayMethod.CARD, PayMethod.CASH, PayMethod.BANK };

	private final ReservationRepository reservations;
	private final ChargeRepository charges;
	private final PaymentRepository payments;
	private final HotelClock clock;

	public DevBillingSeeder(ReservationRepository reservations, ChargeRepository charges, PaymentRepository payments, HotelClock clock) {
		this.reservations = reservations;
		this.charges = charges;
		this.payments = payments;
		this.clock = clock;
	}

	@Override
	@Transactional
	public void run(ApplicationArguments args) {
		if (charges.count() > 0 || payments.count() > 0) {
			return;
		}
		Map<String, Reservation> byRef = new java.util.HashMap<>();
		reservations.findAll().forEach(r -> byRef.put(r.getRef(), r));
		if (!byRef.containsKey("LP-4810")) {
			return;
		}
		Instant now = Instant.now();
		int n = 0;
		for (int i = 0; i < PAID.length; i++) {
			Reservation r = byRef.get("LP-" + (4810 + i));
			if (r == null || PAID[i] == 0) {
				continue;
			}
			long amount = Math.round(r.getNightlyRate() * r.nights() * 1.1 * PAID[i]);
			boolean inHouse = r.getStatus() == ResStatus.CHECKED_IN || r.getStatus() == ResStatus.CHECKED_OUT;
			Instant at = r.getStatus() == ResStatus.CHECKED_IN ? now.minus((n + 1) * 18L, ChronoUnit.MINUTES)
					: earliest(at(r.getCheckIn().minusDays(5), 10), now.minus(n + 1L, ChronoUnit.HOURS));
			payments.save(new Payment(r.getId(), at, METHODS[n % METHODS.length], amount, "TX" + payments.nextRef(),
					inHouse ? PaymentKind.PAYMENT : PaymentKind.DEPOSIT, null, null, null, null));
			n++;
		}
		var today = clock.today();
		List<Object[]> seed = List.of(
				new Object[] { "LP-4810", at(today.minusDays(1), 20), "Dinner buffet × 2", "Buffet du soir × 2", 20000L, ChargeKind.FNB },
				new Object[] { "LP-4810", earliest(at(today, 8), now), "Laundry", "Blanchisserie", 6500L, ChargeKind.SERVICE },
				new Object[] { "LP-4811", earliest(at(today, 13), now), "Bar — drinks", "Bar — boissons", 8500L, ChargeKind.FNB },
				new Object[] { "LP-4812", at(today.minusDays(1), 9), "Broken glass", "Verre cassé", 3000L, ChargeKind.DAMAGE });
		for (Object[] c : seed) {
			Reservation r = byRef.get((String) c[0]);
			if (r != null) {
				charges.save(new Charge(r.getId(), (Instant) c[1], (String) c[2], (String) c[3], (Long) c[4], (ChargeKind) c[5], null, null));
			}
		}
		log.info("Dev data: {} payments, {} charges", n, seed.size());
	}

	private Instant at(java.time.LocalDate day, int hour) {
		return day.atTime(LocalTime.of(hour, 0)).atZone(clock.zone()).toInstant();
	}

	private static Instant earliest(Instant a, Instant b) {
		return a.isBefore(b) ? a : b;
	}
}
