package ga.lephilo.smartstay.common;

import java.math.BigDecimal;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code smartstay.hotel.*}: facts about the auberge used in guest messages.
 *
 * @param phone        the reception's number
 * @param directionsEn how to get there (pre-arrival message), English
 * @param directionsFr same, French
 * @param depositRate  share of the total asked as a deposit (the booking wizard's 30 %)
 */
@ConfigurationProperties("smartstay.hotel")
public record HotelProperties(
		@DefaultValue("+241 074 10 60 80") String phone,
		@DefaultValue("Ozouri, 37 km from Port-Gentil. Our shuttle leaves from CECADO Matanda.") String directionsEn,
		@DefaultValue("Ozouri, à 37 km de Port-Gentil. Notre navette part devant le CECADO Matanda.") String directionsFr,
		@DefaultValue("0.30") BigDecimal depositRate) {

	public long deposit(long total) {
		return depositRate.multiply(BigDecimal.valueOf(total)).setScale(0, java.math.RoundingMode.HALF_UP).longValue();
	}
}
