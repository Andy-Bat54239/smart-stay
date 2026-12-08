package ga.lephilo.smartstay.access;

import java.time.Instant;
import java.util.UUID;

import ga.lephilo.smartstay.auth.AppUser;
import ga.lephilo.smartstay.auth.Shift;
import ga.lephilo.smartstay.auth.UserStatus;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Bodies of {@link StaffController}; {@link Staff} matches the frontend's {@code StaffUser}. */
public final class StaffDtos {

	private StaffDtos() {
	}

	public record Staff(UUID id, String name, String email, String phone, Role role, UserStatus status, boolean mfa,
			Instant lastLogin, Shift shift) {

		static Staff of(AppUser u) {
			return new Staff(u.getId(), u.getName(), u.getEmail(), u.getPhone(), u.getRole(), u.getStatus(), u.isMfaEnabled(),
					u.getLastLogin(), u.getShift());
		}
	}

	public record CreateStaff(
			@NotBlank @Size(max = 120) String name,
			@NotBlank @Email String email,
			@Pattern(regexp = "\\+?[0-9 ]{8,20}", message = "phone number") String phone,
			@NotNull Role role,
			Shift shift,
			Boolean mfa) {
	}

	/** Only the fields that are present change. {@code status} can be active or suspended. */
	public record UpdateStaff(Role role, UserStatus status, Shift shift, Boolean mfa,
			@Pattern(regexp = "\\+?[0-9 ]{8,20}", message = "phone number") String phone) {
	}
}
