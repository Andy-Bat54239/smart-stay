package ga.lephilo.smartstay.rooms;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import ga.lephilo.smartstay.ApiTestSupport;
import ga.lephilo.smartstay.access.Role;
import jakarta.servlet.http.Cookie;

class RoomStatusTest extends ApiTestSupport {

	private org.springframework.test.web.servlet.ResultActions set(Cookie who, Room room, String status) throws Exception {
		return mvc.perform(patch("/api/rooms/" + room.getId() + "/status").with(csrf()).cookie(who)
				.contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"" + status + "\"}"));
	}

	@Test
	void housekeepingMarksCleanedRoomsReady() throws Exception {
		Room room = room(RoomType.DUO, RoomStatus.DIRTY);
		set(session(user(Role.HOUSEKEEPING, false)), room, "available")
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("available"))
			.andExpect(jsonPath("$.view.fr").value("Jardin"));
	}

	@Test
	void occupiedOnlyComesFromACheckIn() throws Exception {
		Cookie desk = session(user(Role.RECEPTIONIST, false));
		set(desk, room(RoomType.SOLO, RoomStatus.AVAILABLE), "occupied")
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("use-check-in"));
		set(desk, room(RoomType.SOLO, RoomStatus.OCCUPIED), "available")
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("room-occupied"));
	}

	@Test
	void financeAndGuestsCannotSeeRooms() throws Exception {
		mvc.perform(get("/api/rooms").cookie(session(user(Role.FINANCE, false)))).andExpect(status().isForbidden());
		mvc.perform(get("/api/rooms").cookie(session(user(Role.GUEST, false)))).andExpect(status().isForbidden());
	}
}
