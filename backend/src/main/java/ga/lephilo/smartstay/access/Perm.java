package ga.lephilo.smartstay.access;

import ga.lephilo.smartstay.common.WireEnum;

/** Access level for one role on one module. {@code EDIT} includes {@code VIEW}. */
public enum Perm implements WireEnum {
	NONE, VIEW, EDIT;

	@Override
	public String wire() {
		return name().toLowerCase();
	}

	public boolean allows(Perm needed) {
		return ordinal() >= needed.ordinal();
	}
}
