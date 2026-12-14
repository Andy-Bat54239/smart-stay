package ga.lephilo.smartstay.housekeeping;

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
@Table(name = "stock_movement")
public class StockMovement {

	@Id
	@GeneratedValue
	private UUID id;
	@Column(nullable = false)
	private UUID itemId;
	private int delta;
	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private MoveReason reason;
	private UUID byId;
	@Column(nullable = false)
	private String byName;
	@Column(nullable = false)
	private Instant at = Instant.now();

	protected StockMovement() {
	}

	public StockMovement(UUID itemId, int delta, MoveReason reason, UUID byId, String byName) {
		this.itemId = itemId;
		this.delta = delta;
		this.reason = reason;
		this.byId = byId;
		this.byName = byName;
	}

	public UUID getId() { return id; }
	public UUID getItemId() { return itemId; }
	public int getDelta() { return delta; }
	public MoveReason getReason() { return reason; }
	public Instant getAt() { return at; }
	public void setAt(Instant at) { this.at = at; }
}
