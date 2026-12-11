package ga.lephilo.smartstay.assistant;

import ga.lephilo.smartstay.common.WireEnum;

/** Who is chatting: a visitor (not signed in), a signed-in guest, or a staff member (the read-only copilot). */
public enum Audience implements WireEnum {
	VISITOR, GUEST, STAFF;

	@Override
	public String wire() {
		return name().toLowerCase();
	}
}
