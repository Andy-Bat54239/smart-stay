package ga.lephilo.smartstay.messaging;

import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import ga.lephilo.smartstay.auth.Lang;
import ga.lephilo.smartstay.common.ApiException;

/** Renders a {@link Template} in the recipient's language, sends it and records it. */
@Service
public class NotificationService {

	private static final Logger log = LoggerFactory.getLogger(NotificationService.class);

	private final SmsSender sms;
	private final EmailSender email;
	private final OutboundMessageRepository messages;
	private final MessagingProperties props;

	public NotificationService(SmsSender sms, EmailSender email, OutboundMessageRepository messages, MessagingProperties props) {
		this.sms = sms;
		this.email = email;
		this.messages = messages;
		this.props = props;
	}

	/**
	 * Sends now. The record is written in its own transaction so a failed send is still logged
	 * when the caller's transaction rolls back.
	 */
	@Transactional(propagation = Propagation.REQUIRES_NEW, noRollbackFor = ApiException.class)
	public OutboundMessage send(Channel channel, String recipient, Lang lang, Template template, Map<String, String> vars) {
		String body = render(template.body(lang), vars);
		String provider = channel == Channel.SMS ? sms.provider() : email.provider();
		OutboundMessage msg = new OutboundMessage(channel, recipient, template, lang, props.storeBody() ? body : null, provider);
		try {
			String ref = channel == Channel.SMS ? sms.send(recipient, body) : email.send(recipient, render(template.subject(lang), vars), body);
			msg.sent(ref);
			return messages.save(msg);
		}
		catch (RuntimeException ex) {
			log.warn("Could not send {} {} to {}", channel, template, recipient, ex);
			msg.failed(ex.getMessage());
			messages.save(msg);
			throw new ApiException(HttpStatus.BAD_GATEWAY, "message-failed", "The " + channel.wire() + " could not be sent. Try again.");
		}
	}

	static String render(String text, Map<String, String> vars) {
		String out = text;
		for (Map.Entry<String, String> e : vars.entrySet()) {
			out = out.replace("{" + e.getKey() + "}", e.getValue());
		}
		return out;
	}
}
