package ga.lephilo.smartstay.security;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ga.lephilo.smartstay.audit.AuditCat;
import ga.lephilo.smartstay.audit.AuditService;
import ga.lephilo.smartstay.audit.AuditService.Text;
import ga.lephilo.smartstay.audit.Risk;
import ga.lephilo.smartstay.auth.CurrentUser;
import ga.lephilo.smartstay.common.ApiException;
import ga.lephilo.smartstay.events.Live;
import ga.lephilo.smartstay.events.Topic;

/** Reads (cached) and changes the security settings; a new timeout also applies to sessions already open. */
@Service
public class SecuritySettingsService {

	private final JdbcClient jdbc;
	private final AuditService audit;
	private final Live live;
	private final AtomicReference<SecuritySettings> cache = new AtomicReference<>();

	public SecuritySettingsService(JdbcClient jdbc, AuditService audit, Live live) {
		this.jdbc = jdbc;
		this.audit = audit;
		this.live = live;
	}

	public SecuritySettings current() {
		SecuritySettings s = cache.get();
		if (s == null) {
			s = jdbc.sql("SELECT * FROM security_setting WHERE id = 1")
				.query((rs, i) -> new SecuritySettings(rs.getInt("session_timeout_min"), rs.getInt("lock_after"),
						rs.getInt("guest_retention_months"), rs.getBoolean("anonymise_guests"), rs.getInt("chat_retention_months"),
						rs.getBoolean("new_device_alerts"), rs.getString("updated_by"),
						rs.getObject("updated_at", java.time.OffsetDateTime.class) == null ? null
								: rs.getObject("updated_at", java.time.OffsetDateTime.class).toInstant()))
				.single();
			cache.set(s);
		}
		return s;
	}

	@Transactional
	public SecuritySettings update(SecuritySettings.Update u) {
		if (!SecuritySettings.TIMEOUTS.contains(u.sessionTimeoutMin()) || !SecuritySettings.LOCKS.contains(u.lockAfter())
				|| !SecuritySettings.GUEST_MONTHS.contains(u.guestRetentionMonths())
				|| !SecuritySettings.CHAT_MONTHS.contains(u.chatRetentionMonths())) {
			throw ApiException.badRequest("invalid-setting", "Pick one of the values offered");
		}
		SecuritySettings before = current();
		List<String> en = new ArrayList<>();
		List<String> fr = new ArrayList<>();
		diff(en, fr, "idle timeout", "expiration", before.sessionTimeoutMin() + " min", u.sessionTimeoutMin() + " min");
		diff(en, fr, "lock after", "blocage après", String.valueOf(before.lockAfter()), String.valueOf(u.lockAfter()));
		diff(en, fr, "guest profiles", "profils clients", before.guestRetentionMonths() + " months", u.guestRetentionMonths() + " months");
		diff(en, fr, "anonymise guests", "anonymiser", onOff(before.anonymiseGuests()), onOff(u.anonymiseGuests()));
		diff(en, fr, "chats", "conversations", before.chatRetentionMonths() + " months", u.chatRetentionMonths() + " months");
		diff(en, fr, "new-device alerts", "alertes nouvel appareil", onOff(before.newDeviceAlerts()), onOff(u.newDeviceAlerts()));
		if (en.isEmpty()) {
			return before;
		}
		jdbc.sql("""
				UPDATE security_setting SET session_timeout_min = ?, lock_after = ?, guest_retention_months = ?, anonymise_guests = ?,
				  chat_retention_months = ?, new_device_alerts = ?, updated_by = ?, updated_at = now() WHERE id = 1""")
			.params(u.sessionTimeoutMin(), u.lockAfter(), u.guestRetentionMonths(), u.anonymiseGuests(), u.chatRetentionMonths(),
					u.newDeviceAlerts(), CurrentUser.require().name())
			.update();
		if (before.sessionTimeoutMin() != u.sessionTimeoutMin()) {
			applyTimeout(u.sessionTimeoutMin());
		}
		cache.set(null);
		audit.record(AuditCat.SETTINGS, "security.settings", null,
				new Text("Security settings: " + String.join(", ", en), "Paramètres de sécurité : " + String.join(", ", fr)), Risk.MEDIUM);
		live.changed(Topic.SECURITY);
		return current();
	}

	/** Open sessions follow the new idle timeout (ones idle for longer end at their next request). */
	private void applyTimeout(int minutes) {
		int seconds = minutes * 60;
		jdbc.sql("UPDATE SPRING_SESSION SET MAX_INACTIVE_INTERVAL = ?, EXPIRY_TIME = LAST_ACCESS_TIME + ?::bigint * 1000")
			.params(seconds, seconds)
			.update();
		// the request's own session is written back at its end: give it the new timeout too
		if (org.springframework.web.context.request.RequestContextHolder.getRequestAttributes()
				instanceof org.springframework.web.context.request.ServletRequestAttributes a && a.getRequest().getSession(false) != null) {
			a.getRequest().getSession(false).setMaxInactiveInterval(seconds);
		}
	}

	/** Forget the cached row (after a seeder changed it directly). */
	public void refresh() {
		cache.set(null);
	}

	private static void diff(List<String> en, List<String> fr, String nameEn, String nameFr, String a, String b) {
		if (!a.equals(b)) {
			en.add(nameEn + " " + a + " → " + b);
			fr.add(nameFr + " " + fr(a) + " → " + fr(b));
		}
	}

	private static String onOff(boolean b) {
		return b ? "on" : "off";
	}

	private static String fr(String v) {
		return switch (v) {
			case "on" -> "oui";
			case "off" -> "non";
			default -> v.replace("months", "mois");
		};
	}
}
