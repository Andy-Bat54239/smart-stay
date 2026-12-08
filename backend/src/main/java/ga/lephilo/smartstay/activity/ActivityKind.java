package ga.lephilo.smartstay.activity;

import ga.lephilo.smartstay.common.WireEnum;

public enum ActivityKind implements WireEnum {
	CHECKIN, CHECKOUT, BOOKING, ROOM, PAYMENT, AI;

	@Override
	public String wire() {
		return name().toLowerCase();
	}
}
