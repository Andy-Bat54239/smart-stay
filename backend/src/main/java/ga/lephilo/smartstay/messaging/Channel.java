package ga.lephilo.smartstay.messaging;

import ga.lephilo.smartstay.common.WireEnum;

public enum Channel implements WireEnum {
	SMS, EMAIL, WHATSAPP;

	/** Sent to the phone number (SMS, WhatsApp) rather than the email address. */
	public boolean usesPhone() {
		return this != EMAIL;
	}

	@Override
	public String wire() {
		return name().toLowerCase();
	}
}
