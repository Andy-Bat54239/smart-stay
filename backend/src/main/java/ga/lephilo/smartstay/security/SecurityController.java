package ga.lephilo.smartstay.security;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import ga.lephilo.smartstay.access.Module;
import ga.lephilo.smartstay.access.Perm;
import ga.lephilo.smartstay.access.RequiresPermission;
import ga.lephilo.smartstay.backups.BackupService;
import ga.lephilo.smartstay.common.DataCipher;

/** Security → settings: the enforced settings, signed-in devices, anomaly alerts and the protection status. */
@RestController
@RequestMapping("/api/security")
@RequiresPermission(module = Module.SECURITY)
public class SecurityController {

	/**
	 * Facts for the page's indicators: only what is true today.
	 *
	 * @param plainIdNumbers ID numbers still in plain text (0 once the startup encryptor ran)
	 * @param devKey         the fixed development key is in use (set SMARTSTAY_DATA_KEY before going live)
	 * @param httpsCookie    the session cookie is marked Secure (the API is served over HTTPS)
	 * @param backups        ok, stale, failed or none ({@link BackupService.Overview#state()})
	 * @param backupsRunning the backup service's heartbeat is recent
	 */
	public record Status(String passwords, int bcryptCost, String idNumbers, boolean devKey, long plainIdNumbers, String cardData,
			boolean httpsCookie, String backups, boolean backupsRunning, Instant lastBackupAt, long staffWithoutMfa) {
	}

	private final SecuritySettingsService settings;
	private final RetentionService retention;
	private final DeviceSessions devices;
	private final AnomalyService anomalies;
	private final DataCipher cipher;
	private final JdbcClient jdbc;
	private final boolean secureCookie;
	private final BackupService backups;

	public SecurityController(SecuritySettingsService settings, RetentionService retention, DeviceSessions devices, AnomalyService anomalies,
			DataCipher cipher, JdbcClient jdbc, @Value("${smartstay.session.secure-cookie:false}") boolean secureCookie, BackupService backups) {
		this.backups = backups;
		this.settings = settings;
		this.retention = retention;
		this.devices = devices;
		this.anomalies = anomalies;
		this.cipher = cipher;
		this.jdbc = jdbc;
		this.secureCookie = secureCookie;
	}

	@GetMapping("/settings")
	public SecuritySettings.View settings() {
		return new SecuritySettings.View(settings.current(), retention.due());
	}

	@PutMapping("/settings")
	@RequiresPermission(module = Module.SECURITY, level = Perm.EDIT)
	public SecuritySettings.View update(@Valid @RequestBody SecuritySettings.Update body) {
		return new SecuritySettings.View(settings.update(body), retention.due());
	}

	@GetMapping("/sessions")
	public List<DeviceSessions.DeviceSession> sessions() {
		return devices.list();
	}

	@DeleteMapping("/sessions/{id}")
	@RequiresPermission(module = Module.SECURITY, level = Perm.EDIT)
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void revoke(@PathVariable UUID id) {
		devices.revoke(id);
	}

	@GetMapping("/alerts")
	public List<AnomalyService.Alert> alerts(@RequestParam(required = false) String status) {
		return anomalies.list(status);
	}

	@PostMapping("/alerts/{id}/expected")
	@RequiresPermission(module = Module.SECURITY, level = Perm.EDIT)
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void expected(@PathVariable UUID id, @RequestBody(required = false) AnomalyService.Expected body) {
		anomalies.expected(id, body == null ? null : body.note());
	}

	@GetMapping("/status")
	public Status status() {
		long plain = jdbc.sql("SELECT count(*) FROM guest WHERE id_number IS NOT NULL AND id_number NOT LIKE 'v1:%'").query(Long.class).single();
		long noMfa = jdbc.sql("SELECT count(*) FROM app_user WHERE role <> 'GUEST' AND status = 'ACTIVE' AND NOT mfa_enabled")
			.query(Long.class).single();
		BackupService.Overview b = backups.overview();
		return new Status("bcrypt", 10, "AES-256-GCM", cipher.devKey(), plain, "none", secureCookie, b.state(), b.running(),
				b.lastSuccess() == null ? null : b.lastSuccess().at(), noMfa);
	}

	@GetMapping("/backups")
	public BackupService.Overview backups() {
		return backups.overview();
	}

	@PostMapping("/backups/run")
	@RequiresPermission(module = Module.SECURITY, level = Perm.EDIT)
	@ResponseStatus(HttpStatus.ACCEPTED)
	public void backUpNow() {
		backups.requestNow();
	}
}
