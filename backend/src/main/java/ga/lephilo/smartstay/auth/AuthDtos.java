package ga.lephilo.smartstay.auth;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;

import ga.lephilo.smartstay.access.Role;
import ga.lephilo.smartstay.guests.IdType;
import ga.lephilo.smartstay.messaging.Channel;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Request and response bodies of {@link AuthController}. */
public final class AuthDtos {

	private AuthDtos() {
	}

	public record LoginRequest(@NotBlank @Email String email, @NotBlank String password) {
	}

	/** The signed-in user, with the permission map the frontend uses for its sidebar and routes. */
	/** {@code permissions} are the person's effective access: their role's, raised by their active grants. */
	public record Me(UUID id, Role role, String name, String email, String phone, UUID guestId, Lang lang,
			Map<String, String> permissions, List<MyGrant> grants) {
	}

	/** Extra access approved for this person, until the end of {@code until} (or until revoked when null). */
	public record MyGrant(String module, String level, java.time.LocalDate until) {
	}

	/** Where a one-time code was sent ({@code destination} is masked). */
	public record CodeSent(UUID challengeId, Channel channel, String destination) {
	}

	/** {@code status} is {@code signed-in} (with {@code user}) or {@code mfa} (with {@code challenge}). */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record LoginResponse(String status, Me user, CodeSent challenge) {

		static LoginResponse signedIn(Me me) {
			return new LoginResponse("signed-in", me, null);
		}

		static LoginResponse mfa(CodeSent c) {
			return new LoginResponse("mfa", null, c);
		}
	}

	public record VerifyRequest(@NotNull UUID challengeId, @NotBlank @Pattern(regexp = "\\d{6}") String code) {
	}

	public record ResendRequest(@NotNull UUID challengeId) {
	}

	public record RegisterRequest(
			@NotBlank @Size(max = 120) String name,
			@NotBlank @Email @Size(max = 200) String email,
			@NotBlank @Pattern(regexp = "\\+?[0-9 ]{8,20}", message = "phone number") String phone,
			@NotBlank String password,
			@Size(max = 60) String nationality,
			@Size(max = 200) String address,
			IdType idType,
			@Size(max = 40) String idNumber,
			List<@Size(max = 60) String> preferences,
			Boolean marketing,
			Channel verifyBy,
			Lang lang) {
	}

	public record ActivateRequest(@NotBlank @Email String email, @NotBlank @Pattern(regexp = "\\d{6}") String code, @NotBlank String password) {
	}

	public record CsrfResponse(String headerName, String token) {
	}
}
