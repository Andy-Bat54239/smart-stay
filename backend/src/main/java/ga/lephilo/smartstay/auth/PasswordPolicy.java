package ga.lephilo.smartstay.auth;

import ga.lephilo.smartstay.common.ApiException;

/**
 * Same rules as the strength meter in frontend/src/pages/RegisterPage.tsx: 8+ characters,
 * upper and lower case, and a number (a symbol is recommended, not required).
 */
public final class PasswordPolicy {

	private PasswordPolicy() {
	}

	public static void check(String pw) {
		boolean ok = pw != null && pw.length() >= 8 && pw.length() <= 128
				&& pw.chars().anyMatch(Character::isUpperCase)
				&& pw.chars().anyMatch(Character::isLowerCase)
				&& pw.chars().anyMatch(Character::isDigit);
		if (!ok) {
			throw ApiException.badRequest("weak-password", "Use at least 8 characters with upper and lower case letters and a number");
		}
	}
}
