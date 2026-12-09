package ga.lephilo.smartstay.automations;

import java.time.Instant;
import java.time.ZonedDateTime;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import ga.lephilo.smartstay.broadcasts.BroadcastService;
import ga.lephilo.smartstay.reports.ReportScheduleService;

/**
 * Runs the automated guest messages every 15 minutes, and sends scheduled broadcasts and scheduled
 * reports every minute.
 * Off in tests ({@code smartstay.automations.enabled=false}), which call the passes directly.
 * One server only: two instances would each run the passes (the claims keep messages single anyway).
 */
@Component
@ConditionalOnProperty(name = "smartstay.automations.enabled", havingValue = "true", matchIfMissing = true)
public class MessagingSchedule {

	private final Reminders reminders;
	private final BroadcastService broadcasts;
	private final ReportScheduleService reports;

	public MessagingSchedule(Reminders reminders, BroadcastService broadcasts, ReportScheduleService reports) {
		this.reminders = reminders;
		this.broadcasts = broadcasts;
		this.reports = reports;
	}

	@Scheduled(cron = "0 */15 * * * *")
	public void reminders() {
		reminders.run(ZonedDateTime.now());
	}

	@Scheduled(fixedDelay = 60_000, initialDelay = 20_000)
	public void broadcasts() {
		broadcasts.sendDue(Instant.now());
	}

	@Scheduled(fixedDelay = 60_000, initialDelay = 30_000)
	public void reports() {
		reports.sendDue(Instant.now());
	}
}
