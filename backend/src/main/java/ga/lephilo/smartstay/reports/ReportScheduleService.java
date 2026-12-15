package ga.lephilo.smartstay.reports;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import ga.lephilo.smartstay.access.Module;
import ga.lephilo.smartstay.access.Perm;
import ga.lephilo.smartstay.access.PermissionService;
import ga.lephilo.smartstay.audit.AuditCat;
import ga.lephilo.smartstay.audit.AuditService;
import ga.lephilo.smartstay.audit.AuditService.Text;
import ga.lephilo.smartstay.audit.Risk;
import ga.lephilo.smartstay.auth.AppUser;
import ga.lephilo.smartstay.auth.AppUserRepository;
import ga.lephilo.smartstay.auth.Lang;
import ga.lephilo.smartstay.auth.SessionUser;
import ga.lephilo.smartstay.auth.UserStatus;
import ga.lephilo.smartstay.automations.AutomationService;
import ga.lephilo.smartstay.common.ApiException;
import ga.lephilo.smartstay.common.HotelClock;
import ga.lephilo.smartstay.events.Live;
import ga.lephilo.smartstay.events.Topic;
import ga.lephilo.smartstay.messaging.EmailSender.Attachment;
import ga.lephilo.smartstay.messaging.NotificationService;
import ga.lephilo.smartstay.messaging.Template;

/**
 * Reports emailed on a schedule to staff accounts. Managers and administrators set them up; a report
 * only reaches recipients who are still active staff allowed to view reports when it is sent.
 */
@Service
public class ReportScheduleService {

	private static final Logger log = LoggerFactory.getLogger(ReportScheduleService.class);

	public record Recipient(UUID id, String name, String email) {
	}

	/** {@code time} is "HH:mm" hotel time; {@code recipients} keeps accounts that can no longer receive it, flagged. */
	public record ScheduleDto(UUID id, String name, ReportKind report, Frequency frequency, String time, ExportFormat format, boolean active,
			List<RecipientDto> recipients, Instant nextRunAt, Instant lastRunAt, Integer lastSent, Integer lastFailed, String createdBy) {
	}

	public record RecipientDto(UUID id, String name, String email, boolean eligible) {
	}

	/** Create (all fields) or update (only those given). */
	public record ScheduleRequest(String name, ReportKind report, Frequency frequency, String time, ExportFormat format, Boolean active,
			List<UUID> recipients) {
	}

	private static final DateTimeFormatter HM = DateTimeFormatter.ofPattern("HH:mm");

	private final ReportScheduleRepository schedules;
	private final AppUserRepository users;
	private final PermissionService permissions;
	private final ReportExports exports;
	private final NotificationService notifications;
	private final AuditService audit;
	private final HotelClock clock;
	private final Live live;
	private final TransactionTemplate tx;

	public ReportScheduleService(ReportScheduleRepository schedules, AppUserRepository users, PermissionService permissions, ReportExports exports,
			NotificationService notifications, AuditService audit, HotelClock clock, Live live, TransactionTemplate tx) {
		this.schedules = schedules;
		this.users = users;
		this.permissions = permissions;
		this.exports = exports;
		this.notifications = notifications;
		this.audit = audit;
		this.clock = clock;
		this.live = live;
		this.tx = tx;
	}

	// ── Set-up ───────────────────────────────────────────────────────────────

	@Transactional(readOnly = true)
	public List<ScheduleDto> list() {
		return schedules.findAllByOrderByCreatedAt().stream().map(this::toDto).toList();
	}

	/** Who a report can be sent to: active staff whose role can view reports, with an email. */
	@Transactional(readOnly = true)
	public List<Recipient> recipients() {
		return users.findByRoleNotOrderByName(ga.lephilo.smartstay.access.Role.GUEST).stream()
				.filter(this::eligible)
				.map(u -> new Recipient(u.getId(), u.getName(), u.getEmail()))
				.toList();
	}

	@Transactional
	public ScheduleDto create(ScheduleRequest req) {
		SessionUser me = AutomationService.requireManager();
		if (req.report() == null || req.frequency() == null || req.format() == null) {
			throw ApiException.badRequest("schedule-incomplete", "Choose the report, how often and the format");
		}
		ReportSchedule s = new ReportSchedule(name(req.name()), schedulable(req.report()), req.frequency(), time(req.time()), req.format(),
				recipientIds(req.recipients()), me.id(), me.name());
		if (req.active() != null) {
			s.setActive(req.active());
		}
		s.setNextRunAt(next(s));
		schedules.save(s);
		audit.record(AuditCat.SETTINGS, "report-schedule.create", s.getId().toString(),
				new Text("Scheduled report “" + s.getName() + "” created (" + describe(s, Lang.EN) + ")",
						"Rapport programmé « " + s.getName() + " » créé (" + describe(s, Lang.FR) + ")"), Risk.LOW);
		live.changed(Topic.REPORTS);
		return toDto(s);
	}

	@Transactional
	public ScheduleDto update(UUID id, ScheduleRequest req) {
		AutomationService.requireManager();
		ReportSchedule s = find(id);
		if (req.name() != null) {
			s.setName(name(req.name()));
		}
		if (req.report() != null) {
			s.setReport(schedulable(req.report()));
		}
		if (req.frequency() != null) {
			s.setFrequency(req.frequency());
		}
		if (req.time() != null) {
			s.setSendAt(time(req.time()));
		}
		if (req.format() != null) {
			s.setFormat(req.format());
		}
		if (req.recipients() != null) {
			s.setRecipients(recipientIds(req.recipients()));
		}
		boolean resumed = req.active() != null && req.active() && !s.isActive();
		if (req.active() != null) {
			s.setActive(req.active());
		}
		if (req.frequency() != null || req.time() != null || resumed) {
			s.setNextRunAt(next(s)); // a resumed schedule doesn't catch up on the runs it missed while paused
		}
		audit.record(AuditCat.SETTINGS, "report-schedule.update", s.getId().toString(),
				new Text("Scheduled report “" + s.getName() + "” " + (s.isActive() ? "updated (" + describe(s, Lang.EN) + ")" : "paused"),
						"Rapport programmé « " + s.getName() + " » " + (s.isActive() ? "modifié (" + describe(s, Lang.FR) + ")" : "suspendu")),
				Risk.LOW);
		live.changed(Topic.REPORTS);
		return toDto(s);
	}

	@Transactional
	public void delete(UUID id) {
		AutomationService.requireManager();
		ReportSchedule s = find(id);
		schedules.delete(s);
		audit.record(AuditCat.SETTINGS, "report-schedule.delete", id.toString(),
				new Text("Scheduled report “" + s.getName() + "” deleted", "Rapport programmé « " + s.getName() + " » supprimé"), Risk.LOW);
		live.changed(Topic.REPORTS);
	}

	// ── Sending ──────────────────────────────────────────────────────────────

	/**
	 * Sends every schedule that is due (each run once, even with two passes at a time). A run the server
	 * missed is sent once, late, for the period it should have covered; the next run is the next one after now.
	 */
	public int sendDue(Instant now) {
		int runs = 0;
		for (ReportSchedule s : schedules.findDue(now)) {
			Instant due = s.getNextRunAt();
			Instant next = s.getFrequency().nextAfter(now.atZone(clock.zone()), s.getSendAt()).toInstant();
			Integer claimed = tx.execute(st -> schedules.claim(s.getId(), due, next));
			if (claimed != null && claimed == 1) {
				run(s.getId(), due.atZone(clock.zone()).toLocalDate(), now);
				runs++;
			}
		}
		return runs;
	}

	/** One run: the file in each recipient's language, one email each. */
	void run(UUID id, LocalDate day, Instant now) {
		ReportSchedule s = schedules.findById(id).orElse(null);
		if (s == null) {
			return;
		}
		LocalDate[] period = s.getFrequency().period(s.getReport(), day);
		List<AppUser> to = users.findAllById(s.getRecipients()).stream().filter(this::eligible).toList();
		Map<Lang, Attachment> files = new EnumMap<>(Lang.class);
		int sent = 0;
		int failed = 0;
		for (AppUser u : to) {
			Lang lang = u.getLang() == null ? Lang.EN : u.getLang();
			try {
				Attachment file = files.computeIfAbsent(lang, l -> {
					ReportExports.Export e = exports.file(s.getReport(), period[0], period[1], null, null, s.getFormat(), l);
					return new Attachment(e.fileName(), e.mediaType(), e.bytes());
				});
				Map<String, String> vars = new HashMap<>();
				vars.put("name", u.getName());
				vars.put("schedule", s.getName());
				vars.put("report", s.getReport().title(lang));
				vars.put("period", ReportDocuments.period(period[0], period[1], lang));
				vars.put("file", file.fileName());
				notifications.send(u.getEmail(), lang, Template.REPORT, vars, null, List.of(file));
				sent++;
			}
			catch (RuntimeException ex) {
				log.warn("Scheduled report {} not sent to {}", s.getName(), u.getEmail(), ex);
				failed++;
			}
		}
		int ok = sent;
		int ko = failed;
		tx.executeWithoutResult(st -> {
			schedules.findById(id).ifPresent(x -> x.ran(now, ok, ko));
			String en = ReportDocuments.period(period[0], period[1], Lang.EN);
			String fr = ReportDocuments.period(period[0], period[1], Lang.FR);
			audit.recordSystem(AuditCat.BILLING, "report.scheduled", id.toString(),
					new Text("Scheduled report “" + s.getName() + "” (" + en + ") emailed to " + ok + " staff" + (ko > 0 ? ", " + ko + " failed" : ""),
							"Rapport programmé « " + s.getName() + " » (" + fr + ") envoyé à " + ok + " membre(s) du personnel"
									+ (ko > 0 ? ", " + ko + " échec(s)" : "")),
					Risk.LOW);
			live.changed(Topic.REPORTS);
		});
	}

	// ── Helpers ──────────────────────────────────────────────────────────────

	private boolean eligible(AppUser u) {
		return u.getRole().isStaff() && u.getStatus() == UserStatus.ACTIVE && u.getEmail() != null && !u.getEmail().isBlank()
				&& permissions.allows(u.getId(), u.getRole(), Module.REPORTS, Perm.VIEW);
	}

	private Set<UUID> recipientIds(List<UUID> ids) {
		if (ids == null || ids.isEmpty()) {
			throw ApiException.badRequest("recipients-required", "Choose at least one recipient");
		}
		Set<UUID> wanted = new LinkedHashSet<>(ids);
		List<AppUser> found = users.findAllById(wanted);
		if (found.size() != wanted.size() || !found.stream().allMatch(this::eligible)) {
			throw ApiException.badRequest("invalid-recipient", "Reports go to active staff who can view reports");
		}
		return wanted;
	}

	private static String name(String name) {
		if (name == null || name.isBlank()) {
			throw ApiException.badRequest("schedule-name-required", "Give the schedule a name");
		}
		return name.strip();
	}

	private static ReportKind schedulable(ReportKind kind) {
		if (!kind.schedulable()) {
			throw ApiException.badRequest("invalid-report", "The report builder can't be scheduled");
		}
		return kind;
	}

	private static LocalTime time(String time) {
		if (time == null) {
			throw ApiException.badRequest("invalid-time", "Choose the time to send it");
		}
		try {
			return LocalTime.parse(time, HM);
		}
		catch (DateTimeParseException ex) {
			throw ApiException.badRequest("invalid-time", "Use a time like 08:00");
		}
	}

	private Instant next(ReportSchedule s) {
		return s.getFrequency().nextAfter(ZonedDateTime.now(clock.zone()), s.getSendAt()).toInstant();
	}

	private ReportSchedule find(UUID id) {
		return schedules.findById(id).orElseThrow(() -> ApiException.notFound("Schedule"));
	}

	private static String describe(ReportSchedule s, Lang lang) {
		String t = s.getSendAt().format(HM);
		String when = switch (s.getFrequency()) {
			case DAILY -> lang == Lang.FR ? "chaque jour à " + t : "daily at " + t;
			case WEEKLY -> lang == Lang.FR ? "le lundi à " + t : "Mondays at " + t;
			case MONTHLY -> lang == Lang.FR ? "le 1er du mois à " + t : "1st of the month at " + t;
		};
		return s.getReport().title(lang) + ", " + when + ", " + s.getFormat().wire().toUpperCase() + ", " + s.getRecipients().size()
				+ (lang == Lang.FR ? " destinataire(s)" : " recipient(s)");
	}

	private ScheduleDto toDto(ReportSchedule s) {
		Map<UUID, AppUser> byId = new HashMap<>();
		users.findAllById(s.getRecipients()).forEach(u -> byId.put(u.getId(), u));
		List<RecipientDto> to = s.getRecipients().stream()
				.filter(byId::containsKey)
				.map(byId::get)
				.map(u -> new RecipientDto(u.getId(), u.getName(), u.getEmail(), eligible(u)))
				.toList();
		return new ScheduleDto(s.getId(), s.getName(), s.getReport(), s.getFrequency(), s.getSendAt().format(HM), s.getFormat(), s.isActive(), to,
				s.isActive() ? s.getNextRunAt() : null, s.getLastRunAt(), s.getLastSent(), s.getLastFailed(), s.getCreatedByName());
	}
}
