package ga.lephilo.smartstay.auth;

import java.time.Instant;
import java.util.UUID;

import ga.lephilo.smartstay.access.Role;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "app_user")
public class AppUser {

	/** Failed password attempts before the account is suspended. */

	@Id
	@GeneratedValue
	private UUID id;

	@Column(nullable = false)
	private String name;
	@Column(nullable = false)
	private String email;
	private String phone;
	private String passwordHash;
	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private Role role;
	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private UserStatus status;
	private boolean mfaEnabled;
	private int failedLogins;
	private Instant lastLogin;
	@Enumerated(EnumType.STRING)
	private Shift shift;
	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private Lang lang = Lang.EN;
	private UUID guestId;
	@Column(nullable = false, updatable = false)
	private Instant createdAt = Instant.now();

	protected AppUser() {
	}

	public AppUser(String name, String email, String phone, Role role, UserStatus status) {
		this.name = name;
		this.email = email.trim().toLowerCase();
		this.phone = phone;
		this.role = role;
		this.status = status;
	}

	public SessionUser toSessionUser() {
		return new SessionUser(id, name, email, role, guestId);
	}

	/** Records a wrong password; returns true when this attempt suspends the account. */
	/** Counts a wrong password; suspends the account at {@code lockAfter} in a row (Security → settings). */
	public boolean recordFailedLogin(int lockAfter) {
		failedLogins++;
		if (failedLogins >= lockAfter && status == UserStatus.ACTIVE) {
			status = UserStatus.SUSPENDED;
			return true;
		}
		return false;
	}

	public void recordLogin() {
		failedLogins = 0;
		lastLogin = Instant.now();
	}

	public UUID getId() { return id; }
	public String getName() { return name; }
	public void setName(String name) { this.name = name; }
	public String getEmail() { return email; }
	public String getPhone() { return phone; }
	public void setPhone(String phone) { this.phone = phone; }
	public String getPasswordHash() { return passwordHash; }
	public void setPasswordHash(String passwordHash) { this.passwordHash = passwordHash; }
	public Role getRole() { return role; }
	public void setRole(Role role) { this.role = role; }
	public UserStatus getStatus() { return status; }
	public void setStatus(UserStatus status) { this.status = status; if (status == UserStatus.ACTIVE) { failedLogins = 0; } }
	public boolean isMfaEnabled() { return mfaEnabled; }
	public void setMfaEnabled(boolean mfaEnabled) { this.mfaEnabled = mfaEnabled; }
	public int getFailedLogins() { return failedLogins; }
	public Instant getLastLogin() { return lastLogin; }
	public Shift getShift() { return shift; }
	public void setShift(Shift shift) { this.shift = shift; }
	public Lang getLang() { return lang; }
	public void setLang(Lang lang) { this.lang = lang == null ? Lang.EN : lang; }
	public UUID getGuestId() { return guestId; }
	public void setGuestId(UUID guestId) { this.guestId = guestId; }
	public Instant getCreatedAt() { return createdAt; }
}
