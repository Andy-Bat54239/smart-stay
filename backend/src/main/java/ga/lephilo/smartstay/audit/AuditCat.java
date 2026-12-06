package ga.lephilo.smartstay.audit;

import ga.lephilo.smartstay.common.WireEnum;

/** Audit categories (frontend {@code AuditCat}). */
public enum AuditCat implements WireEnum {
	AUTH, RESERVATION, BILLING, ROOM, GUEST_DATA, USER, SETTINGS;

	@Override
	public String wire() {
		return name().toLowerCase().replace('_', '-');
	}
}
