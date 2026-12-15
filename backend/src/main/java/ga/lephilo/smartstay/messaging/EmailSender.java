package ga.lephilo.smartstay.messaging;

import java.util.List;

/**
 * Sends an email as HTML with its plain-text version, and files attached if any. {@link SmtpEmailSender} works with any SMTP
 * service (Mailpit locally); {@link LoggingEmailSender} only logs (tests).
 */
public interface EmailSender {

	/** A file sent with the email (a scheduled report). */
	record Attachment(String fileName, String mediaType, byte[] bytes) {
	}

	String provider();

	String send(String to, EmailRenderer.Rendered email, List<Attachment> attachments);
}
