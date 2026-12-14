package ga.lephilo.smartstay.forecasting;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Forecast settings. The rules below are demo values to confirm with the client.
 *
 * @param scheduled   refresh at 02:00 hotel time, and catch up when today's forecast is missing (off in tests)
 * @param horizon     nights forecast ahead
 * @param elasticity  occupancy change per price change, for the what-if simulation (−0.9: +10 % price → −9 % occupancy)
 * @param riskAt      a room type still on sale and forecast at this occupancy (%) or more is an overbooking risk
 * @param riskDays    nights ahead checked for overbooking risk
 */
@ConfigurationProperties("smartstay.forecast")
public record ForecastProperties(@DefaultValue("true") boolean scheduled, @DefaultValue("90") int horizon, @DefaultValue("-0.9") double elasticity,
		@DefaultValue("95") int riskAt, @DefaultValue("30") int riskDays, @DefaultValue Pricing pricing, @DefaultValue Staffing staffing) {

	/**
	 * Price suggestions for the next {@code days} nights, from a room type's forecast occupancy (%):
	 * at least {@code raiseMoreAt} → +{@code raiseMore} %, at least {@code raiseAt} → +{@code raise} %,
	 * at most {@code lowerMoreAt} → −{@code lowerMore} %, at most {@code lowerAt} → −{@code lower} %.
	 */
	public record Pricing(@DefaultValue("14") int days, @DefaultValue("92") int raiseMoreAt, @DefaultValue("15") int raiseMore,
			@DefaultValue("82") int raiseAt, @DefaultValue("10") int raise, @DefaultValue("50") int lowerAt, @DefaultValue("10") int lower,
			@DefaultValue("40") int lowerMoreAt, @DefaultValue("15") int lowerMore) {

		public int change(double occupancy) {
			if (occupancy >= raiseMoreAt) {
				return raiseMore;
			}
			if (occupancy >= raiseAt) {
				return raise;
			}
			if (occupancy <= lowerMoreAt) {
				return -lowerMore;
			}
			if (occupancy <= lowerAt) {
				return -lower;
			}
			return 0;
		}
	}

	/**
	 * Staff for the next {@code days} days from the rooms expected: one housekeeper per
	 * {@code roomsPerHousekeeper} rooms (at least {@code minHousekeepers}), {@code frontDesk} at
	 * reception ({@code busyFrontDesk} above {@code busyAbove} rooms), one cook per {@code roomsPerCook}
	 * rooms (at least {@code minKitchen}).
	 */
	public record Staffing(@DefaultValue("7") int days, @DefaultValue("5") int roomsPerHousekeeper, @DefaultValue("2") int minHousekeepers,
			@DefaultValue("2") int frontDesk, @DefaultValue("3") int busyFrontDesk, @DefaultValue("9") int busyAbove,
			@DefaultValue("4") int roomsPerCook, @DefaultValue("2") int minKitchen) {
	}
}
