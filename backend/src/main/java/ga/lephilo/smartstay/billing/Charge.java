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

/** An extra line on a folio (frontend {@code Charge}). Amount before tax; negative for a discount. Append-only. */
@Entity
@Table(name = "charge")
public class Charge {

	@Id
	@GeneratedValue
	private UUID id;
	@Column(nullable = false, updatable = false)
	private UUID reservationId;
	@Column(nullable = false, updatable = false)
	private Instant at;
	@Column(nullable = false, updatable = false)
	private String en;
	@Column(nullable = false, updatable = false)
	private String fr;
	@Column(updatable = false)
	private long amount;
	@Enumerated(EnumType.STRING)
	@Column(nullable = false, updatable = false)
	private ChargeKind kind;
	@Column(updatable = false)
	private String promoCode;
	@Column(updatable = false)
	private UUID createdBy;

	protected Charge() {
	}

	public Charge(UUID reservationId, Instant at, String en, String fr, long amount, ChargeKind kind, String promoCode, UUID createdBy) {
		this.reservationId = reservationId;
		this.at = at;
		this.en = en;
		this.fr = fr;
		this.amount = amount;
		this.kind = kind;
		this.promoCode = promoCode;
		this.createdBy = createdBy;
	}

	public UUID getId() { return id; }
	public UUID getReservationId() { return reservationId; }
	public Instant getAt() { return at; }
	public String getEn() { return en; }
	public String getFr() { return fr; }
	public long getAmount() { return amount; }
	public ChargeKind getKind() { return kind; }
	public String getPromoCode() { return promoCode; }
}
