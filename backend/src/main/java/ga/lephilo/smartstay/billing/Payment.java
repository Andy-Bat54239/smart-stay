package ga.lephilo.smartstay.billing;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Money in or out of a folio (frontend {@code Payment}). Negative for a refund. Append-only: a mistake
 * is corrected with a refund, never by editing. {@code intentId} links a mobile-money payment to the
 * gateway request it came from (one payment per request).
 */
@Entity
@Table(name = "payment")
public class Payment {

	@Id
	@GeneratedValue
	private UUID id;
	@Column(nullable = false, updatable = false)
	private UUID reservationId;
	@Column(nullable = false, updatable = false)
	private Instant at;
	@Enumerated(EnumType.STRING)
	@Column(nullable = false, updatable = false)
	private PayMethod method;
	@Column(updatable = false)
	private long amount;
	@Column(nullable = false, unique = true, updatable = false)
	private String ref;
	@Enumerated(EnumType.STRING)
	@Column(nullable = false, updatable = false)
	private PaymentKind kind;
	@Column(updatable = false)
	private String payer;
	@Column(updatable = false)
	private String note;
	@Column(updatable = false, unique = true)
	private UUID intentId;
	@Column(updatable = false)
	private UUID recordedBy;

	protected Payment() {
	}

	public Payment(UUID reservationId, Instant at, PayMethod method, long amount, String ref, PaymentKind kind, String payer, String note,
			UUID intentId, UUID recordedBy) {
		this.reservationId = reservationId;
		this.at = at;
		this.method = method;
		this.amount = amount;
		this.ref = ref;
		this.kind = kind;
		this.payer = payer;
		this.note = note;
		this.intentId = intentId;
		this.recordedBy = recordedBy;
	}

	public UUID getId() { return id; }
	public UUID getReservationId() { return reservationId; }
	public Instant getAt() { return at; }
	public PayMethod getMethod() { return method; }
	public long getAmount() { return amount; }
	public String getRef() { return ref; }
	public PaymentKind getKind() { return kind; }
	public String getPayer() { return payer; }
	public String getNote() { return note; }
	public UUID getIntentId() { return intentId; }
}
