package ga.lephilo.smartstay.reports;

import java.time.LocalDate;
import java.util.UUID;

import ga.lephilo.smartstay.reservations.BookingChannel;
import ga.lephilo.smartstay.rooms.RoomType;

/**
 * One line of what reports add up, for one booking on one day: a night sold ({@code night}, with its
 * share of room revenue), services charged that day, or the booking itself on its arrival day
 * ({@code booking}, with the stay's length).
 */
record Fact(LocalDate day, UUID reservationId, BookingChannel channel, RoomType roomType, String nationality, int stayNights,
		boolean night, double room, long services, boolean booking) {
}
