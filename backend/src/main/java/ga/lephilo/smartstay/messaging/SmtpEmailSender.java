package ga.lephilo.smartstay.messaging;

import java.util.List;
import java.util.UUID;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.mail.MailPreparationException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

/** Sends email over SMTP (spring.mail.*). Locally that is Mailpit; in production any SMTP provider. */
@Component
@ConditionalOnProperty(name = "smartstay.messaging.email.provider", havingValue = "smtp", matchIfMissing = true)
public class SmtpEmailSender implements EmailSender {

	private final JavaMailSender mail;
	private final MessagingProperties props;

	public SmtpEmailSender(JavaMailSender mail, MessagingProperties props) {
		this.mail = mail;
		this.props = props;
	}

	@Override
	public String provider() {
		return "smtp";
	}

	@Override
	public String send(String to, String subject, String text, List<Attachment> attachments) {
		if (!attachments.isEmpty()) {
			var mime = mail.createMimeMessage();
			try {
				MimeMessageHelper helper = new MimeMessageHelper(mime, true, "UTF-8");
				helper.setFrom(props.from());
				helper.setTo(to);
				helper.setSubject(subject);
				helper.setText(text);
				for (Attachment a : attachments) {
					helper.addAttachment(a.fileName(), new ByteArrayResource(a.bytes()), a.mediaType());
				}
			}
			catch (jakarta.mail.MessagingException ex) {
				throw new MailPreparationException(ex);
			}
			mail.send(mime);
			return "smtp-" + UUID.randomUUID();
		}
		SimpleMailMessage msg = new SimpleMailMessage();
		msg.setFrom(props.from());
		msg.setTo(to);
		msg.setSubject(subject);
		msg.setText(text);
		mail.send(msg);
		return "smtp-" + UUID.randomUUID();
	}
}
