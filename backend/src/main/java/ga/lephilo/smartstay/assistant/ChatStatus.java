package ga.lephilo.smartstay.assistant;

import ga.lephilo.smartstay.common.WireEnum;

/**
 * Who answers a conversation: Philo ({@code ai}), nobody yet because the person asked for the reception
 * ({@code waiting}), a staff member who took it over ({@code staff}), or nobody because it was closed. While
 * {@code waiting} or {@code staff}, Philo stays quiet.
 */
public enum ChatStatus implements WireEnum {
	AI, WAITING, STAFF, CLOSED;

	@Override
	public String wire() {
		return name().toLowerCase();
	}
}
