package ga.lephilo.smartstay.housekeeping;

import ga.lephilo.smartstay.common.WireEnum;

/** Why stock changed: a delivery (+), use (−), or a count correction (±). */
public enum MoveReason implements WireEnum {
	RESTOCK, USE, ADJUST;

	@Override
	public String wire() {
		return name().toLowerCase();
	}
}
