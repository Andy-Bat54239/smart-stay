package ga.lephilo.smartstay.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import ga.lephilo.smartstay.backups.BackupService;

/** Nightly retention (03:30 hotel time), grant-ended notices and the backup check every 15 minutes. Off in tests ({@code smartstay.security.jobs}). */
@Component
@ConditionalOnProperty(name = "smartstay.security.jobs", havingValue = "true", matchIfMissing = true)
class SecuritySchedule {

	private static final Logger log = LoggerFactory.getLogger(SecuritySchedule.class);

	private final RetentionService retention;
	private final AccessService access;
	private final DeviceSessions devices;
	private final BackupService backups;

	SecuritySchedule(RetentionService retention, AccessService access, DeviceSessions devices, BackupService backups) {
		this.retention = retention;
		this.access = access;
		this.devices = devices;
		this.backups = backups;
	}

	@Scheduled(cron = "0 30 3 * * *", zone = "${smartstay.timezone:Africa/Libreville}")
	void nightly() {
		int chats = retention.purgeChats();
		int guests = retention.anonymiseDue();
		int devicesForgotten = devices.cleanUp();
		if (chats + guests + devicesForgotten > 0) {
			log.info("Retention: {} chat(s) deleted, {} guest(s) anonymised, {} old device record(s) forgotten", chats, guests, devicesForgotten);
		}
	}

	@Scheduled(fixedDelay = 900_000, initialDelay = 60_000)
	void grantsEnded() {
		access.endExpired();
	}

	/** Starts 5 minutes after the API so a backup service started at the same time has written its heartbeat. */
	@Scheduled(fixedDelay = 900_000, initialDelay = 300_000)
	void backups() {
		backups.check();
	}
}
