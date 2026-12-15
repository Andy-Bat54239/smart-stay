package ga.lephilo.smartstay.billing;

import ga.lephilo.smartstay.common.WireEnum;

/** The billing page's folio chips. None of them shows cancelled bookings. */
public enum FolioFilter implements WireEnum {
	/** Guests not checked out yet. */
	OPEN,
	/** Money still owed. */
	DUE,
	/** Nothing owed. */
	PAID,
	ALL;

	@Override
	public String wire() {
		return name().toLowerCase();
	}
}
