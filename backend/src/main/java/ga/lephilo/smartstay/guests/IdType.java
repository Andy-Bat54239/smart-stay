package ga.lephilo.smartstay.guests;

import ga.lephilo.smartstay.common.WireEnum;

public enum IdType implements WireEnum {
	CNI("CNI"), PASSPORT("Passport");

	private final String wire;

	IdType(String wire) {
		this.wire = wire;
	}

	@Override
	public String wire() {
		return wire;
	}
}
