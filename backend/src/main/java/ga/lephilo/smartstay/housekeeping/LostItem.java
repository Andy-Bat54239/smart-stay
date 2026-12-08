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
@Table(name = "lost_item")
public class LostItem {

	@Id
	@GeneratedValue
	private UUID id;
	@Column(nullable = false)
	private Instant foundAt = Instant.now();
	/** A room number, or a free text place ("Common area"). */
	@Column(nullable = false)
	private String place;
	@Column(nullable = false)
	private String en;
	@Column(nullable = false)
	private String fr;
	private UUID byId;
	@Column(nullable = false)
	private String byName;
	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private LostStatus status = LostStatus.STORED;

	protected LostItem() {
	}

	public LostItem(String place, String en, String fr, UUID byId, String byName) {
		this.place = place;
		this.en = en;
		this.fr = fr;
		this.byId = byId;
		this.byName = byName;
	}

	public UUID getId() { return id; }
	public Instant getFoundAt() { return foundAt; }
	public void setFoundAt(Instant foundAt) { this.foundAt = foundAt; }
	public String getPlace() { return place; }
	public String getEn() { return en; }
	public String getFr() { return fr; }
	public UUID getById() { return byId; }
	public String getByName() { return byName; }
	public LostStatus getStatus() { return status; }
	public void setStatus(LostStatus status) { this.status = status; }
}
