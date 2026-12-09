package ga.lephilo.smartstay.forecasting;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Refreshes the forecast at 02:00 hotel time, and catches up every 10 minutes when there is none from
 * today (after start-up, or while the Python service was down: retried every 30 minutes).
 * Off in tests ({@code smartstay.forecast.scheduled=false}).
 */
@Component
@ConditionalOnProperty(name = "smartstay.forecast.scheduled", havingValue = "true", matchIfMissing = true)
public class ForecastSchedule {

	private final ForecastService forecast;

	public ForecastSchedule(ForecastService forecast) {
		this.forecast = forecast;
	}

	@Scheduled(cron = "0 0 2 * * *", zone = "${smartstay.timezone:Africa/Libreville}")
	public void nightly() {
		forecast.refresh(Trigger.NIGHTLY);
	}

	@Scheduled(fixedDelay = 600_000, initialDelay = 15_000)
	public void catchUp() {
		forecast.ensureFresh();
	}
}
