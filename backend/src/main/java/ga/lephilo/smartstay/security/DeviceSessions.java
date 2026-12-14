package ga.lephilo.smartstay.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import ga.lephilo.smartstay.access.Role;
import ga.lephilo.smartstay.audit.AuditCat;
import ga.lephilo.smartstay.audit.AuditService;
import ga.lephilo.smartstay.audit.AuditService.Text;
import ga.lephilo.smartstay.audit.Risk;
import ga.lephilo.smartstay.auth.AppUser;
import ga.lephilo.smartstay.common.ApiException;
import ga.lephilo.smartstay.events.Live;
import ga.lephilo.smartstay.events.LiveHub;
import ga.lephilo.smartstay.events.Topic;

/**
 * The devices people are signed in on: each sign-in records its session's device, and admins see staff sessions
 * and can end one. The id shown is Spring Session's primary id, never the cookie value.
 */
@Service
public class DeviceSessions {

	/** Frontend {@code DeviceSession}. */
	public record DeviceSession(UUID id, UUID userId, String name, Role role, String device, String ip, Instant signedInAt,
			Instant lastActive, boolean current) {
	}

	private final JdbcClient jdbc;
	private final SecuritySettingsService settings;
	private final AnomalyService anomalies;
	private final FindByIndexNameSessionRepository<? extends Session> sessions;
	private final LiveHub hub;
	private final Live live;
	private final AuditService audit;

	public DeviceSessions(JdbcClient jdbc, SecuritySettingsService settings, AnomalyService anomalies,
			FindByIndexNameSessionRepository<? extends Session> sessions, LiveHub hub, Live live, AuditService audit) {
		this.jdbc = jdbc;
		this.settings = settings;
		this.anomalies = anomalies;
		this.sessions = sessions;
		this.hub = hub;
		this.live = live;
		this.audit = audit;
	}

	/** At sign-in, once the session exists: its idle timeout, its device, and the new-device rule. */
	@Transactional(propagation = Propagation.REQUIRED)
	public void started(AppUser user, HttpServletRequest req) {
		HttpSession session = req.getSession();
		session.setMaxInactiveInterval(settings.current().sessionTimeoutMin() * 60);
		String ua = trim(req.getHeader("User-Agent"), 400);
		String ip = req.getRemoteAddr();
		long before = jdbc.sql("SELECT count(*) FROM user_session WHERE user_id = ?").param(user.getId()).query(Long.class).single();
		long known = jdbc.sql("""
				SELECT count(*) FROM user_session WHERE user_id = ? AND ip IS NOT DISTINCT FROM ? AND user_agent IS NOT DISTINCT FROM ?
				  AND created_at > now() - interval '90 days'""")
			.params(user.getId(), ip, ua).query(Long.class).single();
		String device = device(ua);
		jdbc.sql("INSERT INTO user_session (session_id, user_id, ip, user_agent, device) VALUES (?, ?, ?, ?, ?) ON CONFLICT (session_id) DO NOTHING")
			.params(session.getId(), user.getId(), ip, ua, device)
			.update();
		if (user.getRole().isStaff() && before > 0 && known == 0 && settings.current().newDeviceAlerts()) {
			anomalies.raise(AnomalyService.Kind.NEW_DEVICE, user.getId(), user.getName(),
					"device:" + user.getId() + ":" + sha(ip + "|" + ua) + ":" + java.time.LocalDate.now(),
					user.getName() + " signed in from a new device (" + device + ", " + ip + ")",
					user.getName() + " s’est connecté(e) depuis un nouvel appareil (" + device + ", " + ip + ")");
		}
		live.changed(Topic.SECURITY);
	}

	/** Staff sessions still open, most recently active first. */
	@Transactional(readOnly = true)
	public List<DeviceSession> list() {
		String mine = currentSessionId();
		return jdbc.sql("""
				SELECT s.PRIMARY_ID, s.SESSION_ID, s.LAST_ACCESS_TIME, us.user_id, u.name, u.role, us.device, us.ip, us.created_at
				FROM SPRING_SESSION s
				JOIN user_session us ON us.session_id = s.SESSION_ID
				JOIN app_user u ON u.id = us.user_id
				WHERE u.role <> 'GUEST' AND s.EXPIRY_TIME > ?
				ORDER BY s.LAST_ACCESS_TIME DESC""")
			.param(System.currentTimeMillis())
			.query((rs, i) -> new DeviceSession(UUID.fromString(rs.getString("PRIMARY_ID")), rs.getObject("user_id", UUID.class),
					rs.getString("name"), Role.valueOf(rs.getString("role")), rs.getString("device"), rs.getString("ip"),
					rs.getObject("created_at", OffsetDateTime.class).toInstant(), Instant.ofEpochMilli(rs.getLong("LAST_ACCESS_TIME")),
					rs.getString("SESSION_ID").equals(mine)))
			.list();
	}

	/** Ends one session (signs that device out). Not your own: sign out instead. */
	@Transactional
	public void revoke(UUID id) {
		record Target(String sessionId, UUID userId, String name, String device) {
		}
		Target t = jdbc.sql("""
				SELECT s.SESSION_ID, us.user_id, u.name, us.device FROM SPRING_SESSION s
				JOIN user_session us ON us.session_id = s.SESSION_ID JOIN app_user u ON u.id = us.user_id
				WHERE s.PRIMARY_ID = ? AND u.role <> 'GUEST'""")
			.param(id.toString())
			.query((rs, i) -> new Target(rs.getString(1), rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4)))
			.optional()
			.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not-found", "This session has already ended"));
		if (t.sessionId().equals(currentSessionId())) {
			throw ApiException.badRequest("own-session", "This is your own session: sign out instead");
		}
		sessions.deleteById(t.sessionId());
		hub.disconnect(t.userId());
		audit.record(AuditCat.AUTH, "auth.revoke-session", t.userId().toString(),
				new Text("Signed " + t.name() + " out of " + t.device(), "Session de " + t.name() + " fermée (" + t.device() + ")"), Risk.MEDIUM);
		live.changed(Topic.SECURITY);
	}

	/** Forgets devices of sessions that ended more than 90 days ago. */
	@Transactional
	public int cleanUp() {
		return jdbc.sql("""
				DELETE FROM user_session us WHERE created_at < now() - interval '90 days'
				  AND NOT EXISTS (SELECT 1 FROM SPRING_SESSION s WHERE s.SESSION_ID = us.session_id)""")
			.update();
	}

	/** "Chrome · macOS", "Safari · iPhone"… from the User-Agent header. */
	static String device(String ua) {
		if (ua == null || ua.isBlank()) {
			return "Unknown device";
		}
		String browser = ua.contains("Edg/") ? "Edge"
				: ua.contains("OPR/") ? "Opera"
				: ua.contains("Firefox/") || ua.contains("FxiOS/") ? "Firefox"
				: ua.contains("Chrome/") || ua.contains("CriOS/") ? "Chrome"
				: ua.contains("Safari/") ? "Safari"
				: ua.startsWith("curl/") ? "curl"
				: "Browser";
		String os = ua.contains("iPhone") ? "iPhone"
				: ua.contains("iPad") ? "iPad"
				: ua.contains("Android") ? "Android"
				: ua.contains("Windows") ? "Windows"
				: ua.contains("Mac OS X") || ua.contains("Macintosh") ? "macOS"
				: ua.contains("Linux") ? "Linux"
				: null;
		return os == null ? browser : browser + " · " + os;
	}

	private static String currentSessionId() {
		if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes a) {
			HttpSession s = a.getRequest().getSession(false);
			return s == null ? null : s.getId();
		}
		return null;
	}

	private static String trim(String s, int max) {
		return s == null ? null : s.length() > max ? s.substring(0, max) : s;
	}

	private static String sha(String s) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8))).substring(0, 16);
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}
}
