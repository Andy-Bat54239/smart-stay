package ga.lephilo.smartstay.auth;

import ga.lephilo.smartstay.common.WireEnum;

/** Preferred language for emails. */
public enum Lang implements WireEnum {
	EN, FR;

	@Override
	public String wire() {
		return name().toLowerCase();
	}
}
