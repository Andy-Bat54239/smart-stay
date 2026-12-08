package ga.lephilo.smartstay.payments;

import java.time.Instant;
import java.util.UUID;

import ga.lephilo.smartstay.billing.BillingDtos;
import ga.lephilo.smartstay.billing.PayMethod;
import ga.lephilo.smartstay.billing.PaymentKind;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public final class MobileMoneyDtos {

	private MobileMoneyDtos() {
	}

	/** Pay part or all of a folio by Airtel or Moov Money. {@code phone} defaults to the guest's number. */
	public record NewMobileMoney(
			@NotNull UUID reservationId,
			@NotNull PayMethod method,
			@NotNull @Min(1) @Max(BillingDtos.MAX_AMOUNT) Long amount,
			PaymentKind kind,
			@Pattern(regexp = "\\+?[0-9 ]{8,20}", message = "phone number") String phone) {
	}

	/** Where a request stands; the frontend polls it until {@code status} is no longer pending. */
	public record IntentDto(UUID id, UUID resId, PayMethod method, String phoneHint, long amount, PaymentKind kind, IntentStatus status,
			String failureReason, Instant createdAt, Instant expiresAt, Instant settledAt) {

		static IntentDto of(PaymentIntent i) {
			return new IntentDto(i.getId(), i.getReservationId(), i.getMethod(), hint(i.getPhone()), i.getAmount(), i.getKind(), i.getStatus(),
					i.getFailureReason(), i.getCreatedAt(), i.getExpiresAt(), i.getSettledAt());
		}

		private static String hint(String phone) {
			String digits = phone.replaceAll("\\D", "");
			return "••• " + digits.substring(Math.max(0, digits.length() - 3));
		}
	}
}
