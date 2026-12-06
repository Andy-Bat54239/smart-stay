package ga.lephilo.smartstay.common;

import com.fasterxml.jackson.annotation.JsonValue;

/**
 * An enum whose JSON / query-string form is the lower-case value the frontend uses
 * ({@code checked-in}, {@code guest-data}…). {@link JsonValue} also drives deserialisation.
 */
public interface WireEnum {

	@JsonValue
	String wire();

	static <E extends Enum<E> & WireEnum> E parse(Class<E> type, String value) {
		for (E e : type.getEnumConstants()) {
			if (e.wire().equals(value)) {
				return e;
			}
		}
		throw ApiException.badRequest("invalid-value", "Unknown " + type.getSimpleName() + ": " + value);
	}
}
