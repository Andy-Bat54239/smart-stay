package ga.lephilo.smartstay.payments;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.HexFormat;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Development gateway: no money moves. The simulated guest answers the PIN prompt after
 * {@code smartstay.payments.sandbox.approve-after}, depending on the last digits of the phone number:
 * <ul>
 * <li>…00: fails, insufficient funds</li>
 * <li>…98: fails, the guest cancels</li>
 * <li>…99: never answers (the request expires)</li>
 * <li>anything else: succeeds</li>
 * </ul>
 * The outcome and start time are kept in the transaction id, so the sandbox needs no storage and
 * survives restarts. Callbacks are signed with HMAC-SHA256 of the body in {@code X-Sandbox-Signature}.
 */
@Component
@ConditionalOnProperty(name = "smartstay.payments.mobile-money.provider", havingValue = "sandbox", matchIfMissing = true)
public class SandboxMobileMoneyGateway implements MobileMoneyGateway {

	public static final String SIGNATURE_HEADER = "X-Sandbox-Signature";

	private static final Logger log = LoggerFactory.getLogger(SandboxMobileMoneyGateway.class);
	private static final SecureRandom RANDOM = new SecureRandom();

	private final PaymentsProperties.Sandbox props;
	private final JsonMapper json;

	public SandboxMobileMoneyGateway(PaymentsProperties props, JsonMapper json) {
		this.props = props.sandbox();
		this.json = json;
	}

	@Override
	public String provider() {
		return "sandbox";
	}

	@Override
	public String initiate(PushRequest request) {
		String digits = request.phone().replaceAll("\\D", "");
		char outcome = digits.endsWith("00") ? 'F' : digits.endsWith("98") ? 'C' : digits.endsWith("99") ? 'N' : 'S';
		String ref = "SBX" + outcome + "-" + Instant.now().toEpochMilli() + "-" + HexFormat.of().toHexDigits(RANDOM.nextInt()).toUpperCase();
		log.info("[sandbox] {} PIN prompt for {} FCFA sent to {} ({})", request.method().en(), request.amount(), request.phone(), ref);
		return ref;
	}

	@Override
	public Outcome status(String providerRef) {
		String[] parts = providerRef.split("-");
		if (parts.length != 3 || !parts[0].startsWith("SBX") || parts[0].length() != 4) {
			return new Outcome(Result.FAILED, "unknown-transaction", null);
		}
		Instant started = Instant.ofEpochMilli(Long.parseLong(parts[1]));
		if (Instant.now().isBefore(started.plus(props.approveAfter()))) {
			return new Outcome(Result.PENDING, null, null);
		}
		return switch (parts[0].charAt(3)) {
			case 'S' -> new Outcome(Result.SUCCEEDED, null, "OP" + parts[2]);
			case 'F' -> new Outcome(Result.FAILED, "insufficient-funds", null);
			case 'C' -> new Outcome(Result.FAILED, "cancelled-by-user", null);
			default -> new Outcome(Result.PENDING, null, null);
		};
	}

	@Override
	public CallbackEvent parseCallback(String body, HttpHeaders headers) {
		String given = headers.getFirst(SIGNATURE_HEADER);
		if (given == null || !MessageDigest.isEqual(sign(body).getBytes(StandardCharsets.US_ASCII), given.trim().toLowerCase().getBytes(StandardCharsets.US_ASCII))) {
			throw new InvalidCallbackException("Bad or missing " + SIGNATURE_HEADER);
		}
		JsonNode node;
		try {
			node = json.readTree(body);
		}
		catch (RuntimeException ex) {
			throw new InvalidCallbackException("Unreadable callback body");
		}
		String ref = node.path("providerRef").asString(null);
		String status = node.path("status").asString("");
		if (ref == null) {
			throw new InvalidCallbackException("No providerRef");
		}
		Result result = switch (status) {
			case "succeeded" -> Result.SUCCEEDED;
			case "failed" -> Result.FAILED;
			default -> Result.PENDING;
		};
		return new CallbackEvent(ref, new Outcome(result, node.path("reason").asString(null), node.path("operatorRef").asString(null)));
	}

	/** Hex HMAC-SHA256 of {@code body} with the sandbox secret (also used by tests to sign callbacks). */
	public String sign(String body) {
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(new SecretKeySpec(props.secret().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
			return HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException(ex);
		}
	}

}
