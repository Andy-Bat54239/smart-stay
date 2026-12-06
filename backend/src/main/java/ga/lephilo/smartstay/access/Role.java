package ga.lephilo.smartstay.access;

import ga.lephilo.smartstay.common.WireEnum;

/** The six roles of the frontend's {@code Role} type. */
public enum Role implements WireEnum {
	GUEST, RECEPTIONIST, HOUSEKEEPING, FINANCE, MANAGER, ADMIN;

	@Override
	public String wire() {
		return name().toLowerCase();
	}

	public boolean isStaff() {
		return this != GUEST;
	}
}
