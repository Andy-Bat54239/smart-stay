package ga.lephilo.smartstay.forecasting;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;

/**
 * Stands in for the Python service in tests: occupancy and rooms booked per night and room type come
 * from functions a test sets (50 % and none by default), events add their points, and it can be "down".
 */
public class StubForecastClient implements ForecastClient {

	public volatile boolean down;
	public volatile Request last;
	public final AtomicInteger calls = new AtomicInteger();
	public volatile BiFunction<LocalDate, String, Double> occupancy = (d, t) -> 50.0;
	public volatile BiFunction<LocalDate, String, Integer> onBooks = (d, t) -> 0;

	public void reset() {
		down = false;
		occupancy = (d, t) -> 50.0;
		onBooks = (d, t) -> 0;
	}

	@Override
	public Response forecast(Request request) {
		calls.incrementAndGet();
		last = request;
		if (down) {
			throw new Unavailable("Stub forecast service is down", null);
		}
		List<Day> days = new ArrayList<>();
		for (int i = 0; i < request.horizon(); i++) {
			LocalDate date = request.today().plusDays(i);
			double points = request.events().stream().filter(e -> !date.isBefore(e.start()) && !date.isAfter(e.end())).mapToDouble(Event::points).sum();
			Map<String, Cell> types = new LinkedHashMap<>();
			double expected = 0;
			int booked = 0;
			int capacity = 0;
			for (var room : request.rooms().entrySet()) {
				int cap = room.getValue();
				int b = onBooks.apply(date, room.getKey());
				double e = Math.max(b, Math.min(Math.max(cap, b), cap * (occupancy.apply(date, room.getKey()) + points) / 100));
				types.put(room.getKey(), new Cell(e, 100 * e / cap, Math.max(b, e - 0.2 * cap), Math.min(Math.max(cap, b), e + 0.2 * cap), b, cap));
				expected += e;
				booked += b;
				capacity += cap;
			}
			Cell total = new Cell(expected, 100 * expected / capacity, Math.max(booked, expected - 1), Math.min(capacity, expected + 1), booked, capacity);
			days.add(new Day(date, i, null, points, total, types));
		}
		LocalDate today = request.today();
		return new Response("seasonality+pickup", 120, request.stays().size(), days, List.of(),
				new Backtest(12.5, 87.5, List.of(new Week(today.minusDays(7), today.minusDays(1), 12.5)), List.of(new Recent(today.minusDays(1), 48.0, 50.0))),
				new Factors(List.of(1.0, 1.0, 1.0, 1.0, 1.2, 1.2, 1.0), List.of(1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0), 8.0));
	}
}
