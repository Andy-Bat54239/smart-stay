package ga.lephilo.smartstay.auth;

import ga.lephilo.smartstay.common.WireEnum;

/** Account state. {@code INVITED}: staff who haven't set a password yet; {@code PENDING}: guests who haven't verified their phone or email. */
public enum UserStatus implements WireEnum {
	ACTIVE, SUSPENDED, INVITED, PENDING;

	@Override
	public String wire() {
		return name().toLowerCase();
	}
}
