package ga.lephilo.smartstay.messaging;

/**
 * Sends a plain-text email. {@link SmtpEmailSender} works with any SMTP service (Mailpit locally);
 * {@link LoggingEmailSender} only logs (tests).
 */
public interface EmailSender {

	String provider();

	String send(String to, String subject, String text);
}
