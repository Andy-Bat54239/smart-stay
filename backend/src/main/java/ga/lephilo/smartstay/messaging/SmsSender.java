package ga.lephilo.smartstay.messaging;

/**
 * Sends an SMS. Implementations: {@link LoggingSmsSender} (development); a real provider plugs in
 * by adding a bean selected with {@code smartstay.messaging.sms.provider}.
 */
public interface SmsSender {

	/** Provider name stored with each message. */
	String provider();

	/** Sends the text and returns the provider's message id. */
	String send(String phone, String text);
}
