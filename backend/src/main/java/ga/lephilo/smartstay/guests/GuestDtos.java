package ga.lephilo.smartstay.guests;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public final class GuestDtos {

	private GuestDtos() {
	}

	public record Blacklist(String reason, Instant at) {
	}

	/** Frontend {@code Guest}. {@code idNumber} is masked; the full number needs an audited reveal. */
	public record GuestDto(UUID id, String name, String email, String phone, String nationality, int loyalty, int stays,
			boolean vip, List<String> preferences, String address, IdType idType, String idNumber, String notes,
			Blacklist blacklisted, boolean marketing) {

		public static GuestDto of(Guest g) {
			return new GuestDto(g.getId(), g.getName(), g.getEmail(), g.getPhone(), g.getNationality(), g.getLoyalty(), g.getStays(),
					g.isVip(), List.copyOf(g.getPreferences()), g.getAddress(), g.getIdType(), mask(g.getIdNumber()), g.getNotes(),
					g.getBlacklistReason() == null ? null : new Blacklist(g.getBlacklistReason(), g.getBlacklistedAt()), g.isMarketing());
		}

		static String mask(String id) {
			if (id == null || id.isBlank()) {
				return null;
			}
			return "••••" + id.substring(Math.max(0, id.length() - 3));
		}
	}

	public record NewGuest(
			@NotBlank @Size(max = 120) String name,
			@Email @Size(max = 200) String email,
			@Pattern(regexp = "\\+?[0-9 ]{8,20}", message = "phone number") String phone,
			@Size(max = 60) String nationality,
			@Size(max = 200) String address,
			IdType idType,
			@Size(max = 40) String idNumber,
			List<@Size(max = 60) String> preferences,
			@Size(max = 2000) String notes,
			Boolean vip,
			Boolean marketing) {
	}

	/** Only the fields that are present change. */
	public record GuestPatch(
			@Size(min = 1, max = 120) String name,
			@Email @Size(max = 200) String email,
			@Pattern(regexp = "\\+?[0-9 ]{8,20}", message = "phone number") String phone,
			@Size(max = 60) String nationality,
			@Size(max = 200) String address,
			IdType idType,
			@Size(max = 40) String idNumber,
			List<@Size(max = 60) String> preferences,
			@Size(max = 2000) String notes,
			Boolean vip,
			Boolean marketing) {
	}

	public record BlacklistRequest(@NotBlank @Size(max = 500) String reason) {
	}

	public record RevealedId(IdType idType, String idNumber) {
	}
}
