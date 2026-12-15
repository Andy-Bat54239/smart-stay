package ga.lephilo.smartstay.broadcasts;

import ga.lephilo.smartstay.common.WireEnum;
import ga.lephilo.smartstay.messaging.PrefCategory;

/**
 * A promotion goes only to guests with marketing consent who accept offers; a service notice
 * goes to everyone in the audience who accepts booking messages.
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
