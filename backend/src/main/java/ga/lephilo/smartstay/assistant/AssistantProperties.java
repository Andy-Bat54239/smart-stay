package ga.lephilo.smartstay.assistant;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Limits of the assistant (demo values, to confirm with the client).
 *
 * @param maxMessage         longest message a person may send, in characters
 * @param visitorPerHour     messages a visitor (not signed in) may send per hour, per IP address
 * @param dailyTurns         AI replies per hotel day for the whole hotel; past that the assistant is offline
 * @param proposalTtl        how long a booking or cancellation proposal can be confirmed
 * @param toolTokenTtl       how long the token the Python service uses for one turn's tools lasts
 * @param history            stored messages sent back to Claude with each turn
 * @param turnTimeout        longest an AI reply may take
 * @param visitorRetention   visitor conversations are deleted after this long without activity
 * @param retention          other conversations are deleted after this long without activity
 */
@ConfigurationProperties("smartstay.assistant")
public record AssistantProperties(
		@DefaultValue("1000") int maxMessage,
		@DefaultValue("20") int visitorPerHour,
		@DefaultValue("500") int dailyTurns,
		@DefaultValue("30m") Duration proposalTtl,
		@DefaultValue("5m") Duration toolTokenTtl,
		@DefaultValue("40") int history,
		@DefaultValue("90s") Duration turnTimeout,
		@DefaultValue("30d") Duration visitorRetention,
		@DefaultValue("180d") Duration retention) {
}
