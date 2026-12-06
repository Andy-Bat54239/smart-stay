package ga.lephilo.smartstay.pricing;

import ga.lephilo.smartstay.common.WireEnum;

/** How an add-on is counted: once per stay, per adult, or per night. */
public enum AddOnPer implements WireEnum {
	STAY, PERSON, NIGHT;

	@Override
	public String wire() {
		return name().toLowerCase();
	}

	public int quantity(int adults, int nights) {
		return switch (this) {
			case STAY -> 1;
			case PERSON -> adults;
			case NIGHT -> nights;
		};
	}
}
