package ga.lephilo.smartstay.access;

import ga.lephilo.smartstay.common.WireEnum;

/** App areas covered by the permission matrix (frontend {@code Module} in seed2.ts). */
public enum Module implements WireEnum {
	DASHBOARD, RESERVATIONS, ROOMS, GUESTS, HOUSEKEEPING, BILLING, FORECASTING, REPORTS, ASSISTANT, NOTIFICATIONS, SECURITY;

	@Override
	public String wire() {
		return name().toLowerCase();
	}
}
