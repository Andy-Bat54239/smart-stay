package ga.lephilo.smartstay.messaging;

import java.time.Instant;
import java.util.UUID;

import ga.lephilo.smartstay.auth.Lang;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "outbound_message")
public class OutboundMessage {

	public enum Status { SENT, FAILED }

	@Id
	@GeneratedValue
	private UUID id;
	@Column(nullable = false)
	private Instant at = Instant.now();
	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private Channel channel;
	@Column(nullable = false)
	private String recipient;
	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private Template template;
	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private Lang lang;
	private String body;
	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private Status status;
	@Column(nullable = false)
	private String provider;
	private String providerRef;
	private String error;
	private UUID guestId;

	protected OutboundMessage() {
	}

	OutboundMessage(Channel channel, String recipient, Template template, Lang lang, String body, String provider, UUID guestId) {
		this.guestId = guestId;
		this.channel = channel;
		this.recipient = recipient;
		this.template = template;
		this.lang = lang;
		this.body = body;
		this.provider = provider;
	}

	void sent(String providerRef) {
		this.status = Status.SENT;
		this.providerRef = providerRef;
	}

	void failed(String error) {
		this.status = Status.FAILED;
		this.error = error;
	}

	public UUID getId() { return id; }
	public Instant getAt() { return at; }
	public Channel getChannel() { return channel; }
	public String getRecipient() { return recipient; }
	public Template getTemplate() { return template; }
	public Lang getLang() { return lang; }
	public String getBody() { return body; }
	public Status getStatus() { return status; }
	public String getProvider() { return provider; }
	public String getProviderRef() { return providerRef; }
	public String getError() { return error; }
	public UUID getGuestId() { return guestId; }
}
