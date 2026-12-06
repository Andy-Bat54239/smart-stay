package ga.lephilo.smartstay.access;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import ga.lephilo.smartstay.ApiTestSupport;
import ga.lephilo.smartstay.auth.AppUser;
import ga.lephilo.smartstay.auth.UserStatus;
import jakarta.servlet.http.Cookie;

class AccessControlTest extends ApiTestSupport {

	@Test
	void onlyRolesWithSecurityAccessSeeStaffAccounts() throws Exception {
		mvc.perform(get("/api/staff").cookie(session(user(Role.RECEPTIONIST, false))))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("forbidden"));
		mvc.perform(get("/api/staff").cookie(session(user(Role.GUEST, false))))
			.andExpect(status().isForbidden());
		mvc.perform(get("/api/staff").cookie(session(user(Role.ADMIN, false))))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$[0].role").exists());
	}

	@Test
	void anInvitedStaffMemberActivatesWithTheEmailedCode() throws Exception {
		Cookie admin = session(user(Role.ADMIN, false));
		String email = uniqueEmail("new-staff");
		mvc.perform(postJson("/api/staff", """
				{"name":"Nina Ondo","email":"%s","phone":"+241 07 11 22 33","role":"housekeeping","shift":"morning"}""".formatted(email))
				.cookie(admin))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.status").value("invited"))
			.andExpect(jsonPath("$.mfa").value(true));

		assertThat((String) read(login(email, "Whatever-123"), "$.code")).isEqualTo("invalid-credentials");

		mvc.perform(postJson("/api/auth/activate", """
				{"email":"%s","code":"%s","password":"Nina-pass-2026"}""".formatted(email, lastCode(email))))
			.andExpect(status().isNoContent());

		MvcResult r = login(email, "Nina-pass-2026");
		assertThat((String) read(r, "$.status")).isEqualTo("mfa");
	}

	@Test
	void suspendingSomeoneSignsThemOutEverywhere() throws Exception {
		Cookie admin = session(user(Role.ADMIN, false));
		AppUser marc = user(Role.RECEPTIONIST, false);
		Cookie marcSession = session(marc);
		mvc.perform(get("/api/auth/me").cookie(marcSession)).andExpect(status().isOk());

		mvc.perform(patch("/api/staff/" + marc.getId()).with(csrf()).cookie(admin)
				.contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"suspended\"}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("suspended"));

		mvc.perform(get("/api/auth/me").cookie(marcSession)).andExpect(status().isUnauthorized());
		assertThat((String) read(login(marc.getEmail(), PASSWORD), "$.code")).isEqualTo("account-suspended");
	}

	@Test
	void youCannotSuspendYourself() throws Exception {
		AppUser admin = user(Role.ADMIN, false);
		mvc.perform(patch("/api/staff/" + admin.getId()).with(csrf()).cookie(session(admin))
				.contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"suspended\"}"))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("cannot-change-self"));
		assertThat(users.findById(admin.getId()).orElseThrow().getStatus()).isEqualTo(UserStatus.ACTIVE);
	}

	@Test
	void changingTheMatrixChangesAccessImmediately() throws Exception {
		Cookie admin = session(user(Role.ADMIN, false));
		Cookie finance = session(user(Role.FINANCE, false));
		mvc.perform(get("/api/audit").cookie(finance)).andExpect(status().isForbidden());
		try {
			mvc.perform(put("/api/permissions/finance/security").with(csrf()).cookie(admin)
					.contentType(MediaType.APPLICATION_JSON).content("{\"perm\":\"view\"}"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.finance.security").value("view"));
			mvc.perform(get("/api/audit").cookie(finance)).andExpect(status().isOk());
			mvc.perform(postJson("/api/staff", "{}").cookie(finance)).andExpect(status().isForbidden());
		}
		finally {
			mvc.perform(put("/api/permissions/finance/security").with(csrf()).cookie(admin)
					.contentType(MediaType.APPLICATION_JSON).content("{\"perm\":\"none\"}"))
				.andExpect(status().isOk());
		}
		mvc.perform(get("/api/audit").cookie(finance)).andExpect(status().isForbidden());
	}

	@Test
	void adminsAlwaysKeepSecurityAccess() throws Exception {
		mvc.perform(put("/api/permissions/admin/security").with(csrf()).cookie(session(user(Role.ADMIN, false)))
				.contentType(MediaType.APPLICATION_JSON).content("{\"perm\":\"view\"}"))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("locked-permission"));
	}

	@Test
	void theAuditLogFiltersByCategory() throws Exception {
		Cookie admin = session(user(Role.ADMIN, false));
		MvcResult r = mvc.perform(get("/api/audit").param("cat", "auth").param("size", "20").cookie(admin))
			.andExpect(status().isOk())
			.andReturn();
		java.util.List<String> cats = read(r, "$.items[*].cat");
		assertThat(cats).isNotEmpty().allMatch("auth"::equals);
	}
}
