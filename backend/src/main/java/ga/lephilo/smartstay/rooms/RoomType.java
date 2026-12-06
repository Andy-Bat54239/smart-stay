package ga.lephilo.smartstay.rooms;

import ga.lephilo.smartstay.common.WireEnum;

/** Frontend {@code RoomType}: 'Solo' | 'Duo' | 'VIP' | 'Standard'. */
public enum RoomType implements WireEnum {
	SOLO("Solo"), DUO("Duo"), VIP("VIP"), STANDARD("Standard");

	private final String wire;

	RoomType(String wire) {
		this.wire = wire;
	}

	@Override
	public String wire() {
		return wire;
	}
}
