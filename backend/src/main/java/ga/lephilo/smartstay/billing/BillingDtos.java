package ga.lephilo.smartstay.billing;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import ga.lephilo.smartstay.pricing.Taxes.TaxAmount;
import ga.lephilo.smartstay.reservations.ReservationDtos.ReservationDto;
import ga.lephilo.smartstay.reservations.ResStatus;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public final class BillingDtos {

	private BillingDtos() {
	}

	/** Largest single charge, payment or refund the API accepts (100 million FCFA). */
	public static final long MAX_AMOUNT = 100_000_000L;

	/** A folio line (frontend {@code folio().lines}). {@code kind}: room, addon, service, fnb, damage, discount. */
	public record FolioLine(String en, String fr, int qty, long unit, long amount, String kind, Instant at) {
	}

	/** Frontend {@code Payment}, plus the booking ref and guest name for the ledger. */
	public record PaymentDto(UUID id, UUID resId, String reservationRef, String guestName, Instant at, PayMethod method, long amount,
			String ref, PaymentKind kind, String payer, String note, String source) {

		static PaymentDto of(Payment p, String reservationRef, String guestName) {
			return new PaymentDto(p.getId(), p.getReservationId(), reservationRef, guestName, p.getAt(), p.getMethod(), p.getAmount(),
					p.getRef(), p.getKind(), p.getPayer(), p.getNote(), p.getIntentId() == null ? "manual" : "mobile-money");
		}
	}

	/** Frontend {@code Charge}. */
	public record ChargeDto(UUID id, UUID resId, Instant at, String en, String fr, long amount, ChargeKind kind, String promoCode) {

		static ChargeDto of(Charge c) {
			return new ChargeDto(c.getId(), c.getReservationId(), c.getAt(), c.getEn(), c.getFr(), c.getAmount(), c.getKind(), c.getPromoCode());
		}
	}

	/** A whole bill. {@code taxRate}: all tax lines together; {@code status}: paid, partial or unpaid. */
	public record FolioDto(UUID resId, String ref, String invoiceNo, String guestName, ResStatus reservationStatus, List<FolioLine> lines,
			long subtotal, double taxRate, List<TaxAmount> taxes, long tax, long total, List<PaymentDto> payments, long paid, long balance, String status) {
	}

	/** One booking (without its note) and its money, in the shapes of the billing lists. */
	public record FolioRecord(ReservationDto reservation, List<ChargeDto> charges, List<PaymentDto> payments) {
	}

	/** An extra charge. {@code fr} defaults to {@code en}. */
	public record NewCharge(
			@NotNull ChargeKind kind,
			@NotBlank @Size(max = 200) String en,
			@Size(max = 200) String fr,
			@NotNull @Min(1) @Max(MAX_AMOUNT) Long amount) {
	}

	/** A discount from a promo code, or a percentage typed by staff (1–50 %). */
	public record NewDiscount(
			@Size(max = 40) String code,
			@Min(1) @Max(50) Integer pct) {
	}

	/** Cash, card or bank transfer taken at the desk. {@code ref}: card slip or transfer reference, if any. */
	public record NewPayment(
			@NotNull PayMethod method,
			@NotNull @Min(1) @Max(MAX_AMOUNT) Long amount,
			PaymentKind kind,
			@Size(max = 120) String payer,
			@Size(max = 60) @Pattern(regexp = "[A-Za-z0-9._/-]*", message = "letters, digits and . _ / - only") String ref) {
	}

	public record NewRefund(
			@NotNull PayMethod method,
			@NotNull @Min(1) @Max(MAX_AMOUNT) Long amount,
			@Size(max = 300) String reason) {
	}

	public record PromoDto(String code, int pct, String en, String fr, boolean active) {

		static PromoDto of(PromoCode p) {
			return new PromoDto(p.getCode(), p.getPct(), p.getEn(), p.getFr(), p.isActive());
		}
	}

	/** A promo code: {@code code} 3–20 letters or digits (stored in capitals), 1–50 % off; {@code fr} defaults to {@code en}. */
	public record PromoInput(String code, Integer pct, String en, String fr, Boolean active) {
	}

	public record MethodTotal(PayMethod method, long count, long total) {
	}

	/** Billing page → Reconciliation: payments between {@code from} and {@code to} (inclusive). */
	public record Reconciliation(LocalDate from, LocalDate to, List<MethodTotal> byMethod, long collected, long refunds, long deposits,
			long net, long outstanding, long pendingMobileMoney) {
	}
}
