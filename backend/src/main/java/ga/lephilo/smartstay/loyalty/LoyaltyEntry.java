package ga.lephilo.smartstay.loyalty;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "loyalty_entry")
public class LoyaltyEntry {

	@Id
	@GeneratedValue
	private UUID id;
	@Column(nullable = false)
	private UUID guestId;
	private int points;
	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private LoyaltyKind kind;
	private UUID reservationId;
	private String note;
	private String byName;
	@Column(nullable = false)
	private Instant at = Instant.now();

	protected LoyaltyEntry() {
	}

	public LoyaltyEntry(UUID guestId, int points, LoyaltyKind kind, UUID reservationId, String note, String byName) {
		this.guestId = guestId;
		this.points = points;
		this.kind = kind;
		this.reservationId = reservationId;
		this.note = note;
		this.byName = byName;
	}

	public UUID getId() { return id; }
	public UUID getGuestId() { return guestId; }
	public int getPoints() { return points; }
	public LoyaltyKind getKind() { return kind; }
	public UUID getReservationId() { return reservationId; }
	public String getNote() { return note; }
	public String getByName() { return byName; }
	public Instant getAt() { return at; }
}
