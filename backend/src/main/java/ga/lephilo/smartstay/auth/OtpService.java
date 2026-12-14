package ga.lephilo.smartstay.auth;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ga.lephilo.smartstay.common.ApiException;
import ga.lephilo.smartstay.messaging.Channel;
import ga.lephilo.smartstay.messaging.NotificationService;

/**
 * 6-digit one-time codes. Only a hash is stored; a code expires (see {@link OtpPurpose}), works once,
 * and is burnt after {@link OtpChallenge#MAX_ATTEMPTS} wrong tries. A new code can be requested at
 * most every {@link #RESEND_COOLDOWN}; it replaces the previous one.
 */
@Service
public class OtpService {

	public static final Duration RESEND_COOLDOWN = Duration.ofSeconds(30);

	private final SecureRandom random = new SecureRandom();
	private final OtpChallengeRepository challenges;
	private final PasswordEncoder encoder;
	private final NotificationService notifications;

	public OtpService(OtpChallengeRepository challenges, PasswordEncoder encoder, NotificationService notifications) {
		this.challenges = challenges;
		this.encoder = encoder;
		this.notifications = notifications;
	}

	/**
	 * Creates a code for the user and sends it on the channel; returns the challenge. Within the
	 * cooldown, {@code reuseRecent} returns the code just sent (a repeated sign-in) instead of
	 * failing with {@code resend-too-soon} (an explicit "resend code"). A code already used (or never
	 * delivered) doesn't hold back the next one: signing out and in again right away gets a new code.
	 *
	 * <p>{@code noRollbackFor}: an {@link ApiException} here must reach the client as itself, not
	 * mark the caller's transaction (sign-in, sign-up) rollback-only.
	 */
	@Transactional(noRollbackFor = ApiException.class)
	public OtpChallenge issue(AppUser user, OtpPurpose purpose, Channel channel, boolean reuseRecent) {
		var recent = challenges.findFirstByUserIdAndPurposeOrderByCreatedAtDesc(user.getId(), purpose)
				.filter(last -> last.getConsumedAt() == null)
				.filter(last -> last.getCreatedAt().isAfter(Instant.now().minus(RESEND_COOLDOWN)));
		if (recent.isPresent()) {
			if (reuseRecent && recent.get().isOpen(Instant.now())) {
				return recent.get();
			}
			throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "resend-too-soon", "Wait a few seconds before asking for a new code");
		}
		challenges.findByUserIdAndPurposeAndConsumedAtIsNull(user.getId(), purpose).forEach(OtpChallenge::consume);

		String code = String.format("%06d", random.nextInt(1_000_000));
		OtpChallenge challenge = challenges.save(new OtpChallenge(user.getId(), purpose, channel, encoder.encode(code)));
		try {
			notifications.send(channel, destination(user, channel), user.getLang(), purpose.template(), Map.of(
					"code", code,
					"name", user.getName().split(" ")[0],
					"minutes", String.valueOf(purpose.ttl().toMinutes())));
		}
		catch (ApiException ex) {
			challenge.consume(); // never delivered: unusable, and no cooldown before trying again
			throw ex;
		}
		return challenge;
	}

	/**
	 * Checks a code. Throws {@code invalid-code} (with the attempts left), {@code code-expired} or
	 * {@code too-many-attempts}. Callers must not roll back on {@link ApiException}, so wrong
	 * attempts are counted.
	 */
	@Transactional(noRollbackFor = ApiException.class)
	public OtpChallenge verify(UUID challengeId, OtpPurpose purpose, String code) {
		OtpChallenge c = challenges.findById(challengeId)
				.filter(x -> x.getPurpose() == purpose)
				.orElseThrow(() -> ApiException.badRequest("code-expired", "This code is no longer valid. Ask for a new one."));
		if (!c.isOpen(Instant.now())) {
			throw c.getAttempts() >= OtpChallenge.MAX_ATTEMPTS
					? new ApiException(HttpStatus.TOO_MANY_REQUESTS, "too-many-attempts", "Too many wrong codes. Ask for a new one.")
					: ApiException.badRequest("code-expired", "This code is no longer valid. Ask for a new one.");
		}
		if (code == null || !encoder.matches(code.trim(), c.getCodeHash())) {
			int left = OtpChallenge.MAX_ATTEMPTS - c.failedAttempt();
			ApiException ex = left > 0
					? ApiException.badRequest("invalid-code", "Wrong code. " + left + " attempt(s) left.")
					: new ApiException(HttpStatus.TOO_MANY_REQUESTS, "too-many-attempts", "Too many wrong codes. Ask for a new one.");
			throw ex;
		}
		c.consume();
		return c;
	}

	public static String destination(AppUser user, Channel channel) {
		return channel == Channel.SMS ? user.getPhone() : user.getEmail();
	}

	/** "•• 80" for phones, "j•••@email.com" for emails, as shown on the code screen. */
	public static String hint(AppUser user, Channel channel) {
		String d = destination(user, channel);
		if (channel == Channel.SMS) {
			String digits = d.replaceAll("\\D", "");
			return "•• " + digits.substring(Math.max(0, digits.length() - 2));
		}
		int at = d.indexOf('@');
		return d.charAt(0) + "•••" + d.substring(at);
	}
}
