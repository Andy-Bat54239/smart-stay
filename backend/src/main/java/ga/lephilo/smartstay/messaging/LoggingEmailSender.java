package ga.lephilo.smartstay.messaging;

import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Email "provider" that only logs; used by the tests. */
@Component
@ConditionalOnProperty(name = "smartstay.messaging.email.provider", havingValue = "log")
public class LoggingEmailSender implements EmailSender {

	private static final Logger log = LoggerFactory.getLogger(LoggingEmailSender.class);

	@Override
	public String provider() {
		return "log";
	}

	@Override
	public String send(String to, EmailRenderer.Rendered email, List<Attachment> attachments) {
		log.info("Email to {} — {}: {}{}", to, email.subject(), email.text(),
				attachments.isEmpty() ? "" : " [attached: " + String.join(", ", attachments.stream().map(a -> a.fileName() + " (" + a.bytes().length + " bytes)").toList()) + "]");
		return "log-" + UUID.randomUUID();
	}
}
