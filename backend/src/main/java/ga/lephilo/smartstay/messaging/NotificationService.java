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

/** Renders a {@link Template} in the recipient's language, emails it and records it. */
@Service
public class NotificationService {

	private static final Logger log = LoggerFactory.getLogger(NotificationService.class);

	private final EmailSender email;
	private final EmailRenderer renderer;
	private final OutboundMessageRepository messages;
	private final MessagingProperties props;

	public NotificationService(EmailSender email, EmailRenderer renderer, OutboundMessageRepository messages, MessagingProperties props) {
		this.email = email;
		this.renderer = renderer;
		this.messages = messages;
		this.props = props;
	}

	/** The provider behind the emails ("log" = written to the application log, nothing leaves the server). */
	public String provider() {
		return email.provider();
	}

	/**
	 * Sends now. The record is written in its own transaction so a failed send is still logged
	 * when the caller's transaction rolls back.
	 */
	@Transactional(propagation = Propagation.REQUIRES_NEW, noRollbackFor = ApiException.class)
	public OutboundMessage send(String recipient, Lang lang, Template template, Map<String, String> vars) {
		return deliver(recipient, lang, template, vars, null, List.of());
	}

	/** Same, for an email to a guest: it then shows in that guest's communication history. */
	@Transactional(propagation = Propagation.REQUIRES_NEW, noRollbackFor = ApiException.class)
	public OutboundMessage send(String recipient, Lang lang, Template template, Map<String, String> vars, UUID guestId) {
		return deliver(recipient, lang, template, vars, guestId, List.of());
	}

	/** Same, with files attached (an invoice to a guest, or a scheduled report: {@code guestId} null). */
	@Transactional(propagation = Propagation.REQUIRES_NEW, noRollbackFor = ApiException.class)
	public OutboundMessage send(String recipient, Lang lang, Template template, Map<String, String> vars, UUID guestId,
			List<EmailSender.Attachment> files) {
		return deliver(recipient, lang, template, vars, guestId, files);
	}

	private OutboundMessage deliver(String recipient, Lang lang, Template template, Map<String, String> vars, UUID guestId,
			List<EmailSender.Attachment> files) {
		EmailRenderer.Rendered mail = renderer.render(template, lang, vars);
		OutboundMessage msg = new OutboundMessage(recipient, template, lang, props.storeBody() ? mail.text() : null, provider(), guestId);
		try {
			msg.sent(email.send(recipient, mail, files));
			return messages.save(msg);
		}
		catch (RuntimeException ex) {
			log.warn("Could not email {} to {}", template, recipient, ex);
			msg.failed(ex.getMessage());
			messages.save(msg);
			throw new ApiException(HttpStatus.BAD_GATEWAY, "message-failed", "The email could not be sent. Try again.");
		}
	}
}
