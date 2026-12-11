package ga.lephilo.smartstay.automations;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import jakarta.persistence.Column;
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
	/** Channel names, in the order they are tried. */
	@JdbcTypeCode(SqlTypes.ARRAY)
	@Column(nullable = false)
	private List<String> channels = new ArrayList<>();
	private Instant updatedAt;
	private String updatedBy;

	protected AutoRule() {
	}

	public RuleId getId() { return id; }
	public boolean isEnabled() { return enabled; }
	public void setEnabled(boolean enabled) { this.enabled = enabled; }
	public List<String> getChannels() { return channels; }
	public void setChannels(List<String> channels) { this.channels = new ArrayList<>(channels); }
	public void touched(String by) { this.updatedAt = Instant.now(); this.updatedBy = by; }
}
