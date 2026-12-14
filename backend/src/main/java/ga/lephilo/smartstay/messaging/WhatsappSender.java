package ga.lephilo.smartstay.messaging;

/**
 * Sends a WhatsApp message. Implementations: {@link LoggingWhatsappSender} (development); a real
 * provider (WhatsApp Business API or an aggregator) plugs in with {@code smartstay.messaging.whatsapp.provider}.
 */
public interface WhatsappSender {

	/** Provider name stored with each message. */
	String provider();

	/** Sends the text and returns the provider's message id. */
	String send(String phone, String text);
}
