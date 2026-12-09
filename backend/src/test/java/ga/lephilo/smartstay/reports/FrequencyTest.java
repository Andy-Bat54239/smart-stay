package ga.lephilo.smartstay.reports;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;

import org.junit.jupiter.api.Test;

class FrequencyTest {

	private static final ZoneId HOTEL = ZoneId.of("Africa/Libreville");
	private static final LocalTime EIGHT = LocalTime.of(8, 0);

	private static ZonedDateTime at(String date, int h, int m) {
		return LocalDate.parse(date).atTime(h, m).atZone(HOTEL);
	}

	@Test
	void nextRunIsStrictlyAfterNow() {
		// Wednesday 9 Dec 2026
		assertThat(Frequency.DAILY.nextAfter(at("2026-12-09", 7, 59), EIGHT)).isEqualTo(at("2026-12-09", 8, 0));
		assertThat(Frequency.DAILY.nextAfter(at("2026-12-09", 8, 0), EIGHT)).isEqualTo(at("2026-12-10", 8, 0));
		assertThat(Frequency.WEEKLY.nextAfter(at("2026-12-09", 9, 0), EIGHT)).isEqualTo(at("2026-12-14", 8, 0));
		assertThat(Frequency.WEEKLY.nextAfter(at("2026-12-14", 7, 0), EIGHT)).isEqualTo(at("2026-12-14", 8, 0));
		assertThat(Frequency.MONTHLY.nextAfter(at("2026-12-09", 9, 0), EIGHT)).isEqualTo(at("2027-01-01", 8, 0));
		assertThat(Frequency.MONTHLY.nextAfter(at("2026-12-01", 7, 0), EIGHT)).isEqualTo(at("2026-12-01", 8, 0));
	}

	@Test
	void eachRunCoversTheLastFullPeriod() {
		LocalDate monday = LocalDate.parse("2026-12-14");
		assertThat(Frequency.DAILY.period(ReportKind.REVENUE, monday)).containsExactly(LocalDate.parse("2026-12-13"), LocalDate.parse("2026-12-13"));
		assertThat(Frequency.WEEKLY.period(ReportKind.PERFORMANCE, monday))
			.containsExactly(LocalDate.parse("2026-12-07"), LocalDate.parse("2026-12-13"));
		assertThat(Frequency.MONTHLY.period(ReportKind.REVENUE, LocalDate.parse("2027-01-01")))
			.containsExactly(LocalDate.parse("2026-12-01"), LocalDate.parse("2026-12-31"));
		// The arrivals list is about the day it is sent.
		assertThat(Frequency.WEEKLY.period(ReportKind.ARRIVALS, monday)).containsExactly(monday, monday);
	}
}
