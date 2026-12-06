package ga.lephilo.smartstay.auth;

import java.time.Instant;
import java.util.UUID;

import ga.lephilo.smartstay.messaging.Channel;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "otp_challenge")
public class OtpChallenge {

	/** Wrong codes allowed before the challenge is burnt. */
	public static final int MAX_ATTEMPTS = 5;

	@Id
	@GeneratedValue
	private UUID id;
	@Column(nullable = false)
	private UUID userId;
	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private OtpPurpose purpose;
	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private Channel channel;
	@Column(nullable = false)
	private String codeHash;
	private int attempts;
	@Column(nullable = false)
	private Instant createdAt = Instant.now();
	@Column(nullable = false)
	private Instant expiresAt;
	private Instant consumedAt;

	protected OtpChallenge() {
	}

	OtpChallenge(UUID userId, OtpPurpose purpose, Channel channel, String codeHash) {
		this.userId = userId;
		this.purpose = purpose;
		this.channel = channel;
		this.codeHash = codeHash;
		this.expiresAt = createdAt.plus(purpose.ttl());
	}

	boolean isOpen(Instant now) {
		return consumedAt == null && now.isBefore(expiresAt) && attempts < MAX_ATTEMPTS;
	}

	void consume() {
		consumedAt = Instant.now();
	}

	int failedAttempt() {
		return ++attempts;
	}

	public UUID getId() { return id; }
	public UUID getUserId() { return userId; }
	public OtpPurpose getPurpose() { return purpose; }
	public Channel getChannel() { return channel; }
	String getCodeHash() { return codeHash; }
	public int getAttempts() { return attempts; }
	public Instant getCreatedAt() { return createdAt; }
	public Instant getExpiresAt() { return expiresAt; }
	public Instant getConsumedAt() { return consumedAt; }
}
