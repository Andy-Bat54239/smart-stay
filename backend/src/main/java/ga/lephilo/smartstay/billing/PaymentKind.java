package ga.lephilo.smartstay.billing;

import ga.lephilo.smartstay.common.WireEnum;

/** Frontend {@code Payment['kind']}. Refunds are negative payments. */
public enum PaymentKind implements WireEnum {
	DEPOSIT, PAYMENT, REFUND;

	@Override
	public String wire() {
		return name().toLowerCase();
	}
}
