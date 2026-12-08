package ga.lephilo.smartstay.broadcasts;

import ga.lephilo.smartstay.common.WireEnum;
import ga.lephilo.smartstay.messaging.PrefCategory;

/**
 * A promotion goes only to guests with marketing consent, on the channels they accept for
 * promotions; a service notice goes to everyone in the audience, on their booking-message channels.
 */
public enum BroadcastKind implements WireEnum {
	PROMO, NOTICE;

	public PrefCategory category() {
		return this == PROMO ? PrefCategory.PROMOS : PrefCategory.BOOKING;
	}

	@Override
	public String wire() {
		return name().toLowerCase();
	}
}
