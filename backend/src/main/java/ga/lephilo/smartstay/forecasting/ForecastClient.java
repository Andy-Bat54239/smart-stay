package ga.lephilo.smartstay.forecasting;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * The Python forecasting service ({@code ai/} in the repository, {@code POST /forecast}). It only
 * computes: Spring sends it the history and stores what comes back. Field names match its JSON.
 */
public interface ForecastClient {

	Response forecast(Request request);

	/** Room types and stays by their frontend names ("Duo", "checked-out"); dates are hotel dates. */
	record Request(LocalDate today, int horizon, Map<String, Integer> rooms, List<Stay> stays, List<Event> events) {
	}

	record Stay(String type, LocalDate checkIn, LocalDate checkOut, LocalDate created, String status) {
	}

	record Event(LocalDate start, LocalDate end, double points) {
	}

	record Response(String method, Integer historyDays, Integer stays, List<Day> days, List<Holiday> holidays, Backtest backtest, Factors factors) {
	}

	/** One night: the hotel and each room type, the holiday that night, the events' points included. */
	record Day(LocalDate date, Integer lead, Holiday holiday, Double eventPoints, Cell total, Map<String, Cell> types) {
	}

	/** Rooms expected, the 80 % band, rooms already booked and capacity. */
	record Cell(Double expected, Double occupancy, Double low, Double high, Integer onBooks, Integer capacity) {
	}

	record Holiday(LocalDate date, String en, String fr) {
	}

	/** Weekly error of the forecast made 7 days ahead (MAPE, %), and the last 14 nights predicted against actual (occupancy %). */
	record Backtest(Double mape, Double accuracy, List<Week> weeks, List<Recent> recent) {
	}

	record Week(LocalDate start, LocalDate end, Double mape) {
	}

	record Recent(LocalDate date, Double predicted, Double actual) {
	}

	/** What the model learnt: weekday (Monday first) and month factors, and the points a holiday adds. */
	record Factors(List<Double> weekday, List<Double> month, Double holidayPoints) {
	}

	/** The service could not be reached or answered with an error. */
	class Unavailable extends RuntimeException {

		public Unavailable(String message, Throwable cause) {
			super(message, cause);
		}
	}
}
