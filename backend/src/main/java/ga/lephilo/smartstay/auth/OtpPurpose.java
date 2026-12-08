package ga.lephilo.smartstay.auth;

import java.time.Duration;

import ga.lephilo.smartstay.messaging.Template;

public enum OtpPurpose {
	LOGIN_MFA(Duration.ofMinutes(5), Template.LOGIN_CODE),
	REGISTER(Duration.ofMinutes(15), Template.SIGNUP_CODE),
	INVITE(Duration.ofHours(48), Template.STAFF_INVITE);

	private final Duration ttl;
	private final Template template;

	OtpPurpose(Duration ttl, Template template) {
		this.ttl = ttl;
		this.template = template;
	}

	public Duration ttl() {
		return ttl;
	}

	public Template template() {
		return template;
	}
}
