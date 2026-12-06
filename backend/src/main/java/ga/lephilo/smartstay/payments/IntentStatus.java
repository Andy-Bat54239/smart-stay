package ga.lephilo.smartstay.payments;

import ga.lephilo.smartstay.common.WireEnum;

/** A mobile-money request: waiting for the guest's PIN, then succeeded, failed or expired (no answer in time). */
public enum IntentStatus implements WireEnum {
	PENDING, SUCCEEDED, FAILED, EXPIRED;

	@Override
	public String wire() {
		return name().toLowerCase();
	}
}
