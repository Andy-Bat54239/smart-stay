package ga.lephilo.smartstay.broadcasts;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "broadcast")
public class Broadcast {

	@Id
	@GeneratedValue
	private UUID id;
	private Instant createdAt = Instant.now();
	private String title;
	private String body;
	@Enumerated(EnumType.STRING)
	private BroadcastKind kind;
	@Enumerated(EnumType.STRING)
	private Audience audience;
	/** Channel names, in the order they are tried; empty for staff. */
	@JdbcTypeCode(SqlTypes.ARRAY)
	@Column(nullable = false)
	private List<String> channels = new ArrayList<>();
	private Instant scheduledAt;
	@Enumerated(EnumType.STRING)
	private BroadcastStatus status = BroadcastStatus.SCHEDULED;
	private Instant sentAt;
	private int recipients;
	private int delivered;
	private int failed;
	private UUID byId;
	private String byName;

	protected Broadcast() {
	}

	public Broadcast(String title, String body, BroadcastKind kind, Audience audience, List<String> channels, Instant scheduledAt, UUID byId,
			String byName) {
		this.title = title;
		this.body = body;
		this.kind = kind;
		this.audience = audience;
		this.channels = new ArrayList<>(channels);
		this.scheduledAt = scheduledAt;
		this.byId = byId;
		this.byName = byName;
	}

	public UUID getId() { return id; }
	public Instant getCreatedAt() { return createdAt; }
	public String getTitle() { return title; }
	public String getBody() { return body; }
	public BroadcastKind getKind() { return kind; }
	public Audience getAudience() { return audience; }
	public List<String> getChannels() { return channels; }
	public Instant getScheduledAt() { return scheduledAt; }
	public BroadcastStatus getStatus() { return status; }
	public void setStatus(BroadcastStatus status) { this.status = status; }
	public Instant getSentAt() { return sentAt; }
	public int getRecipients() { return recipients; }
	public int getDelivered() { return delivered; }
	public int getFailed() { return failed; }
	public String getByName() { return byName; }

	/** Sending now: {@code recipients} is how many are expected until it is sent. */
	public void sending(int recipients) {
		this.status = BroadcastStatus.SENDING;
		this.recipients = recipients;
	}

	public void sent(int recipients, int delivered, int failed) {
		this.status = BroadcastStatus.SENT;
		this.sentAt = Instant.now();
		this.recipients = recipients;
		this.delivered = delivered;
		this.failed = failed;
	}
}
