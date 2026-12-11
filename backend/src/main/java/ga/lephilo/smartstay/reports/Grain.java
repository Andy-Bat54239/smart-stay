package ga.lephilo.smartstay.reports;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;

import ga.lephilo.smartstay.common.WireEnum;

/** Buckets of the revenue series; weeks start on Monday. */
public enum Grain implements WireEnum {
	DAY, WEEK, MONTH, YEAR;

	LocalDate start(LocalDate d) {
		return switch (this) {
			case DAY -> d;
			case WEEK -> d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
			case MONTH -> d.withDayOfMonth(1);
			case YEAR -> d.withDayOfYear(1);
		};
	}

	LocalDate next(LocalDate start) {
		return switch (this) {
			case DAY -> start.plusDays(1);
			case WEEK -> start.plusWeeks(1);
			case MONTH -> start.plusMonths(1);
			case YEAR -> start.plusYears(1);
		};
	}

	@Override
	public String wire() {
		return name().toLowerCase();
	}
}
