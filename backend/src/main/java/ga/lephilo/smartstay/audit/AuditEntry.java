package ga.lephilo.smartstay.audit;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Append-only: no setters. */
@Entity
@Table(name = "audit_entry")
public class AuditEntry {

	@Id
	@GeneratedValue
	private UUID id;
	@Column(nullable = false, updatable = false)
	private Instant at;
	@Column(nullable = false, updatable = false)
	private String actor;
	@Column(updatable = false)
	private UUID actorId;
	@Column(nullable = false, updatable = false)
	private String role;
	@Enumerated(EnumType.STRING)
	@Column(nullable = false, updatable = false)
	private AuditCat cat;
	@Column(nullable = false, updatable = false)
	private String action;
	@Column(updatable = false)
	private String target;
	@Column(nullable = false, updatable = false)
	private String en;
	@Column(nullable = false, updatable = false)
	private String fr;
	@Column(updatable = false)
	private String ip;
	@Enumerated(EnumType.STRING)
	@Column(updatable = false)
	private Risk risk;

	protected AuditEntry() {
	}

	AuditEntry(String actor, UUID actorId, String role, AuditCat cat, String action, String target, String en, String fr, String ip, Risk risk) {
		this.at = Instant.now();
		this.actor = actor;
		this.actorId = actorId;
		this.role = role;
		this.cat = cat;
		this.action = action;
		this.target = target;
		this.en = en;
		this.fr = fr;
		this.ip = ip;
		this.risk = risk;
	}

	public UUID getId() { return id; }
	public Instant getAt() { return at; }
	public String getActor() { return actor; }
	public UUID getActorId() { return actorId; }
	public String getRole() { return role; }
	public AuditCat getCat() { return cat; }
	public String getAction() { return action; }
	public String getTarget() { return target; }
	public String getEn() { return en; }
	public String getFr() { return fr; }
	public String getIp() { return ip; }
	public Risk getRisk() { return risk; }
}
