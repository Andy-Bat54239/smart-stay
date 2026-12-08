package ga.lephilo.smartstay.broadcasts;

import ga.lephilo.smartstay.common.WireEnum;

/**
 * Who a broadcast goes to. Guests on the blacklist are never included. PAST: stayed in the last 12
 * months; UPCOMING: arriving in the next 7 days; INHOUSE: checked in now; STAFF: a notice in the app
 * for every staff role.
 */
public enum Audience implements WireEnum {
	ALL, PAST, UPCOMING, INHOUSE, STAFF;

	@Override
	public String wire() {
		return name().toLowerCase();
	}
}
