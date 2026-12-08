package ga.lephilo.smartstay.rooms;

import ga.lephilo.smartstay.common.WireEnum;

public enum RoomStatus implements WireEnum {
	AVAILABLE, OCCUPIED, RESERVED, DIRTY, MAINTENANCE;

	@Override
	public String wire() {
		return name().toLowerCase();
	}
}
