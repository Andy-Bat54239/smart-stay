package ga.lephilo.smartstay.backups;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import ga.lephilo.smartstay.audit.AuditCat;
import ga.lephilo.smartstay.audit.AuditService;
import ga.lephilo.smartstay.audit.AuditService.Text;
import ga.lephilo.smartstay.audit.Risk;
import ga.lephilo.smartstay.common.ApiException;
import ga.lephilo.smartstay.common.HotelClock;
import ga.lephilo.smartstay.security.AnomalyService;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads what the docker compose {@code backup} service ({@code backup/backup.sh}) writes into the backups folder:
 * {@code status.json} (heartbeat, last attempt, last success, second copy) and the dump files. Asks it for an extra
 * backup through the {@code .request} file, and raises an alert when backups stop.
 */
@Service
public class BackupService {

	private static final Logger log = LoggerFactory.getLogger(BackupService.class);
	/** The service writes a heartbeat every 15 s; two minutes without one means it isn't running. */
	private static final Duration HEARTBEAT = Duration.ofMinutes(2);

	/** {@code status.json} as the script writes it. Times carry the hotel offset. */
	record StatusFile(OffsetDateTime heartbeat, String schedule, String timezone, Integer keepDaily, Integer keepWeekly,
			OffsetDateTime nextRun, Boolean busy, AttemptFile lastAttempt, SuccessFile lastSuccess, CopyFile copy) {
	}

	record AttemptFile(OffsetDateTime at, Boolean ok, String error, Boolean manual) {
	}

	record SuccessFile(String file, OffsetDateTime at, Long bytes) {
	}

	record CopyFile(Boolean enabled, String dir, Boolean ok, String error) {
	}

	public record Attempt(Instant at, boolean ok, String error, boolean manual) {
	}

	public record Success(String file, Instant at, long bytes) {
	}

	/** The second folder: {@code ok} is null until a backup was copied since the service started. */
	public record Copy(boolean enabled, String dir, Boolean ok, String error) {
	}

	/** One dump in the folder. {@code kind}: nightly, manual or before-restore; {@code weekly}: kept as a weekly one. */
	public record BackupFile(String name, Instant at, long bytes, String kind, boolean weekly) {
	}

	/**
	 * What Security → settings shows. {@code state}: ok, stale (no success within {@code staleAfter}), failed (the
	 * last attempt or copy failed) or none (no backup yet). {@code running}: the service's heartbeat is recent.
	 */
	public record Overview(String state, boolean running, boolean busy, boolean requested, String schedule, String timezone,
			Instant nextRun, int keepDaily, int keepWeekly, Attempt lastAttempt, Success lastSuccess, Copy copy,
			List<BackupFile> files, Instant heartbeat) {
	}

	private final JsonMapper json;
	private final AuditService audit;
	private final AnomalyService anomalies;
	private final HotelClock hotel;
	private final Duration staleAfter;
	private volatile Path dir;
	private volatile Clock clock = Clock.systemUTC();

	public BackupService(JsonMapper json, AuditService audit, AnomalyService anomalies, HotelClock hotel,
			@Value("${smartstay.backups.dir:../backups}") String dir, @Value("${smartstay.backups.stale-after:26h}") Duration staleAfter) {
		this.json = json;
		this.audit = audit;
		this.anomalies = anomalies;
		this.hotel = hotel;
		this.staleAfter = staleAfter;
		this.dir = Path.of(dir).toAbsolutePath().normalize();
	}

	/** Tests: read another folder. */
	public void useFolder(Path folder) {
		this.dir = folder;
	}

	/** Tests: move time. */
	public void useClock(Clock clock) {
		this.clock = clock == null ? Clock.systemUTC() : clock;
	}

	public Overview overview() {
		Instant now = clock.instant();
		StatusFile s = readStatus();
		boolean running = s != null && s.heartbeat() != null && s.heartbeat().toInstant().isAfter(now.minus(HEARTBEAT));
		Attempt attempt = s == null || s.lastAttempt() == null || s.lastAttempt().at() == null ? null
				: new Attempt(s.lastAttempt().at().toInstant(), Boolean.TRUE.equals(s.lastAttempt().ok()), s.lastAttempt().error(),
						Boolean.TRUE.equals(s.lastAttempt().manual()));
		Success success = s == null || s.lastSuccess() == null || s.lastSuccess().at() == null ? null
				: new Success(s.lastSuccess().file(), s.lastSuccess().at().toInstant(), s.lastSuccess().bytes() == null ? 0 : s.lastSuccess().bytes());
		Copy copy = s == null || s.copy() == null ? new Copy(false, null, null, null)
				: new Copy(Boolean.TRUE.equals(s.copy().enabled()), s.copy().dir(), s.copy().ok(), s.copy().error());
		int keepDaily = s == null || s.keepDaily() == null ? 14 : s.keepDaily();
		int keepWeekly = s == null || s.keepWeekly() == null ? 8 : s.keepWeekly();
		String state;
		if (success == null) {
			state = "none";
		} else if ((attempt != null && !attempt.ok()) || Boolean.FALSE.equals(copy.ok())) {
			state = "failed";
		} else if (success.at().isBefore(now.minus(staleAfter))) {
			state = "stale";
		} else {
			state = "ok";
		}
		return new Overview(state, running, s != null && Boolean.TRUE.equals(s.busy()), Files.exists(dir.resolve(".request")),
				s == null ? null : s.schedule(), s == null ? null : s.timezone(),
				s == null || s.nextRun() == null ? null : s.nextRun().toInstant(), keepDaily, keepWeekly, attempt, success, copy,
				files(keepDaily), s == null || s.heartbeat() == null ? null : s.heartbeat().toInstant());
	}

	/** Security → Back up now: the service picks the request up within 15 s. */
	public void requestNow() {
		Overview o = overview();
		if (!o.running()) {
			throw new ApiException(HttpStatus.CONFLICT, "backup-not-running", "The backup service isn't running");
		}
		if (o.requested() || o.busy()) {
			throw new ApiException(HttpStatus.CONFLICT, "backup-in-progress", "A backup is already being made");
		}
		try {
			Files.writeString(dir.resolve(".request"), clock.instant().toString());
		} catch (IOException e) {
			throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "backup-not-running", "Can't write to the backups folder: " + e.getMessage());
		}
		audit.record(AuditCat.SETTINGS, "backup.run", null,
				new Text("Asked for a database backup now", "Sauvegarde de la base demandée maintenant"), Risk.LOW);
	}

	/** Every 15 minutes: one alert per cause and hotel day when backups stop, fail or can't be copied. */
	public void check() {
		Overview o = overview();
		LocalDate day = hotel.today();
		if (!o.running()) {
			raise("not-running", day, "The backup service isn't running: start it with docker compose up -d",
					"Le service de sauvegarde ne tourne pas : lancez-le avec docker compose up -d");
		}
		if ("none".equals(o.state()) || "stale".equals(o.state())) {
			long hours = staleAfter.toHours();
			raise("stale", day, "No database backup in the last " + hours + " hours", "Aucune sauvegarde de la base depuis " + hours + " heures");
		}
		if (o.lastAttempt() != null && !o.lastAttempt().ok()) {
			raise("failed", day, "The last database backup failed: " + o.lastAttempt().error(),
					"La dernière sauvegarde de la base a échoué : " + o.lastAttempt().error());
		}
		if (Boolean.FALSE.equals(o.copy().ok())) {
			raise("copy", day, "Copying the backup to " + o.copy().dir() + " failed: " + o.copy().error(),
					"La copie de la sauvegarde vers " + o.copy().dir() + " a échoué : " + o.copy().error());
		}
	}

	private void raise(String cause, LocalDate day, String en, String fr) {
		anomalies.raise(AnomalyService.Kind.BACKUP, null, null, "backup:" + cause + ":" + day, en, fr);
	}

	private StatusFile readStatus() {
		Path f = dir.resolve("status.json");
		if (!Files.isRegularFile(f)) {
			return null;
		}
		try {
			return json.readValue(Files.readString(f), StatusFile.class);
		} catch (IOException | RuntimeException e) {
			log.warn("Can't read {}: {}", f, e.getMessage());
			return null;
		}
	}

	private List<BackupFile> files(int keepDaily) {
		if (!Files.isDirectory(dir)) {
			return List.of();
		}
		record Raw(String name, Instant at, long bytes) {
		}
		List<Raw> raw;
		try (Stream<Path> s = Files.list(dir)) {
			raw = s.filter(p -> p.getFileName().toString().matches("smartstay-.*\\.dump"))
				.map(p -> {
					try {
						return new Raw(p.getFileName().toString(), Files.getLastModifiedTime(p).toInstant(), Files.size(p));
					} catch (IOException e) {
						return null;
					}
				})
				.filter(r -> r != null)
				.sorted(Comparator.comparing(Raw::at).reversed())
				.toList();
		} catch (IOException e) {
			return List.of();
		}
		return IntStream.range(0, raw.size()).mapToObj(i -> {
			Raw r = raw.get(i);
			String kind = r.name().contains("-before-restore") ? "before-restore" : r.name().contains("-manual") ? "manual" : "nightly";
			return new BackupFile(r.name(), r.at(), r.bytes(), kind, i >= keepDaily);
		}).toList();
	}
}
