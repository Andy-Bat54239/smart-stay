package ga.lephilo.smartstay.security;

import java.time.Instant;
import java.util.Set;

import jakarta.validation.constraints.NotNull;

/**
 * The security settings the server enforces (one row in {@code security_setting}).
 *
 * @param sessionTimeoutMin    idle minutes before a session ends (applies to open sessions at once)
 * @param lockAfter            wrong passwords in a row before the account is suspended
 * @param guestRetentionMonths guests with no stay for this long are anonymised (when {@code anonymiseGuests})
 * @param anonymiseGuests      off until the hotel confirms the policy
 * @param chatRetentionMonths  signed-in assistant chats are deleted after this long without activity
 * @param newDeviceAlerts      a staff sign-in from a device not seen in 90 days raises an alert
 */
public record SecuritySettings(int sessionTimeoutMin, int lockAfter, int guestRetentionMonths, boolean anonymiseGuests,
		int chatRetentionMonths, boolean newDeviceAlerts, String updatedBy, Instant updatedAt) {

	static final Set<Integer> TIMEOUTS = Set.of(15, 30, 60, 120, 480);
	static final Set<Integer> LOCKS = Set.of(3, 5, 10);
	static final Set<Integer> GUEST_MONTHS = Set.of(12, 24, 36, 60);
	static final Set<Integer> CHAT_MONTHS = Set.of(3, 6, 12);

	/** {@code PUT /api/security/settings}: every value, as the settings card sends them. */
	public record Update(@NotNull Integer sessionTimeoutMin, @NotNull Integer lockAfter, @NotNull Integer guestRetentionMonths,
			@NotNull Boolean anonymiseGuests, @NotNull Integer chatRetentionMonths, @NotNull Boolean newDeviceAlerts) {
	}

	/** What {@code GET /api/security/settings} returns: the settings and how many guests the next run would anonymise. */
	public record View(SecuritySettings settings, long anonymiseDue) {
	}
}
