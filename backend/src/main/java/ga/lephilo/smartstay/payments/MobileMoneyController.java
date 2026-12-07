package ga.lephilo.smartstay.payments;

import java.util.UUID;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import ga.lephilo.smartstay.payments.MobileMoneyDtos.IntentDto;
import ga.lephilo.smartstay.payments.MobileMoneyDtos.NewMobileMoney;
import jakarta.validation.Valid;

/**
 * Mobile money. Staff need billing edit to send a request; guests may pay for their own bookings.
 * The callback is public (no session, no CSRF): the gateway checks the provider's signature.
 */
@RestController
public class MobileMoneyController {

	private final MobileMoneyService mobileMoney;

	public MobileMoneyController(MobileMoneyService mobileMoney) {
		this.mobileMoney = mobileMoney;
	}

	@PostMapping("/api/payments/mobile-money")
	@ResponseStatus(HttpStatus.CREATED)
	public IntentDto start(@Valid @RequestBody NewMobileMoney body, @RequestHeader(name = "Idempotency-Key", required = false) String key) {
		return mobileMoney.start(body, key);
	}

	@GetMapping("/api/payments/intents/{id}")
	public IntentDto get(@PathVariable UUID id) {
		return mobileMoney.get(id);
	}

	@PostMapping("/api/payments/callback/{provider}")
	public IntentDto callback(@PathVariable String provider, @RequestBody String body, @RequestHeader HttpHeaders headers) {
		return mobileMoney.callback(provider, body, headers);
	}
}
