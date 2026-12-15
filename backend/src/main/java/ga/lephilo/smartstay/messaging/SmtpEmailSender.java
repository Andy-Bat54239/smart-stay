package ga.lephilo.smartstay.messaging;

import java.util.List;
import java.util.UUID;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mail.MailPreparationException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;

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
	public String send(String to, EmailRenderer.Rendered email, List<Attachment> attachments) {
		MimeMessage mime = mail.createMimeMessage();
		try {
			MimeMessageHelper helper = new MimeMessageHelper(mime, true, "UTF-8");
			helper.setFrom(props.from());
			helper.setTo(to);
			helper.setSubject(email.subject());
			helper.setText(email.text(), email.html());
			helper.addInline("logo", new ClassPathResource("email/logo.png"), "image/png");
			for (Attachment a : attachments) {
				helper.addAttachment(a.fileName(), new ByteArrayResource(a.bytes()), a.mediaType());
			}
		}
		catch (MessagingException ex) {
			throw new MailPreparationException(ex);
		}
		mail.send(mime);
		return "smtp-" + UUID.randomUUID();
	}
}
