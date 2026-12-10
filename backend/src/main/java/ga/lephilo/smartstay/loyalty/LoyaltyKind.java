package ga.lephilo.smartstay.loyalty;

import ga.lephilo.smartstay.common.WireEnum;

/** Why points were added: the sign-up bonus, a stay, a goodwill gesture, or the balance before the history. */
public enum LoyaltyKind implements WireEnum {
	WELCOME, STAY, GOODWILL, OPENING;

	@Override
	public String wire() {
		return name().toLowerCase();
	}
}
