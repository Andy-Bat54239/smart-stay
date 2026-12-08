package ga.lephilo.smartstay.reservations;

import ga.lephilo.smartstay.common.WireEnum;

/** Frontend {@code ResStatus}: pending | confirmed | checked-in | checked-out | cancelled. */
public enum ResStatus implements WireEnum {
	PENDING, CONFIRMED, CHECKED_IN, CHECKED_OUT, CANCELLED;

	/** Statuses that hold a room (the database's no-overlap rule applies to them). */
	public static final java.util.Set<ResStatus> LIVE = java.util.EnumSet.of(PENDING, CONFIRMED, CHECKED_IN);

	@Override
	public String wire() {
		return name().toLowerCase().replace('_', '-');
	}
}
