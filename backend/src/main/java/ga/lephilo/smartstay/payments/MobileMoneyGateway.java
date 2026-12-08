package ga.lephilo.smartstay.payments;

import java.util.UUID;

import org.springframework.http.HttpHeaders;

import ga.lephilo.smartstay.billing.PayMethod;

/**
 * A mobile-money provider (Airtel Money, Moov Money, or an aggregator for both). The API sends a push
 * request to the payer's phone, then learns the result by asking ({@link #status}) or from the
 * provider's signed callback ({@link #parseCallback}). Real providers plug in as new implementations
 * selected by {@code smartstay.payments.mobile-money.provider}.
 */
public interface MobileMoneyGateway {

	/** Name stored on each request and used in the callback URL: {@code /api/payments/callback/{provider}}. */
	String provider();

	/** Sends the push request (PIN prompt) and returns the provider's transaction id. */
	String initiate(PushRequest request);

	/** Asks the provider where a request stands. */
	Outcome status(String providerRef);

	/** Checks a callback's signature and reads it. Throws {@link InvalidCallbackException} when it can't be trusted. */
	CallbackEvent parseCallback(String body, HttpHeaders headers);

	record PushRequest(UUID intentId, PayMethod method, String phone, long amount, String reference) {
	}

	enum Result {
		PENDING, SUCCEEDED, FAILED
	}

	/** {@code reason}: why it failed (insufficient-funds, cancelled-by-user, ...). {@code operatorRef}: the operator's receipt number. */
	record Outcome(Result result, String reason, String operatorRef) {
	}

	record CallbackEvent(String providerRef, Outcome outcome) {
	}

	class InvalidCallbackException extends RuntimeException {

		public InvalidCallbackException(String message) {
			super(message);
		}
	}
}
