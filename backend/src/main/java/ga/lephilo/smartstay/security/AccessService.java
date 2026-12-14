package ga.lephilo.smartstay.security;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ga.lephilo.smartstay.access.Module;
import ga.lephilo.smartstay.access.Perm;
import ga.lephilo.smartstay.access.PermissionService;
import ga.lephilo.smartstay.access.Role;
import ga.lephilo.smartstay.audit.AuditCat;
import ga.lephilo.smartstay.audit.AuditService;
import ga.lephilo.smartstay.audit.AuditService.Text;
import ga.lephilo.smartstay.audit.Risk;
import ga.lephilo.smartstay.auth.CurrentUser;
import ga.lephilo.smartstay.auth.SessionUser;
import ga.lephilo.smartstay.common.ApiException;
import ga.lephilo.smartstay.common.HotelClock;
import ga.lephilo.smartstay.events.Live;
import ga.lephilo.smartstay.events.Topic;
import ga.lephilo.smartstay.notifications.NoticeKind;
import ga.lephilo.smartstay.notifications.NoticeService;

/**
 * Access requests (staff asking for more than their role gives) and the personal grants an admin approves. A grant
 * raises one person's access to one module until the end of its last day (hotel time), or until revoked; the role's
 * matrix never changes. Nobody can ask for, or be granted, the Security module.
 */
@Service
public class AccessService {

	public record NewRequest(@NotBlank String module, @NotBlank String level, @NotBlank @Size(max = 200) String reason, LocalDate until) {
	}

	public record Approve(LocalDate until) {
	}

	public record Deny(@Size(max = 200) String note) {
	}

	/** Frontend {@code AccessRequest}; {@code roleLevel} is what the person's role gives today. */
	public record RequestDto(UUID id, UUID userId, String name, String role, String module, String level, String roleLevel, String reason,
			LocalDate until, String status, Instant createdAt, String decidedBy, Instant decidedAt, String note) {
	}

	/** Frontend {@code AccessGrant}. */
	public record GrantDto(UUID id, UUID userId, String name, String role, String module, String level, LocalDate until, String grantedBy,
			Instant createdAt) {
	}

	private static final Map<Module, String[]> LABELS = Map.ofEntries(
			Map.entry(Module.DASHBOARD, new String[] { "Dashboard", "Tableau de bord" }),
			Map.entry(Module.RESERVATIONS, new String[] { "Reservations", "Réservations" }),
			Map.entry(Module.ROOMS, new String[] { "Rooms", "Chambres" }),
			Map.entry(Module.GUESTS, new String[] { "Guests", "Clients" }),
			Map.entry(Module.HOUSEKEEPING, new String[] { "Housekeeping", "Ménage" }),
			Map.entry(Module.BILLING, new String[] { "Billing", "Facturation" }),
			Map.entry(Module.FORECASTING, new String[] { "Forecasting", "Prévisions" }),
			Map.entry(Module.REPORTS, new String[] { "Reports", "Rapports" }),
			Map.entry(Module.ASSISTANT, new String[] { "Assistant", "Assistant" }),
			Map.entry(Module.NOTIFICATIONS, new String[] { "Notifications", "Notifications" }),
			Map.entry(Module.SECURITY, new String[] { "Security", "Sécurité" }));
	private static final DateTimeFormatter EN = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH);
	private static final DateTimeFormatter FR = DateTimeFormatter.ofPattern("EEE d MMM", Locale.FRENCH);

	private final JdbcClient jdbc;
	private final PermissionService permissions;
	private final AuditService audit;
	private final NoticeService notices;
	private final Live live;
	private final HotelClock clock;

	public AccessService(JdbcClient jdbc, PermissionService permissions, AuditService audit, NoticeService notices, Live live, HotelClock clock) {
		this.jdbc = jdbc;
		this.permissions = permissions;
		this.audit = audit;
		this.notices = notices;
		this.live = live;
		this.clock = clock;
	}

	// ── Asking ───────────────────────────────────────────────────────────────

	@Transactional
	public RequestDto ask(NewRequest r) {
		SessionUser me = CurrentUser.require();
		if (!me.role().isStaff()) {
			throw new ApiException(HttpStatus.FORBIDDEN, "forbidden", "Only staff can ask for access");
		}
		Module module = module(r.module());
		Perm level = level(r.level());
		if (module == Module.SECURITY) {
			throw ApiException.badRequest("cannot-request-security", "Access to Security is given by role only");
		}
		if (permissions.allows(me, module, level)) {
			throw new ApiException(HttpStatus.CONFLICT, "already-allowed", "You already have this access");
		}
		if (r.until() != null && r.until().isBefore(clock.today())) {
			throw ApiException.badRequest("invalid-request", "The end date can't be in the past");
		}
		boolean pending = jdbc.sql("SELECT EXISTS (SELECT 1 FROM access_request WHERE user_id = ? AND module = ? AND status = 'PENDING')")
			.params(me.id(), module.name()).query(Boolean.class).single();
		if (pending) {
			throw new ApiException(HttpStatus.CONFLICT, "request-exists", "You already asked for this module: wait for the answer or withdraw it");
		}
		UUID id = jdbc.sql("INSERT INTO access_request (user_id, module, level, reason, until) VALUES (?, ?, ?, ?, ?) RETURNING id")
			.params(me.id(), module.name(), level.name(), r.reason().trim(), r.until())
			.query(UUID.class).single();
		String what = label(module, level, r.until(), false);
		String whatFr = label(module, level, r.until(), true);
		audit.record(AuditCat.USER, "access.request", id.toString(),
				new Text("Asked for " + what + ": " + r.reason().trim(), "Demande d’accès " + whatFr + " : " + r.reason().trim()), null);
		notices.post(NoticeKind.SYSTEM, NoticeService.ADMINS, false, me.name() + " asks for " + what,
				me.name() + " demande l’accès " + whatFr, "/security");
		live.changed(Topic.SECURITY);
		return request(id);
	}

	@Transactional(readOnly = true)
	public List<RequestDto> mine() {
		return requests("r.user_id = ?", CurrentUser.require().id());
	}

	@Transactional
	public void withdraw(UUID id) {
		int n = jdbc.sql("UPDATE access_request SET status = 'WITHDRAWN', decided_at = now() WHERE id = ? AND user_id = ? AND status = 'PENDING'")
			.params(id, CurrentUser.require().id()).update();
		if (n == 0) {
			throw new ApiException(HttpStatus.NOT_FOUND, "not-found", "No pending request of yours with this id");
		}
		live.changed(Topic.SECURITY);
	}

	// ── Deciding (admins) ────────────────────────────────────────────────────

	@Transactional(readOnly = true)
	public List<RequestDto> list(String status) {
		if (status == null || status.isBlank()) {
			return requests("true");
		}
		return requests("r.status = ?", status.trim().toUpperCase());
	}

	@Transactional
	public GrantDto approve(UUID id, Approve body) {
		RequestDto r = pending(id);
		LocalDate until = body == null ? null : body.until();
		if (until != null && until.isBefore(clock.today())) {
			throw ApiException.badRequest("invalid-request", "The end date can't be in the past");
		}
		String by = CurrentUser.require().name();
		UUID grantId = jdbc.sql("INSERT INTO access_grant (user_id, module, level, until, granted_by, request_id) VALUES (?, ?, ?, ?, ?, ?) RETURNING id")
			.params(r.userId(), r.module().toUpperCase(), r.level().toUpperCase(), until, by, id)
			.query(UUID.class).single();
		jdbc.sql("UPDATE access_request SET status = 'APPROVED', decided_by = ?, decided_at = now() WHERE id = ?").params(by, id).update();
		permissions.grantsChanged(r.userId());
		Module module = Module.valueOf(r.module().toUpperCase());
		Perm level = Perm.valueOf(r.level().toUpperCase());
		audit.record(AuditCat.USER, "access.grant", r.userId().toString(),
				new Text("Gave " + r.name() + " " + label(module, level, until, false) + " (asked: " + r.reason() + ")",
						"Accès " + label(module, level, until, true) + " accordé à " + r.name() + " (demande : " + r.reason() + ")"), Risk.MEDIUM);
		notices.postTo(r.userId(), NoticeKind.SYSTEM, false, "Your request was approved: " + label(module, level, until, false),
				"Votre demande est acceptée : accès " + label(module, level, until, true), "/" + module.wire());
		live.permissions(r.userId());
		live.changed(Topic.SECURITY);
		return grants("g.id = ?", grantId).getFirst();
	}

	@Transactional
	public void deny(UUID id, Deny body) {
		RequestDto r = pending(id);
		String note = body == null || body.note() == null || body.note().isBlank() ? null : body.note().trim();
		jdbc.sql("UPDATE access_request SET status = 'DENIED', decided_by = ?, decided_at = now(), note = ? WHERE id = ?")
			.params(CurrentUser.require().name(), note, id).update();
		Module module = Module.valueOf(r.module().toUpperCase());
		Perm level = Perm.valueOf(r.level().toUpperCase());
		audit.record(AuditCat.USER, "access.deny", r.userId().toString(),
				new Text("Refused " + r.name() + " " + label(module, level, r.until(), false) + (note == null ? "" : " (" + note + ")"),
						"Accès " + label(module, level, r.until(), true) + " refusé à " + r.name() + (note == null ? "" : " (" + note + ")")), Risk.MEDIUM);
		notices.postTo(r.userId(), NoticeKind.SYSTEM, false,
				"Your request for " + label(module, level, null, false) + " was refused" + (note == null ? "" : ": " + note),
				"Votre demande d’accès " + label(module, level, null, true) + " est refusée" + (note == null ? "" : " : " + note), null);
		live.changed(Topic.SECURITY);
	}

	@Transactional(readOnly = true)
	public List<GrantDto> activeGrants() {
		return grants("g.revoked_at IS NULL AND (g.until IS NULL OR g.until >= ?)", clock.today());
	}

	@Transactional
	public void revoke(UUID grantId) {
		GrantDto g = grants("g.id = ? AND g.revoked_at IS NULL", grantId).stream().findFirst()
			.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not-found", "No active grant with this id"));
		jdbc.sql("UPDATE access_grant SET revoked_by = ?, revoked_at = now() WHERE id = ?").params(CurrentUser.require().name(), grantId).update();
		permissions.grantsChanged(g.userId());
		Module module = Module.valueOf(g.module().toUpperCase());
		Perm level = Perm.valueOf(g.level().toUpperCase());
		audit.record(AuditCat.USER, "access.revoke", g.userId().toString(),
				new Text("Took back " + g.name() + "'s " + label(module, level, null, false), "Accès " + label(module, level, null, true) + " retiré à " + g.name()),
				Risk.MEDIUM);
		notices.postTo(g.userId(), NoticeKind.SYSTEM, false, "Your extra access to " + label(module, level, null, false) + " was removed",
				"Votre accès supplémentaire " + label(module, level, null, true) + " a été retiré", null);
		live.permissions(g.userId());
		live.changed(Topic.SECURITY);
	}

	/** Tells people whose grant ended yesterday or before (access itself stops by date, without this job). */
	@Transactional
	public int endExpired() {
		record Ended(UUID id, UUID userId, String module, String level) {
		}
		List<Ended> ended = jdbc.sql("""
				UPDATE access_grant SET ended_notified = true
				WHERE revoked_at IS NULL AND NOT ended_notified AND until < ? RETURNING id, user_id, module, level""")
			.param(clock.today())
			.query((rs, i) -> new Ended(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4)))
			.list();
		for (Ended e : ended) {
			Module module = Module.valueOf(e.module());
			Perm level = Perm.valueOf(e.level());
			permissions.grantsChanged(e.userId());
			notices.postTo(e.userId(), NoticeKind.SYSTEM, false, "Your extra access to " + label(module, level, null, false) + " has ended",
					"Votre accès supplémentaire " + label(module, level, null, true) + " est terminé", null);
			live.permissions(e.userId());
		}
		if (!ended.isEmpty()) {
			live.changed(Topic.SECURITY);
		}
		return ended.size();
	}

	// ── Helpers ──────────────────────────────────────────────────────────────

	private RequestDto pending(UUID id) {
		RequestDto r = request(id);
		if (!"pending".equals(r.status())) {
			throw new ApiException(HttpStatus.CONFLICT, "request-decided", "This request was already answered");
		}
		return r;
	}

	private RequestDto request(UUID id) {
		return requests("r.id = ?", id).stream().findFirst()
			.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not-found", "No access request with this id"));
	}

	private List<RequestDto> requests(String where, Object... params) {
		return jdbc.sql("""
				SELECT r.*, u.name, u.role FROM access_request r JOIN app_user u ON u.id = r.user_id
				WHERE %s ORDER BY r.created_at DESC LIMIT 200""".formatted(where))
			.params(params)
			.query((rs, i) -> {
				Role role = Role.valueOf(rs.getString("role"));
				Module module = Module.valueOf(rs.getString("module"));
				return new RequestDto(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class), rs.getString("name"), role.wire(),
						module.wire(), rs.getString("level").toLowerCase(), permissions.get(role, module).wire(), rs.getString("reason"),
						rs.getObject("until", LocalDate.class), rs.getString("status").toLowerCase(), instant(rs.getObject("created_at", OffsetDateTime.class)),
						rs.getString("decided_by"), instant(rs.getObject("decided_at", OffsetDateTime.class)), rs.getString("note"));
			})
			.list();
	}

	private List<GrantDto> grants(String where, Object... params) {
		return jdbc.sql("""
				SELECT g.*, u.name, u.role FROM access_grant g JOIN app_user u ON u.id = g.user_id
				WHERE %s ORDER BY g.created_at DESC""".formatted(where))
			.params(params)
			.query((rs, i) -> new GrantDto(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class), rs.getString("name"),
					Role.valueOf(rs.getString("role")).wire(), Module.valueOf(rs.getString("module")).wire(), rs.getString("level").toLowerCase(),
					rs.getObject("until", LocalDate.class), rs.getString("granted_by"), instant(rs.getObject("created_at", OffsetDateTime.class))))
			.list();
	}

	/** "Billing (edit) until Sun 14 Dec" / "Facturation (modification) jusqu’au dim. 14 déc.". */
	private static String label(Module m, Perm p, LocalDate until, boolean fr) {
		String name = LABELS.get(m)[fr ? 1 : 0];
		String level = fr ? (p == Perm.EDIT ? "modification" : "lecture") : (p == Perm.EDIT ? "edit" : "view");
		String s = name + " (" + level + ")";
		if (until != null) {
			s += fr ? " jusqu’au " + FR.format(until) : " until " + EN.format(until);
		}
		return s;
	}

	private static Module module(String wire) {
		try {
			return Module.valueOf(wire.trim().toUpperCase());
		}
		catch (IllegalArgumentException ex) {
			throw ApiException.badRequest("invalid-request", "Unknown module " + wire);
		}
	}

	private static Perm level(String wire) {
		Perm p;
		try {
			p = Perm.valueOf(wire.trim().toUpperCase());
		}
		catch (IllegalArgumentException ex) {
			throw ApiException.badRequest("invalid-request", "Ask for view or edit");
		}
		if (p == Perm.NONE) {
			throw ApiException.badRequest("invalid-request", "Ask for view or edit");
		}
		return p;
	}

	private static Instant instant(OffsetDateTime t) {
		return t == null ? null : t.toInstant();
	}

}
