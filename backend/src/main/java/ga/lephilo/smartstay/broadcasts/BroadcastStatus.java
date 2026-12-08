package ga.lephilo.smartstay.broadcasts;

import ga.lephilo.smartstay.common.WireEnum;

public enum BroadcastStatus implements WireEnum {
	SCHEDULED, SENDING, SENT, CANCELLED;

	@Override
	public String wire() {
		return name().toLowerCase();
	}
}
