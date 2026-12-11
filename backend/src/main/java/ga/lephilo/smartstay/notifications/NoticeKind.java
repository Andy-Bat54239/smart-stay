package ga.lephilo.smartstay.notifications;

import ga.lephilo.smartstay.common.WireEnum;

/** The frontend's {@code Notice['kind']}. */
public enum NoticeKind implements WireEnum {
	BOOKING, CHECKIN, HOUSEKEEPING, MAINTENANCE, PAYMENT, PROMO, SYSTEM, AI;

	@Override
	public String wire() {
		return name().toLowerCase();
	}
}
