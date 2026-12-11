package ga.lephilo.smartstay.reports;

import ga.lephilo.smartstay.common.WireEnum;

/** What the report builder breaks figures down by. */
public enum Dimension implements WireEnum {
	MONTH, CHANNEL, TYPE, NATIONALITY;

	String key(Fact f) {
		return switch (this) {
			case MONTH -> f.day().withDayOfMonth(1).toString().substring(0, 7);
			case CHANNEL -> f.channel().wire();
			case TYPE -> f.roomType().wire();
			case NATIONALITY -> f.nationality();
		};
	}

	@Override
	public String wire() {
		return name().toLowerCase();
	}
}
