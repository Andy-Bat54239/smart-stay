package ga.lephilo.smartstay.reservations;

import ga.lephilo.smartstay.common.WireEnum;

/** Where a booking came from (frontend {@code Channel} in seed.ts). */
public enum BookingChannel implements WireEnum {
	DIRECT, WALK_IN, PHONE, OTA;

	@Override
	public String wire() {
		return name().toLowerCase().replace('_', '-');
	}
}
