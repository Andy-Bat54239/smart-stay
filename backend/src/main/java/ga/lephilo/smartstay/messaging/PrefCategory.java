package ga.lephilo.smartstay.messaging;

import ga.lephilo.smartstay.common.WireEnum;

/** Kinds of guest messages a guest can opt in or out of, per channel. */
public enum PrefCategory implements WireEnum {
	/** Booking confirmations, changes and payment receipts. */
	BOOKING,
	/** Pre-arrival, check-in/out reminders, post-stay and deposit reminders. */
	REMINDERS,
	/** Offers and events; also needs the guest's marketing consent. */
	PROMOS;

	@Override
	public String wire() {
		return name().toLowerCase();
	}
}
