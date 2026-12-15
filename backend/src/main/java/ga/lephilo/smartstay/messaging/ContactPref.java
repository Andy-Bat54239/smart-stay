package ga.lephilo.smartstay.messaging;

import java.io.Serializable;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

@Entity
@Table(name = "contact_pref")
@IdClass(ContactPref.Key.class)
public class ContactPref {

	public record Key(UUID guestId, PrefCategory category) implements Serializable {
	}

	@Id
	private UUID guestId;
	@Id
	@Enumerated(EnumType.STRING)
	private PrefCategory category;
	@Column(nullable = false)
	private boolean enabled;

	protected ContactPref() {
	}

	ContactPref(UUID guestId, PrefCategory category, boolean enabled) {
		this.guestId = guestId;
		this.category = category;
		this.enabled = enabled;
	}

	public UUID getGuestId() { return guestId; }
	public PrefCategory getCategory() { return category; }
	public boolean isEnabled() { return enabled; }
	void setEnabled(boolean enabled) { this.enabled = enabled; }
}
