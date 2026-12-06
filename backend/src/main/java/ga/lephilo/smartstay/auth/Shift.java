package ga.lephilo.smartstay.auth;

import ga.lephilo.smartstay.common.WireEnum;

/** Staff shift. */
public enum Shift implements WireEnum {
	MORNING, EVENING, NIGHT;

	@Override
	public String wire() {
		return name().toLowerCase();
	}
}
