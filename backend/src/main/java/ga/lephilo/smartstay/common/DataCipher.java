package ga.lephilo.smartstay.common;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * AES-256-GCM for sensitive columns (guest ID numbers). Values are stored as {@code v1:} + base64(IV ‖ ciphertext ‖ tag)
 * with a random 12-byte IV each time. The key is {@code SMARTSTAY_DATA_KEY} (base64 of 32 bytes, in the gitignored
 * .env); dev and test may fall back to a fixed, non-secret key ({@code smartstay.security.allow-dev-key}), and any
 * other profile refuses to start without one.
 */
@Component
public class DataCipher {

	public static final String PREFIX = "v1:";
	/** Not a secret: only for local development and tests. */
	private static final String DEV_KEY = "c21hcnRzdGF5LWRldi1rZXktbm90LWEtc2VjcmV0ISE=";
	private static final int IV = 12;
	private static final int TAG_BITS = 128;

	private static volatile DataCipher instance;

	private final SecretKeySpec key;
	private final boolean devKey;
	private final SecureRandom random = new SecureRandom();

	public DataCipher(@Value("${smartstay.security.data-key:}") String key, @Value("${smartstay.security.allow-dev-key:false}") boolean allowDev) {
		boolean missing = key == null || key.isBlank();
		if (missing && !allowDev) {
			throw new IllegalStateException("Set SMARTSTAY_DATA_KEY (base64 of 32 random bytes, e.g. `openssl rand -base64 32`) to encrypt guest ID numbers");
		}
		byte[] bytes = Base64.getDecoder().decode(missing ? DEV_KEY : key.trim());
		if (bytes.length != 32) {
			throw new IllegalStateException("SMARTSTAY_DATA_KEY must be base64 of exactly 32 bytes");
		}
		this.key = new SecretKeySpec(bytes, "AES");
		this.devKey = missing;
		instance = this;
	}

	/** For JPA converters, which Hibernate may create outside Spring. */
	public static DataCipher get() {
		DataCipher c = instance;
		if (c == null) {
			throw new IllegalStateException("DataCipher not initialised yet");
		}
		return c;
	}

	/** True when the fixed development key is in use (shown on the Security page). */
	public boolean devKey() {
		return devKey;
	}

	public String encrypt(String plain) {
		if (plain == null) {
			return null;
		}
		try {
			byte[] iv = new byte[IV];
			random.nextBytes(iv);
			Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
			c.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
			byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
			byte[] out = new byte[IV + ct.length];
			System.arraycopy(iv, 0, out, 0, IV);
			System.arraycopy(ct, 0, out, IV, ct.length);
			return PREFIX + Base64.getEncoder().encodeToString(out);
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("Encryption failed", ex);
		}
	}

	/** Decrypts a {@code v1:} value; plain text written before encryption existed is returned as it is. */
	public String decrypt(String stored) {
		if (stored == null || !stored.startsWith(PREFIX)) {
			return stored;
		}
		try {
			byte[] in = Base64.getDecoder().decode(stored.substring(PREFIX.length()));
			Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
			c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, in, 0, IV));
			return new String(c.doFinal(in, IV, in.length - IV), StandardCharsets.UTF_8);
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("Can't decrypt a stored value: wrong SMARTSTAY_DATA_KEY?", ex);
		}
	}
}
