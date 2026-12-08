package ga.lephilo.smartstay.common;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** "Today" at the auberge (Port-Gentil, Africa/Libreville), whatever the server's time zone. */
@Component
public class HotelClock {

	private final Clock clock;

	public HotelClock(@Value("${smartstay.timezone:Africa/Libreville}") String zone) {
		this.clock = Clock.system(ZoneId.of(zone));
	}

	public LocalDate today() {
		return LocalDate.now(clock);
	}

	public ZoneId zone() {
		return clock.getZone();
	}
}
