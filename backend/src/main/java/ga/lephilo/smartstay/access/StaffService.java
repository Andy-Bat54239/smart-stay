package ga.lephilo.smartstay.access;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ga.lephilo.smartstay.access.StaffDtos.CreateStaff;
import ga.lephilo.smartstay.access.StaffDtos.Staff;
import ga.lephilo.smartstay.access.StaffDtos.UpdateStaff;
import ga.lephilo.smartstay.audit.AuditCat;
import ga.lephilo.smartstay.audit.AuditService;
import ga.lephilo.smartstay.audit.AuditService.Text;
import ga.lephilo.smartstay.audit.Risk;
import ga.lephilo.smartstay.auth.AppUser;
import ga.lephilo.smartstay.auth.AppUserRepository;
import ga.lephilo.smartstay.auth.CurrentUser;
import ga.lephilo.smartstay.auth.OtpPurpose;
import ga.lephilo.smartstay.auth.OtpService;
import ga.lephilo.smartstay.auth.SessionRevoker;
import ga.lephilo.smartstay.auth.UserStatus;
import ga.lephilo.smartstay.common.ApiException;
import ga.lephilo.smartstay.messaging.Channel;

/** Staff accounts (Security → Staff). Staff are never self-registered: an admin invites them. */
@Service
public class StaffService {

	private final AppUserRepository users;
	private final OtpService otp;
	private final AuditService audit;
	private final SessionRevoker revoker;

	public StaffService(AppUserRepository users, OtpService otp, AuditService audit, SessionRevoker revoker) {
		this.users = users;
		this.otp = otp;
		this.audit = audit;
		this.revoker = revoker;
	}

	@Transactional(readOnly = true)
	public List<Staff> list() {
		return users.findByRoleNotOrderByName(Role.GUEST).stream().map(Staff::of).toList();
	}

	/** Creates an invited account and emails an activation code. */
	@Transactional
	public Staff create(CreateStaff r) {
		if (!r.role().isStaff()) {
			throw ApiException.badRequest("invalid-role", "Guests sign up themselves; choose a staff role");
		}
		if (users.findByEmail(r.email().trim()).isPresent()) {
			throw ApiException.conflict("email-taken", "An account already exists with this email");
		}
		AppUser u = new AppUser(r.name().trim(), r.email(), blankToNull(r.phone()), r.role(), UserStatus.INVITED);
		u.setShift(r.shift());
		u.setMfaEnabled(r.mfa() == null || r.mfa());
		u = users.save(u);
		otp.issue(u, OtpPurpose.INVITE, Channel.EMAIL, false);
		audit.record(AuditCat.USER, "user.create", u.getId().toString(),
				new Text("Created staff account " + u.getEmail() + " (" + u.getRole().wire() + ")",
						"Compte " + u.getEmail() + " créé (" + u.getRole().wire() + ")"), null);
		return Staff.of(u);
	}

	@Transactional
	public Staff update(UUID id, UpdateStaff r) {
		AppUser u = staff(id);
		boolean self = CurrentUser.require().id().equals(id);
		List<String> changes = new ArrayList<>();
		boolean risky = false;
		boolean revoke = false;

		if (r.role() != null && r.role() != u.getRole()) {
			if (!r.role().isStaff()) {
				throw ApiException.badRequest("invalid-role", "Choose a staff role");
			}
			if (self) {
				throw ApiException.badRequest("cannot-change-self", "You can't change your own role");
			}
			requireAnotherAdmin(u);
			u.setRole(r.role());
			changes.add("role=" + r.role().wire());
			risky = revoke = true;
		}
		if (r.status() != null && r.status() != u.getStatus()) {
			if (r.status() != UserStatus.ACTIVE && r.status() != UserStatus.SUSPENDED) {
				throw ApiException.badRequest("invalid-status", "An account can only be made active or suspended");
			}
			if (u.getStatus() == UserStatus.INVITED) {
				throw ApiException.badRequest("invalid-status", "This person hasn't activated their account yet");
			}
			if (self) {
				throw ApiException.badRequest("cannot-change-self", "You can't suspend your own account");
			}
			if (r.status() == UserStatus.SUSPENDED) {
				requireAnotherAdmin(u);
				risky = revoke = true;
			}
			u.setStatus(r.status());
			changes.add("status=" + r.status().wire());
		}
		if (r.shift() != null && r.shift() != u.getShift()) {
			u.setShift(r.shift());
			changes.add("shift=" + r.shift().wire());
		}
		if (r.mfa() != null && r.mfa() != u.isMfaEnabled()) {
			u.setMfaEnabled(r.mfa());
			changes.add("mfa=" + r.mfa());
			risky |= !r.mfa();
		}
		if (r.phone() != null && !r.phone().equals(u.getPhone())) {
			u.setPhone(blankToNull(r.phone()));
			changes.add("phone");
		}
		if (changes.isEmpty()) {
			return Staff.of(u);
		}
		if (revoke) {
			revoker.revokeAll(u.getId());
		}
		String what = String.join(", ", changes);
		audit.record(AuditCat.USER, "user.update", u.getId().toString(),
				new Text("Updated " + u.getEmail() + ": " + what + (revoke ? " (sessions revoked)" : ""),
						u.getEmail() + " modifié : " + what + (revoke ? " (sessions révoquées)" : "")), risky ? Risk.MEDIUM : null);
		return Staff.of(u);
	}

	/** Sends a new activation code to someone who hasn't activated their account. */
	@Transactional
	public void reinvite(UUID id) {
		AppUser u = staff(id);
		if (u.getStatus() != UserStatus.INVITED) {
			throw ApiException.badRequest("invalid-status", "This account is already activated");
		}
		otp.issue(u, OtpPurpose.INVITE, Channel.EMAIL, false);
		audit.record(AuditCat.USER, "user.reinvite", u.getId().toString(),
				new Text("Re-sent invitation to " + u.getEmail(), "Invitation renvoyée à " + u.getEmail()), null);
	}

	@Transactional
	public int revokeSessions(UUID id) {
		AppUser u = staff(id);
		int n = revoker.revokeAll(u.getId());
		audit.record(AuditCat.AUTH, "auth.revoke", u.getId().toString(),
				new Text("Revoked " + n + " session(s) of " + u.getName(), n + " session(s) de " + u.getName() + " révoquée(s)"), null);
		return n;
	}

	private AppUser staff(UUID id) {
		return users.findById(id).filter(u -> u.getRole().isStaff()).orElseThrow(() -> ApiException.notFound("Staff account"));
	}

	/** Never leave the auberge without an active administrator. */
	private void requireAnotherAdmin(AppUser u) {
		if (u.getRole() == Role.ADMIN && u.getStatus() == UserStatus.ACTIVE
				&& users.countByRoleAndStatus(Role.ADMIN, UserStatus.ACTIVE) <= 1) {
			throw ApiException.conflict("last-admin", "Keep at least one active administrator");
		}
	}

	private static String blankToNull(String s) {
		return s == null || s.isBlank() ? null : s.trim();
	}
}
