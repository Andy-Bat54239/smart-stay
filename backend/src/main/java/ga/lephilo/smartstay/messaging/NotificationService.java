package ga.lephilo.smartstay.messaging;

import java.util.List;
import java.util.Map;
import java.util.UUID;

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
	private final WhatsappSender whatsapp;
	private final OutboundMessageRepository messages;
	private final MessagingProperties props;

	public NotificationService(SmsSender sms, EmailSender email, WhatsappSender whatsapp, OutboundMessageRepository messages,
			MessagingProperties props) {
		this.sms = sms;
		this.email = email;
		this.whatsapp = whatsapp;
		this.messages = messages;
		this.props = props;
	}

	/** The provider behind each channel ("log" = written to the application log, nothing leaves the server). */
	public String provider(Channel channel) {
		return switch (channel) {
			case SMS -> sms.provider();
			case EMAIL -> email.provider();
			case WHATSAPP -> whatsapp.provider();
		};
	}

	/**
	 * Sends now. The record is written in its own transaction so a failed send is still logged
	 * when the caller's transaction rolls back.
	 */
	@Transactional(propagation = Propagation.REQUIRES_NEW, noRollbackFor = ApiException.class)
	public OutboundMessage send(Channel channel, String recipient, Lang lang, Template template, Map<String, String> vars) {
		return send(channel, recipient, lang, template, vars, null);
	}

	/** Same, for a message to a guest: it then shows in that guest's communication history. */
	@Transactional(propagation = Propagation.REQUIRES_NEW, noRollbackFor = ApiException.class)
	public OutboundMessage send(Channel channel, String recipient, Lang lang, Template template, Map<String, String> vars, UUID guestId) {
		return send(channel, recipient, lang, template, vars, guestId, List.of());
	}

	/** An email with files attached (scheduled reports). */
	@Transactional(propagation = Propagation.REQUIRES_NEW, noRollbackFor = ApiException.class)
	public OutboundMessage email(String recipient, Lang lang, Template template, Map<String, String> vars, List<EmailSender.Attachment> files) {
		return send(Channel.EMAIL, recipient, lang, template, vars, null, files);
	}

	/** An email with files attached to a guest (an invoice): it shows in that guest's communication history. */
	@Transactional(propagation = Propagation.REQUIRES_NEW, noRollbackFor = ApiException.class)
	public OutboundMessage email(String recipient, Lang lang, Template template, Map<String, String> vars, UUID guestId,
			List<EmailSender.Attachment> files) {
		return send(Channel.EMAIL, recipient, lang, template, vars, guestId, files);
	}

	private OutboundMessage send(Channel channel, String recipient, Lang lang, Template template, Map<String, String> vars, UUID guestId,
			List<EmailSender.Attachment> files) {
		String body = render(template.body(lang), vars);
		OutboundMessage msg = new OutboundMessage(channel, recipient, template, lang, props.storeBody() ? body : null, provider(channel), guestId);
		try {
			String ref = switch (channel) {
				case SMS -> sms.send(recipient, body);
				case EMAIL -> email.send(recipient, render(template.subject(lang), vars), body, files);
				case WHATSAPP -> whatsapp.send(recipient, body);
			};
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
