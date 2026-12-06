package ga.lephilo.smartstay.guests;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MvcResult;

import ga.lephilo.smartstay.ApiTestSupport;
import ga.lephilo.smartstay.access.Role;
import ga.lephilo.smartstay.audit.AuditEntryRepository;
import ga.lephilo.smartstay.audit.Risk;
import jakarta.servlet.http.Cookie;

class GuestDirectoryTest extends ApiTestSupport {

	@Autowired
	AuditEntryRepository audit;

	@Test
	void idNumbersAreMaskedUntilAnAuditedReveal() throws Exception {
		Cookie desk = session(user(Role.RECEPTIONIST, false));
		Guest g = guestRecord("Paul Obame");
		g.setIdType(IdType.PASSPORT);
		g.setIdNumber("CM9876543");
		guests.save(g);

		mvc.perform(get("/api/guests/" + g.getId()).cookie(desk))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.idNumber").value("••••543"))
			.andExpect(jsonPath("$.idType").value("Passport"));
		mvc.perform(postJson("/api/guests/" + g.getId() + "/reveal-id", "").cookie(desk))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.idNumber").value("CM9876543"));
		assertThat(audit.findAll()).anyMatch(e -> "guest.reveal-id".equals(e.getAction()) && g.getId().toString().equals(e.getTarget()));
	}

	@Test
	void walkInsCanBeRegisteredSearchedAndBlacklisted() throws Exception {
		Cookie desk = session(user(Role.RECEPTIONIST, false));
		String name = "Zéphyrin " + System.nanoTime();
		MvcResult created = mvc.perform(postJson("/api/guests", """
				{"name":"%s","phone":"+241 06 44 55 66","nationality":"Congo","preferences":["Quiet room"]}""".formatted(name)).cookie(desk))
			.andExpect(status().isCreated())
			.andReturn();
		String id = read(created, "$.id");

		mvc.perform(get("/api/guests").param("q", name.substring(0, 12)).cookie(desk))
			.andExpect(jsonPath("$[0].name").value(name));

		mvc.perform(postJson("/api/guests/" + id + "/blacklist", "{\"reason\":\"Damaged room\"}").cookie(desk))
			.andExpect(jsonPath("$.blacklisted.reason").value("Damaged room"));
		assertThat(audit.findAll()).anyMatch(e -> "guest.blacklist".equals(e.getAction()) && e.getRisk() == Risk.MEDIUM);
	}

	@Test
	void theCsvExportIsAuditedAndSafeForSpreadsheets() throws Exception {
		Cookie manager = session(user(Role.MANAGER, false));
		guests.save(new Guest("=HYPERLINK(\"http://x\")", null, null, "Gabon"));
		MvcResult r = mvc.perform(get("/api/guests/export.csv").cookie(manager)).andExpect(status().isOk()).andReturn();
		String csv = new String(r.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
		assertThat(csv).startsWith("﻿name,email").contains("\"'=HYPERLINK(\"\"http://x\"\")\"");
		assertThat(audit.findAll()).anyMatch(e -> "guest.export".equals(e.getAction()));
	}

	@Test
	void guestsAndHousekeepingCannotOpenTheDirectory() throws Exception {
		mvc.perform(get("/api/guests").cookie(session(user(Role.GUEST, false)))).andExpect(status().isForbidden());
		mvc.perform(get("/api/guests").cookie(session(user(Role.HOUSEKEEPING, false)))).andExpect(status().isForbidden());
	}

	@Test
	void aGuestReadsTheirOwnProfile() throws Exception {
		var me = user(Role.GUEST, false);
		mvc.perform(get("/api/me/guest").cookie(session(me)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.id").value(me.getGuestId().toString()));
	}
}
