package ga.lephilo.smartstay.common;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Background jobs: mobile-money sweeps, live-stream heartbeats, reminders and scheduled reports. */
@Configuration
@EnableScheduling
public class SchedulingConfig {
}
