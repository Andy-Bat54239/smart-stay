package ga.lephilo.smartstay.billing;

import ga.lephilo.smartstay.common.WireEnum;

/** Payment methods (frontend {@code PayMethod}). Airtel and Moov go through the mobile-money gateway. */
public enum PayMethod implements WireEnum {
	AIRTEL("Airtel Money", "Airtel Money"),
	MOOV("Moov Money", "Moov Money"),
	CARD("card", "carte"),
	CASH("cash", "espèces"),
	BANK("bank transfer", "virement");

	private final String en;
	private final String fr;

	PayMethod(String en, String fr) {
		this.en = en;
		this.fr = fr;
	}

	@Override
	public String wire() {
		return name().toLowerCase();
	}

	public boolean isMobileMoney() {
		return this == AIRTEL || this == MOOV;
	}

	public String en() {
		return en;
	}

	public String fr() {
		return fr;
	}
}
