package ga.lephilo.smartstay.messaging;

import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Development WhatsApp "provider": writes the message to the log instead of sending it. */
@Component
@ConditionalOnProperty(name = "smartstay.messaging.whatsapp.provider", havingValue = "log", matchIfMissing = true)
public class LoggingWhatsappSender implements WhatsappSender {

	private static final Logger log = LoggerFactory.getLogger(LoggingWhatsappSender.class);

	@Override
	public String provider() {
		return "log";
	}

	@Override
	public String send(String phone, String text) {
		log.info("WhatsApp to {}: {}", phone, text);
		return "log-" + UUID.randomUUID();
	}
}
