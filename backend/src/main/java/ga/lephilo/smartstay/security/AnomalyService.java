package ga.lephilo.smartstay.security;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;

import ga.lephilo.smartstay.access.Role;
import ga.lephilo.smartstay.audit.AuditCat;
import ga.lephilo.smartstay.audit.AuditService;
import ga.lephilo.smartstay.audit.AuditService.Recorded;
import ga.lephilo.smartstay.audit.AuditService.Text;
import ga.lephilo.smartstay.auth.CurrentUser;
import ga.lephilo.smartstay.common.ApiException;
import ga.lephilo.smartstay.common.HotelClock;
import ga.lephilo.smartstay.events.Live;
import ga.lephilo.smartstay.events.Topic;
import ga.lephilo.smartstay.notifications.NoticeKind;
import ga.lephilo.smartstay.notifications.NoticeService;

/**
 * Fixed rules over the audit log that raise alerts for admins. Each rule fires once per person and window
 * ({@code security_alert.dedup_key}); thresholds are {@code smartstay.security.*} (demo values, to confirm).
 */
@Service
public class AnomalyService {

	public enum Kind {
		MFA_CODES, LOCKED, NIGHT_SIGN_IN, NEW_DEVICE, GUEST_EXPORT, ID_REVEALS, DISCOUNTS, REFUNDS, BACKUP
	}

	/** Frontend {@code SecurityAlert}. */
	public record Alert(UUID id, String kind, UUID userId, String userName, String en, String fr, Instant at, String status,
			String handledBy, Instant handledAt, String note) {
	}

	public record Expected(String note) {
	}

	private final JdbcClient jdbc;
	private final NoticeService notices;
	private final Live live;
	private final AuditService audit;
	private final HotelClock hotel;
	private final int mfaCodes;
	private final int reveals;
	private final int discounts;
	private final int refunds;
	private final int nightUntil;
	private final int exportFrom;
	private final int exportUntil;
	private volatile Clock clock = Clock.systemUTC();

	public AnomalyService(JdbcClient jdbc, NoticeService notices, Live live, AuditService audit, HotelClock hotel,
			@Value("${smartstay.security.mfa-codes:3}") int mfaCodes,
			@Value("${smartstay.security.id-reveals-per-hour:5}") int reveals,
			@Value("${smartstay.security.discounts-per-day:5}") int discounts,
			@Value("${smartstay.security.refunds-per-day:3}") int refunds,
			@Value("${smartstay.security.night-until:5}") int nightUntil,
			@Value("${smartstay.security.export-from:7}") int exportFrom,
			@Value("${smartstay.security.export-until:21}") int exportUntil) {
		this.jdbc = jdbc;
		this.notices = notices;
		this.live = live;
		this.audit = audit;
		this.hotel = hotel;
		this.mfaCodes = mfaCodes;
		this.reveals = reveals;
		this.discounts = discounts;
		this.refunds = refunds;
		this.nightUntil = nightUntil;
		this.exportFrom = exportFrom;
		this.exportUntil = exportUntil;
	}

	/** Tests move the time of day (night sign-ins, exports out of hours). */
	public void useClock(Clock clock) {
		this.clock = clock == null ? Clock.systemUTC() : clock;
	}

	/** Raises an alert unless the same key was raised before; posts a notice to admins when new. */
	@Transactional(propagation = Propagation.REQUIRED)
	public boolean raise(Kind kind, UUID userId, String userName, String key, String en, String fr) {
		int n = jdbc.sql("""
				INSERT INTO security_alert (kind, user_id, user_name, en, fr, dedup_key) VALUES (?, ?, ?, ?, ?, ?)
				ON CONFLICT (dedup_key) DO NOTHING""")
			.params(kind.name(), userId, userName, en, fr, key)
			.update();
		if (n == 0) {
			return false;
		}
		notices.post(NoticeKind.SYSTEM, NoticeService.ADMINS, true, "Security alert: " + en, "Alerte de sécurité : " + fr, "/security?tab=settings");
		live.changed(Topic.SECURITY);
		return true;
	}

	@TransactionalEventListener(fallbackExecution = true)
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	void onAudit(Recorded e) {
		ZonedDateTime now = ZonedDateTime.now(clock).withZoneSameInstant(hotel.zone());
		LocalDate day = now.toLocalDate();
		Instant dayStart = day.atStartOfDay(hotel.zone()).toInstant();
		String hour = day + "T" + now.getHour();
		switch (e.action()) {
			case "auth.mfa-wrong", "auth.mfa-failed" -> {
				UUID uid = uuid(e.target());
				if (uid != null && ("auth.mfa-failed".equals(e.action()) || countTarget(e.action(), e.target(), Instant.now().minus(Duration.ofMinutes(15))) >= mfaCodes)) {
					String name = nameOf(uid);
					raise(Kind.MFA_CODES, uid, name, "mfa:" + uid + ":" + hour, "Several wrong sign-in codes for " + name,
							"Plusieurs codes de connexion erronés pour " + name);
				}
			}
			case "auth.locked" -> {
				UUID uid = uuid(e.target());
				String name = uid == null ? "an account" : nameOf(uid);
				raise(Kind.LOCKED, uid, name, "locked:" + e.target() + ":" + e.at().toEpochMilli(), name + " locked after wrong passwords",
						name + " bloqué après des mots de passe erronés");
			}
			case "auth.login" -> {
				if (isStaff(e.role()) && now.getHour() < nightUntil) {
					raise(Kind.NIGHT_SIGN_IN, e.actorId(), e.actor(), "night:" + e.actorId() + ":" + day,
							e.actor() + " signed in at night (" + hhmm(now) + ")", e.actor() + " s’est connecté(e) la nuit (" + hhmm(now) + ")");
				}
			}
			case "guest.export" -> {
				if (now.getHour() < exportFrom || now.getHour() >= exportUntil) {
					raise(Kind.GUEST_EXPORT, e.actorId(), e.actor(), "export-hours:" + e.actorId() + ":" + day,
							e.actor() + " exported the guest list out of hours (" + hhmm(now) + ")",
							e.actor() + " a exporté la liste clients hors horaires (" + hhmm(now) + ")");
				}
				else if (countActor(e.action(), e.actorId(), dayStart) >= 2) {
					raise(Kind.GUEST_EXPORT, e.actorId(), e.actor(), "export-twice:" + e.actorId() + ":" + day,
							e.actor() + " exported the guest list twice today", e.actor() + " a exporté la liste clients deux fois aujourd’hui");
				}
			}
			case "guest.reveal-id" -> {
				if (countActor(e.action(), e.actorId(), Instant.now().minus(Duration.ofHours(1))) > reveals) {
					raise(Kind.ID_REVEALS, e.actorId(), e.actor(), "reveals:" + e.actorId() + ":" + hour,
							e.actor() + " revealed more than " + reveals + " ID numbers in an hour",
							e.actor() + " a affiché plus de " + reveals + " numéros de pièce en une heure");
				}
			}
			case "billing.discount" -> {
				if (countActor(e.action(), e.actorId(), dayStart) >= discounts) {
					raise(Kind.DISCOUNTS, e.actorId(), e.actor(), "discounts:" + e.actorId() + ":" + day,
							e.actor() + " gave " + discounts + " discounts today", e.actor() + " a accordé " + discounts + " remises aujourd’hui");
				}
			}
			case "billing.refund" -> {
				if (countActor(e.action(), e.actorId(), dayStart) >= refunds) {
					raise(Kind.REFUNDS, e.actorId(), e.actor(), "refunds:" + e.actorId() + ":" + day,
							e.actor() + " made " + refunds + " refunds today", e.actor() + " a fait " + refunds + " remboursements aujourd’hui");
				}
			}
			default -> { }
		}
	}

	@Transactional(readOnly = true)
	public List<Alert> list(String status) {
		String s = status == null || status.isBlank() ? null : status.trim().toUpperCase();
		return jdbc.sql("""
				SELECT * FROM security_alert WHERE (CAST(? AS TEXT) IS NULL OR status = ?) ORDER BY at DESC LIMIT 100""")
			.params(s, s)
			.query((rs, i) -> new Alert(rs.getObject("id", UUID.class), rs.getString("kind").toLowerCase().replace('_', '-'),
					rs.getObject("user_id", UUID.class), rs.getString("user_name"), rs.getString("en"), rs.getString("fr"),
					rs.getObject("at", OffsetDateTime.class).toInstant(), rs.getString("status").toLowerCase(), rs.getString("handled_by"),
					rs.getObject("handled_at", OffsetDateTime.class) == null ? null : rs.getObject("handled_at", OffsetDateTime.class).toInstant(),
					rs.getString("note")))
			.list();
	}

	@Transactional
	public void expected(UUID id, String note) {
		String n = note == null || note.isBlank() ? null : note.trim();
		if (n != null && n.length() > 200) {
			throw ApiException.badRequest("invalid-note", "Keep the note under 200 characters");
		}
		String en = jdbc.sql("""
				UPDATE security_alert SET status = 'EXPECTED', handled_by = ?, handled_at = now(), note = ?
				WHERE id = ? AND status = 'OPEN' RETURNING en""")
			.params(CurrentUser.require().name(), n, id)
			.query(String.class).optional()
			.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not-found", "No open alert with this id"));
		audit.record(AuditCat.AUTH, "security.alert.expected", id.toString(),
				new Text("Marked an alert as expected: " + en + (n == null ? "" : " (" + n + ")"),
						"Alerte marquée comme prévue : " + en + (n == null ? "" : " (" + n + ")")), null);
		live.changed(Topic.SECURITY);
	}

	private long countActor(String action, UUID actorId, Instant since) {
		if (actorId == null) {
			return 0;
		}
		return jdbc.sql("SELECT count(*) FROM audit_entry WHERE action = ? AND actor_id = ? AND at >= ?")
			.params(action, actorId, OffsetDateTime.ofInstant(since, java.time.ZoneOffset.UTC)).query(Long.class).single();
	}

	private long countTarget(String action, String target, Instant since) {
		return jdbc.sql("SELECT count(*) FROM audit_entry WHERE action = ? AND target = ? AND at >= ?")
			.params(action, target, OffsetDateTime.ofInstant(since, java.time.ZoneOffset.UTC)).query(Long.class).single();
	}

	private String nameOf(UUID userId) {
		return jdbc.sql("SELECT name FROM app_user WHERE id = ?").param(userId).query(String.class).optional().orElse("an account");
	}

	private static boolean isStaff(String roleWire) {
		try {
			return Role.valueOf(roleWire.toUpperCase()).isStaff();
		}
		catch (RuntimeException ex) {
			return false;
		}
	}

	private static UUID uuid(String s) {
		try {
			return s == null ? null : UUID.fromString(s);
		}
		catch (IllegalArgumentException ex) {
			return null;
		}
	}

	private static String hhmm(ZonedDateTime t) {
		return "%02d:%02d".formatted(t.getHour(), t.getMinute());
	}
}
