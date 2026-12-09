package ga.lephilo.smartstay.assistant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Deletes old conversations every night (retention in {@link AssistantProperties}). */
@Component
class AssistantSchedule {

	private static final Logger log = LoggerFactory.getLogger(AssistantSchedule.class);

	private final AssistantService assistant;

	AssistantSchedule(AssistantService assistant) {
		this.assistant = assistant;
	}

	@Scheduled(cron = "0 30 3 * * *", zone = "${smartstay.timezone:Africa/Libreville}")
	void purge() {
		int n = assistant.purge();
		if (n > 0) {
			log.info("Deleted {} old assistant conversation(s)", n);
		}
	}
}
