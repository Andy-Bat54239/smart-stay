package ga.lephilo.smartstay.audit;

import ga.lephilo.smartstay.common.WireEnum;

public enum Risk implements WireEnum {
	LOW, MEDIUM, HIGH;

	@Override
	public String wire() {
		return name().toLowerCase();
	}
}
