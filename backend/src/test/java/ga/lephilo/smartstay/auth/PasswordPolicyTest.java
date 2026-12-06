package ga.lephilo.smartstay.auth;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import ga.lephilo.smartstay.common.ApiException;

class PasswordPolicyTest {

	@Test
	void acceptsMixedCaseWithADigit() {
		assertThatCode(() -> PasswordPolicy.check("Philo2026")).doesNotThrowAnyException();
	}

	@Test
	void rejectsShortLowerCaseOrDigitlessPasswords() {
		for (String pw : new String[] { "Ph1lo", "philo2026", "PHILO2026", "PhiloPhilo", null }) {
			assertThatThrownBy(() -> PasswordPolicy.check(pw)).isInstanceOf(ApiException.class);
		}
	}
}
