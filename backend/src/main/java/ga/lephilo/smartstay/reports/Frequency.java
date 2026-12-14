package ga.lephilo.smartstay.reports;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.time.temporal.TemporalAdjusters;

import ga.lephilo.smartstay.common.WireEnum;

/** How often a scheduled report is sent: every day, on Mondays or on the 1st of the month. */
public enum Frequency implements WireEnum {
	DAILY,
	WEEKLY,
	MONTHLY;

	/** The first send time strictly after {@code after} (hotel time). */
	public ZonedDateTime nextAfter(ZonedDateTime after, LocalTime at) {
		LocalDate d = switch (this) {
			case DAILY -> after.toLocalDate();
			case WEEKLY -> after.toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
			case MONTHLY -> after.toLocalDate().withDayOfMonth(1);
		};
		ZonedDateTime t = d.atTime(at).atZone(after.getZone());
		while (!t.isAfter(after)) {
			t = switch (this) {
				case DAILY -> t.plusDays(1);
				case WEEKLY -> t.plusWeeks(1);
				case MONTHLY -> t.plusMonths(1);
			};
		}
		return t;
	}

	/**
	 * The dates a run on {@code day} covers: the day before, the previous Monday–Sunday or the previous
	 * month. The arrivals report always covers the run's own day; the forecast the nights ahead.
	 */
	LocalDate[] period(ReportKind kind, LocalDate day) {
		if (kind == ReportKind.ARRIVALS) {
			return new LocalDate[] { day, day };
		}
		if (kind == ReportKind.FORECAST) { // looks ahead: the next week, 4 weeks or 90 nights
			int nights = switch (this) {
				case DAILY -> 7;
				case WEEKLY -> 28;
				case MONTHLY -> 90;
			};
			return new LocalDate[] { day, day.plusDays(nights - 1) };
		}
		return switch (this) {
			case DAILY -> new LocalDate[] { day.minusDays(1), day.minusDays(1) };
			case WEEKLY -> {
				LocalDate monday = day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).minusWeeks(1);
				yield new LocalDate[] { monday, monday.plusDays(6) };
			}
			case MONTHLY -> {
				LocalDate first = day.withDayOfMonth(1).minusMonths(1);
				yield new LocalDate[] { first, first.with(TemporalAdjusters.lastDayOfMonth()) };
			}
		};
	}

	@Override
	public String wire() {
		return name().toLowerCase();
	}
}
