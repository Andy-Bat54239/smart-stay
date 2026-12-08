package ga.lephilo.smartstay.payments;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code smartstay.payments.*}
 *
 * @param mobileMoney which gateway handles Airtel/Moov requests, and how long a guest has to enter their PIN
 * @param sandbox     the development gateway's behaviour
 */
@ConfigurationProperties("smartstay.payments")
public record PaymentsProperties(@DefaultValue MobileMoney mobileMoney, @DefaultValue Sandbox sandbox) {

	/**
	 * @param provider  gateway name ({@code sandbox} until a real provider is chosen)
	 * @param intentTtl a request with no answer after this long is marked expired
	 * @param sweep     check pending requests in the background (off in tests)
	 */
	public record MobileMoney(@DefaultValue("sandbox") String provider, @DefaultValue("2m") Duration intentTtl,
			@DefaultValue("true") boolean sweep) {
	}

	/**
	 * @param approveAfter how long the simulated guest takes to answer the PIN prompt
	 * @param secret       HMAC key for signed sandbox callbacks
	 */
	public record Sandbox(@DefaultValue("4s") Duration approveAfter, @DefaultValue("dev-sandbox-secret") String secret) {
	}
}
