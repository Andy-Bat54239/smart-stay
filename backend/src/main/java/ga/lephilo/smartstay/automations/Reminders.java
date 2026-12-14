package ga.lephilo.smartstay.automations;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import ga.lephilo.smartstay.common.HotelClock;
import ga.lephilo.smartstay.messaging.Channel;
import ga.lephilo.smartstay.reservations.ReservationRepository;

/**
 * One pass of the scheduled guest messages (R2–R6). Each rule sends while its message is still
 * useful, so a pass missed (the server was off) catches up but nothing goes out late:
 * <ul>
 * <li>R2 pre-arrival: arriving in 1 or 2 days;
 * <li>R3 check-in reminder: on the arrival day;
 * <li>R4 check-out reminder: on the departure day, from 08:00, while checked in;
 * <li>R5 thank-you: 1 to 3 days after check-out;
 * <li>R6 deposit reminder: booked at least 24 h ago, nothing paid, before the arrival day.
 * </ul>
 * Nothing goes out between 21:00 and 07:00 hotel time. Each message is its own transaction.
 */
@Component
public class Reminders {

	private static final Logger log = LoggerFactory.getLogger(Reminders.class);

	static final LocalTime DAY_STARTS = LocalTime.of(7, 0);
	static final LocalTime DAY_ENDS = LocalTime.of(21, 0);
	static final LocalTime CHECKOUT_FROM = LocalTime.of(8, 0);

	private final AutoRuleRepository rules;
	private final AutoSends sends;
	private final AutomationService automations;
	private final ReservationRepository reservations;
	private final HotelClock clock;

	public Reminders(AutoRuleRepository rules, AutoSends sends, AutomationService automations, ReservationRepository reservations,
			HotelClock clock) {
		this.rules = rules;
		this.sends = sends;
		this.automations = automations;
		this.reservations = reservations;
		this.clock = clock;
	}

	/** Sends what is due at {@code at}; returns how many messages went out. */
	public int run(ZonedDateTime at) {
		ZonedDateTime now = at.withZoneSameInstant(clock.zone());
		LocalTime time = now.toLocalTime();
		if (time.isBefore(DAY_STARTS) || !time.isBefore(DAY_ENDS)) {
			return 0;
		}
		int sent = 0;
		for (AutoRule rule : rules.findAllByOrderById()) {
			if (!rule.isEnabled() || rule.getId() == RuleId.R1) {
				continue;
			}
			List<UUID> due = due(rule.getId(), now);
			Set<UUID> done = due.isEmpty() ? Set.of() : sends.done(rule.getId(), due);
			for (UUID id : due) {
				if (done.contains(id)) {
					continue;
				}
				try {
					Channel used = automations.remind(rule.getId(), id);
					if (used != null) {
						sent++;
					}
				}
				catch (RuntimeException ex) {
					log.warn("{} for booking {} not sent: {}", rule.getId(), id, ex.getMessage());
				}
			}
		}
		if (sent > 0) {
			log.info("Automated guest messages: {} sent", sent);
		}
		return sent;
	}

	/** Bookings inside the rule's window at {@code now} (hotel time). */
	private List<UUID> due(RuleId rule, ZonedDateTime now) {
		LocalDate d = now.toLocalDate();
		var statuses = AutomationService.STATUSES.get(rule);
		return switch (rule) {
			case R2 -> reservations.idsArriving(d.plusDays(1), d.plusDays(2), statuses);
			case R3 -> reservations.idsArriving(d, d, statuses);
			case R4 -> now.toLocalTime().isBefore(CHECKOUT_FROM) ? List.of() : reservations.idsLeaving(d, d, statuses);
			case R5 -> reservations.idsLeaving(d.minusDays(3), d.minusDays(1), statuses);
			case R6 -> reservations.idsArrivingAfter(d, now.toInstant().minus(Duration.ofHours(24)), statuses);
			case R1 -> List.of();
		};
	}
}
