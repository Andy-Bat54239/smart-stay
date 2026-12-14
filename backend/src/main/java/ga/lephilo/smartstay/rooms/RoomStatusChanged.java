package ga.lephilo.smartstay.rooms;

import java.util.UUID;

/**
 * Published (synchronously, inside the transaction) whenever a room's status changes, whoever
 * changed it: the room map, a check-in or check-out, a room move. Housekeeping tasks follow it.
 */
public record RoomStatusChanged(UUID roomId, RoomStatus before, RoomStatus after) {
}
