package ga.lephilo.smartstay.guests;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "guest")
public class Guest {

	@Id
	@GeneratedValue
	private UUID id;

	@Column(nullable = false)
	private String name;
	private String email;
	private String phone;
	@Column(nullable = false)
	private String nationality = "Gabon";
	private String address;
	@Enumerated(EnumType.STRING)
	private IdType idType;
	@jakarta.persistence.Convert(converter = IdNumberConverter.class)
	private String idNumber;
	@JdbcTypeCode(SqlTypes.ARRAY)
	@Column(nullable = false)
	private List<String> preferences = new ArrayList<>();
	private String notes;
	private boolean vip;
	private int loyalty;
	private int stays;
	private boolean marketing;
	private String blacklistReason;
	private Instant blacklistedAt;
	@Column(nullable = false, updatable = false)
	private Instant createdAt = Instant.now();

	protected Guest() {
	}

	public Guest(String name, String email, String phone, String nationality) {
		this.name = name;
		this.email = email;
		this.phone = phone;
		if (nationality != null && !nationality.isBlank()) {
			this.nationality = nationality;
		}
	}

	public UUID getId() { return id; }
	public String getName() { return name; }
	public void setName(String name) { this.name = name; }
	public String getEmail() { return email; }
	public void setEmail(String email) { this.email = email; }
	public String getPhone() { return phone; }
	public void setPhone(String phone) { this.phone = phone; }
	public String getNationality() { return nationality; }
	public void setNationality(String nationality) { this.nationality = nationality; }
	public String getAddress() { return address; }
	public void setAddress(String address) { this.address = address; }
	public IdType getIdType() { return idType; }
	public void setIdType(IdType idType) { this.idType = idType; }
	public String getIdNumber() { return idNumber; }
	public void setIdNumber(String idNumber) { this.idNumber = idNumber; }
	public List<String> getPreferences() { return preferences; }
	public void setPreferences(List<String> preferences) { this.preferences = preferences == null ? new ArrayList<>() : new ArrayList<>(preferences); }
	public String getNotes() { return notes; }
	public void setNotes(String notes) { this.notes = notes; }
	public boolean isVip() { return vip; }
	public void setVip(boolean vip) { this.vip = vip; }
	public int getLoyalty() { return loyalty; }
	public void setLoyalty(int loyalty) { this.loyalty = loyalty; }
	public int getStays() { return stays; }
	public void setStays(int stays) { this.stays = stays; }
	public boolean isMarketing() { return marketing; }
	public void setMarketing(boolean marketing) { this.marketing = marketing; }
	public String getBlacklistReason() { return blacklistReason; }
	public Instant getBlacklistedAt() { return blacklistedAt; }
	public void blacklist(String reason) { this.blacklistReason = reason; this.blacklistedAt = reason == null ? null : Instant.now(); }
	public Instant getCreatedAt() { return createdAt; }
}
