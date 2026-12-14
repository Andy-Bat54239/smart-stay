package ga.lephilo.smartstay.guests;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

import ga.lephilo.smartstay.common.DataCipher;

/** Guest ID numbers are encrypted in the database (AES-256-GCM, {@link DataCipher}). */
@Converter
public class IdNumberConverter implements AttributeConverter<String, String> {

	@Override
	public String convertToDatabaseColumn(String plain) {
		return DataCipher.get().encrypt(plain);
	}

	@Override
	public String convertToEntityAttribute(String stored) {
		return DataCipher.get().decrypt(stored);
	}
}
