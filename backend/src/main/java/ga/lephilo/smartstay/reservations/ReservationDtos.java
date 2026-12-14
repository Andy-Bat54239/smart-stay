package ga.lephilo.smartstay.reservations;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import ga.lephilo.smartstay.rooms.RoomType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public final class ReservationDtos {

	private ReservationDtos() {
	}

	/**
	 * Frontend {@code Reservation}, plus names and the server-computed folio totals: {@code total} is the
	 * stay, extra charges and discounts with tax; {@code paid} is net of refunds; {@code balance} = total − paid.
	 */
	public record ReservationDto(UUID id, String ref, UUID guestId, String guestName, UUID roomId, String roomNumber,
			RoomType roomType, LocalDate checkIn, LocalDate checkOut, int nights, int adults, ResStatus status,
			BookingChannel channel, List<String> addOns, long nightlyRate, long total, long paid, long balance, String note, Instant createdAt,
			double vatRate, double serviceRate) {
	}

	/** A guest created with the booking (walk-in, phone). */
	public record InlineGuest(
			@NotBlank @Size(max = 120) String name,
			@Email @Size(max = 200) String email,
			@Pattern(regexp = "\\+?[0-9 ]{8,20}", message = "phone number") String phone,
			@Size(max = 60) String nationality) {
	}

	/**
	 * A new booking. Staff give {@code guestId} or {@code guest}, and may pick a {@code roomId}
	 * (the booking is then confirmed). A signed-in guest always books for themself, without a room.
	 */
	public record NewReservation(
			UUID guestId,
			@Valid InlineGuest guest,
			@NotNull RoomType roomType,
			UUID roomId,
			@NotNull LocalDate checkIn,
			@NotNull LocalDate checkOut,
			@Min(1) @Max(10) int adults,
			BookingChannel channel,
			List<@NotBlank String> addOns,
			@Size(max = 1000) String note) {
	}

	public record AssignRoom(@NotNull UUID roomId) {
	}

	public record ChangeStatus(@NotNull ResStatus status) {
	}
}
