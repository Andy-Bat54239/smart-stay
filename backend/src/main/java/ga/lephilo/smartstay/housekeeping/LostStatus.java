package ga.lephilo.smartstay.housekeeping;

import ga.lephilo.smartstay.common.WireEnum;

/** Frontend {@code LostItem['status']}: kept, given back to its owner, or thrown away. */
public enum LostStatus implements WireEnum {
	STORED, CLAIMED, DISPOSED;

	@Override
	public String wire() {
		return name().toLowerCase();
	}
}
