package ga.lephilo.smartstay.auth;

import ga.lephilo.smartstay.common.WireEnum;

/** Preferred language for messages (SMS, email). */
public enum Lang implements WireEnum {
	EN, FR;

	@Override
	public String wire() {
		return name().toLowerCase();
	}
}
