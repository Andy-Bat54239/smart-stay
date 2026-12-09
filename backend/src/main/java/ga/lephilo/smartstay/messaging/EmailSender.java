package ga.lephilo.smartstay.messaging;

import java.util.List;

/**
 * Sends a plain-text email, with files attached if any. {@link SmtpEmailSender} works with any SMTP
 * service (Mailpit locally); {@link LoggingEmailSender} only logs (tests).
 */
public interface EmailSender {

	/** A file sent with the email (a scheduled report). */
	record Attachment(String fileName, String mediaType, byte[] bytes) {
	}

	String provider();

	String send(String to, String subject, String text, List<Attachment> attachments);

	default String send(String to, String subject, String text) {
		return send(to, subject, text, List.of());
	}
}
