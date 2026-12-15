package ga.lephilo.smartstay.automations;

import java.time.Instant;


import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "auto_rule")
public class AutoRule {

	@Id
	@Enumerated(EnumType.STRING)
	private RuleId id;
	private boolean enabled;
	private Instant updatedAt;
	private String updatedBy;

	protected AutoRule() {
	}

	public RuleId getId() { return id; }
	public boolean isEnabled() { return enabled; }
	public void setEnabled(boolean enabled) { this.enabled = enabled; }
	public void touched(String by) { this.updatedAt = Instant.now(); this.updatedBy = by; }
}
