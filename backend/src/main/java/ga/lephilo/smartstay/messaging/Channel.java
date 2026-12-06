package ga.lephilo.smartstay.messaging;

import ga.lephilo.smartstay.common.WireEnum;

public enum Channel implements WireEnum {
	SMS, EMAIL;

	@Override
	public String wire() {
		return name().toLowerCase();
	}
}
