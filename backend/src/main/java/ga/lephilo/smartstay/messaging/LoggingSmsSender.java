package ga.lephilo.smartstay.messaging;

import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Development SMS "provider": writes the SMS to the log instead of sending it. */
@Component
@ConditionalOnProperty(name = "smartstay.messaging.sms.provider", havingValue = "log", matchIfMissing = true)
public class LoggingSmsSender implements SmsSender {

	private static final Logger log = LoggerFactory.getLogger(LoggingSmsSender.class);

	@Override
	public String provider() {
		return "log";
	}

	@Override
	public String send(String phone, String text) {
		log.info("SMS to {}: {}", phone, text);
		return "log-" + UUID.randomUUID();
	}
}
