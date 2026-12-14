package ga.lephilo.smartstay.messaging;

import java.util.UUID;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

/**
 * Development SMS "provider": delivers each SMS as an email to the local SMTP catcher (Mailpit,
 * http://localhost:8025), so sign-in codes are read there. Nothing reaches a phone.
 */
@Component
@ConditionalOnProperty(name = "smartstay.messaging.sms.provider", havingValue = "mailpit")
public class MailpitSmsSender implements SmsSender {

	private final JavaMailSender mail;
	private final MessagingProperties props;

	public MailpitSmsSender(JavaMailSender mail, MessagingProperties props) {
		this.mail = mail;
		this.props = props;
	}

	@Override
	public String provider() {
		return "mailpit";
	}

	@Override
	public String send(String phone, String text) {
		SimpleMailMessage msg = new SimpleMailMessage();
		msg.setFrom(props.from());
		msg.setTo(address(phone));
		msg.setSubject("SMS to " + phone);
		msg.setText(text);
		mail.send(msg);
		return "mailpit-" + UUID.randomUUID();
	}

	/** A catch-all address made from the phone's digits, e.g. +241 77 12 34 56 → sms-24177123456@sms.localhost. */
	static String address(String phone) {
		return "sms-" + phone.replaceAll("\\D", "") + "@sms.localhost";
	}
}
