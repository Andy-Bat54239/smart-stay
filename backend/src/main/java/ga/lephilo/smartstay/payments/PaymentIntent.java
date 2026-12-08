package ga.lephilo.smartstay.payments;

import java.time.Instant;
import java.util.UUID;

import ga.lephilo.smartstay.billing.PayMethod;
import ga.lephilo.smartstay.billing.PaymentKind;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** One mobile-money push request sent through a {@link MobileMoneyGateway}. */
@Entity
@Table(name = "payment_intent")
public class PaymentIntent {

	@Id
	@GeneratedValue
	private UUID id;
	@Column(nullable = false, updatable = false)
	private UUID reservationId;
	@Enumerated(EnumType.STRING)
	@Column(nullable = false, updatable = false)
	private PayMethod method;
	@Column(nullable = false, updatable = false)
	private String provider;
	private String providerRef;
	@Column(nullable = false, updatable = false)
	private String phone;
	@Column(updatable = false)
	private long amount;
	@Enumerated(EnumType.STRING)
	@Column(nullable = false, updatable = false)
	private PaymentKind kind;
	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private IntentStatus status = IntentStatus.PENDING;
	private String failureReason;
	@Column(nullable = false, updatable = false)
	private String idempotencyKey;
	@Column(updatable = false)
	private UUID createdBy;
	@Column(nullable = false, updatable = false)
	private Instant createdAt = Instant.now();
	@Column(nullable = false, updatable = false)
	private Instant expiresAt;
	private Instant settledAt;

	protected PaymentIntent() {
	}

	public PaymentIntent(UUID reservationId, PayMethod method, String provider, String phone, long amount, PaymentKind kind,
			String idempotencyKey, UUID createdBy, Instant expiresAt) {
		this.reservationId = reservationId;
		this.method = method;
		this.provider = provider;
		this.phone = phone;
		this.amount = amount;
		this.kind = kind;
		this.idempotencyKey = idempotencyKey;
		this.createdBy = createdBy;
		this.expiresAt = expiresAt;
	}

	public boolean isPending() {
		return status == IntentStatus.PENDING;
	}

	public void succeed(Instant at) {
		status = IntentStatus.SUCCEEDED;
		settledAt = at;
	}

	public void fail(String reason, Instant at) {
		status = IntentStatus.FAILED;
		failureReason = reason;
		settledAt = at;
	}

	public void expire(Instant at) {
		status = IntentStatus.EXPIRED;
		failureReason = "no-answer";
		settledAt = at;
	}

	public UUID getId() { return id; }
	public UUID getReservationId() { return reservationId; }
	public PayMethod getMethod() { return method; }
	public String getProvider() { return provider; }
	public String getProviderRef() { return providerRef; }
	public void setProviderRef(String providerRef) { this.providerRef = providerRef; }
	public String getPhone() { return phone; }
	public long getAmount() { return amount; }
	public PaymentKind getKind() { return kind; }
	public IntentStatus getStatus() { return status; }
	public String getFailureReason() { return failureReason; }
	public String getIdempotencyKey() { return idempotencyKey; }
	public UUID getCreatedBy() { return createdBy; }
	public Instant getCreatedAt() { return createdAt; }
	public Instant getExpiresAt() { return expiresAt; }
	public Instant getSettledAt() { return settledAt; }
}
