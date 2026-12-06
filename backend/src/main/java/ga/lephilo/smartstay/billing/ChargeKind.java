package ga.lephilo.smartstay.billing;

import ga.lephilo.smartstay.common.WireEnum;

/** Frontend {@code Charge['kind']}. Discounts are negative charges. */
public enum ChargeKind implements WireEnum {
	SERVICE, FNB, DAMAGE, DISCOUNT;

	@Override
	public String wire() {
		return name().toLowerCase();
	}
}
