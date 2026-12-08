package ga.lephilo.smartstay.activity;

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
@Table(name = "activity_event")
public class ActivityEvent {

	@Id
	@GeneratedValue
	private UUID id;
	@Column(nullable = false)
	private Instant at;
	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private ActivityKind kind;
	@Column(nullable = false)
	private String en;
	@Column(nullable = false)
	private String fr;

	protected ActivityEvent() {
	}

	public ActivityEvent(Instant at, ActivityKind kind, String en, String fr) {
		this.at = at;
		this.kind = kind;
		this.en = en;
		this.fr = fr;
	}

	public UUID getId() { return id; }
	public Instant getAt() { return at; }
	public ActivityKind getKind() { return kind; }
	public String getEn() { return en; }
	public String getFr() { return fr; }
}
