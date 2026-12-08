package ga.lephilo.smartstay.broadcasts;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import ga.lephilo.smartstay.access.Role;
import ga.lephilo.smartstay.audit.AuditCat;
import ga.lephilo.smartstay.audit.AuditService;
import ga.lephilo.smartstay.audit.AuditService.Text;
import ga.lephilo.smartstay.audit.Risk;
import ga.lephilo.smartstay.auth.SessionUser;
import ga.lephilo.smartstay.automations.AutomationService;
import ga.lephilo.smartstay.common.ApiException;
import ga.lephilo.smartstay.common.HotelClock;
import ga.lephilo.smartstay.events.Live;
import ga.lephilo.smartstay.events.Topic;
import ga.lephilo.smartstay.guests.Guest;
import ga.lephilo.smartstay.guests.GuestRepository;
import ga.lephilo.smartstay.messaging.Channel;
import ga.lephilo.smartstay.messaging.GuestNotifier;
import ga.lephilo.smartstay.messaging.NotificationService;
import ga.lephilo.smartstay.messaging.Template;
import ga.lephilo.smartstay.notifications.NoticeKind;
import ga.lephilo.smartstay.notifications.NoticeService;

/**
 * Messages to a group of guests, now or at a set time, or a notice to all staff. Each guest gets one
 * message, on the first of the broadcast's channels they accept and have details for, in their language.
 * Promotions need marketing consent ({@link BroadcastKind}).
 */
@Service
public class BroadcastService {

	private static final Logger log = LoggerFactory.getLogger(BroadcastService.class);

	/** Frontend {@code Broadcast}: {@code sent} is the number of recipients, {@code delivered} replaces "opened". */
	public record BroadcastDto(UUID id, Instant at, String title, String body, BroadcastKind kind, Audience audience, List<String> channels,
			BroadcastStatus status, Instant scheduledAt, Instant sentAt, int sent, int delivered, int failed, String by) {
	}

	public record NewBroadcast(String title, String body, BroadcastKind kind, Audience audience, List<Channel> channels, Instant scheduledAt) {
	}

	static final Set<Role> STAFF = EnumSet.of(Role.RECEPTIONIST, Role.HOUSEKEEPING, Role.FINANCE, Role.MANAGER, Role.ADMIN);
	private static final Duration MAX_AHEAD = Duration.ofDays(90);

	private final BroadcastRepository broadcasts;
	private final GuestRepository guests;
	private final GuestNotifier notifier;
	private final NotificationService notifications;
	private final NoticeService notices;
	private final AuditService audit;
	private final Live live;
	private final HotelClock clock;
	private final JdbcClient jdbc;
	private final TransactionTemplate tx;
	private final TaskExecutor background;

	public BroadcastService(BroadcastRepository broadcasts, GuestRepository guests, GuestNotifier notifier, NotificationService notifications,
			NoticeService notices, AuditService audit, Live live, HotelClock clock, JdbcClient jdbc, PlatformTransactionManager txm,
			@Qualifier("applicationTaskExecutor") TaskExecutor background) {
		this.background = background;
		this.broadcasts = broadcasts;
		this.guests = guests;
		this.notifier = notifier;
		this.notifications = notifications;
		this.notices = notices;
		this.audit = audit;
		this.live = live;
		this.clock = clock;
		this.jdbc = jdbc;
		this.tx = new TransactionTemplate(txm);
	}

	public List<BroadcastDto> list() {
		return tx.execute(s -> broadcasts.findTop100ByOrderByCreatedAtDesc().stream().map(BroadcastService::toDto).toList());
	}

	/** How many would receive a broadcast of this kind on these channels, per audience. */
	public Map<Audience, Integer> reach(BroadcastKind kind, List<Channel> channels) {
		List<Channel> order = channels == null || channels.isEmpty() ? List.of(Channel.values()) : channels;
		return tx.execute(s -> {
			Map<Audience, Integer> out = new EnumMap<>(Audience.class);
			for (Audience a : Audience.values()) {
				out.put(a, a == Audience.STAFF ? staffCount() : recipients(a, kind, order).size());
			}
			return out;
		});
	}

	/**
	 * Saves the broadcast. Without a time it starts sending at once, in the background: it comes back
	 * "sending" with the expected number of recipients, and a live update follows when it is sent.
	 * Managers and administrators.
	 */
	public BroadcastDto create(NewBroadcast n) {
		SessionUser me = AutomationService.requireManager();
		String title = n.title() == null ? "" : n.title().strip();
		String body = n.body() == null ? "" : n.body().strip();
		if (title.isEmpty() || body.isEmpty()) {
			throw ApiException.badRequest("broadcast-text-required", "A broadcast needs a title and a message");
		}
		if (title.length() > 120 || body.length() > 1000) {
			throw ApiException.badRequest("broadcast-too-long", "The title is 120 characters at most and the message 1000");
		}
		if (n.audience() == null) {
			throw ApiException.badRequest("invalid-value", "Choose an audience");
		}
		boolean staff = n.audience() == Audience.STAFF;
		BroadcastKind kind = staff || n.kind() == null ? BroadcastKind.NOTICE : n.kind();
		List<String> channels = staff || n.channels() == null ? List.of()
				: new LinkedHashSet<>(n.channels()).stream().map(Channel::name).toList();
		if (!staff && channels.isEmpty()) {
			throw ApiException.badRequest("channels-required", "Choose at least one channel");
		}
		Instant now = Instant.now();
		Instant at = n.scheduledAt();
		if (at != null && at.isBefore(now.minus(Duration.ofMinutes(1)))) {
			throw ApiException.badRequest("schedule-in-past", "Choose a time in the future");
		}
		if (at != null && at.isAfter(now.plus(MAX_AHEAD))) {
			throw ApiException.badRequest("schedule-too-far", "Broadcasts can be scheduled up to 90 days ahead");
		}
		boolean later = at != null && at.isAfter(now);
		Broadcast saved = tx.execute(s -> {
			Broadcast b = new Broadcast(title, body, kind, n.audience(), channels, later ? at : now, me.id(), me.name());
			if (!later) {
				b.sending(n.audience() == Audience.STAFF ? staffCount()
						: recipients(n.audience(), kind, channels.stream().map(Channel::valueOf).toList()).size());
			}
			b = broadcasts.save(b);
			String what = (kind == BroadcastKind.PROMO ? "Promotion" : "Notice") + " “" + title + "” to " + n.audience().wire();
			String quoi = (kind == BroadcastKind.PROMO ? "Promotion" : "Annonce") + " « " + title + " » à " + n.audience().wire();
			audit.record(AuditCat.SETTINGS, later ? "broadcast.schedule" : "broadcast.send", b.getId().toString(),
					later ? new Text(what + " scheduled for " + at, quoi + " programmée pour " + at)
							: new Text("Broadcast sent: " + what, "Diffusion envoyée : " + quoi), kind == BroadcastKind.PROMO ? Risk.LOW : null);
			live.changed(Topic.MESSAGING);
			return b;
		});
		if (!later) {
			background.execute(() -> send(saved.getId()));
		}
		return toDto(saved);
	}

	/** Cancels a broadcast that has not gone out yet. */
	public BroadcastDto cancel(UUID id) {
		AutomationService.requireManager();
		return tx.execute(s -> {
			Broadcast b = broadcasts.findById(id).orElseThrow(() -> ApiException.notFound("Broadcast"));
			if (b.getStatus() != BroadcastStatus.SCHEDULED) {
				throw ApiException.conflict("broadcast-not-scheduled", "This broadcast is already " + b.getStatus().wire());
			}
			b.setStatus(BroadcastStatus.CANCELLED);
			audit.record(AuditCat.SETTINGS, "broadcast.cancel", id.toString(),
					new Text("Scheduled broadcast “" + b.getTitle() + "” cancelled", "Diffusion programmée « " + b.getTitle() + " » annulée"), null);
			live.changed(Topic.MESSAGING);
			return toDto(b);
		});
	}

	/** Sends scheduled broadcasts whose time has come; returns how many were sent. */
	public int sendDue(Instant now) {
		List<UUID> due = tx.execute(s -> broadcasts.findDue(now));
		due.forEach(this::dispatch);
		return due.size();
	}

	/** Sends a scheduled broadcast once: it is taken (SCHEDULED → SENDING) first, so two passes never both send it. */
	void dispatch(UUID id) {
		if (tx.execute(s -> broadcasts.claim(id)) == 1) {
			send(id);
		}
	}

	/** Sends a broadcast that is SENDING. Each message is logged in its own transaction ({@link NotificationService}). */
	private void send(UUID id) {
		Broadcast b = tx.execute(s -> broadcasts.findById(id).orElse(null));
		if (b == null || b.getStatus() != BroadcastStatus.SENDING) {
			return;
		}
		int recipients = 0;
		int delivered = 0;
		int failed = 0;
		if (b.getAudience() == Audience.STAFF) {
			recipients = delivered = tx.execute(s -> {
				notices.post(NoticeKind.SYSTEM, STAFF, false, b.getTitle() + " — " + b.getBody(), b.getTitle() + " — " + b.getBody(), null);
				return staffCount();
			});
		}
		else {
			List<Channel> order = b.getChannels().stream().map(Channel::valueOf).toList();
			List<Guest> to = tx.execute(s -> recipients(b.getAudience(), b.getKind(), order));
			for (Guest g : to) {
				Channel ch = notifier.firstAccepted(g, b.getKind().category(), order);
				if (ch == null) {
					continue;
				}
				recipients++;
				try {
					notifications.send(ch, GuestNotifier.address(g, ch), notifier.lang(g.getId()), Template.BROADCAST,
							Map.of("title", b.getTitle(), "body", b.getBody(), "name", g.getName()), g.getId());
					delivered++;
				}
				catch (RuntimeException ex) {
					failed++;
				}
			}
		}
		int r = recipients;
		int d = delivered;
		int f = failed;
		tx.executeWithoutResult(s -> {
			broadcasts.findById(id).orElseThrow().sent(r, d, f);
			live.changed(Topic.MESSAGING);
		});
		log.info("Broadcast {} sent: {} recipients, {} delivered, {} failed", id, r, d, f);
	}

	/** The guests of an audience who accept this kind of message on one of these channels (and have the details). */
	private List<Guest> recipients(Audience audience, BroadcastKind kind, List<Channel> order) {
		List<UUID> ids = guestIds(audience);
		return guests.findAllById(ids).stream()
				.filter(g -> notifier.firstAccepted(g, kind.category(), order) != null)
				.toList();
	}

	private List<UUID> guestIds(Audience audience) {
		LocalDate today = clock.today();
		String base = "SELECT DISTINCT g.id FROM guest g ";
		var q = switch (audience) {
			case ALL -> jdbc.sql(base + "WHERE g.blacklisted_at IS NULL");
			case PAST -> jdbc.sql(base + "JOIN reservation r ON r.guest_id = g.id WHERE g.blacklisted_at IS NULL"
					+ " AND r.status = 'CHECKED_OUT' AND r.check_out >= ?").params(today.minusMonths(12));
			case UPCOMING -> jdbc.sql(base + "JOIN reservation r ON r.guest_id = g.id WHERE g.blacklisted_at IS NULL"
					+ " AND r.status IN ('PENDING', 'CONFIRMED') AND r.check_in BETWEEN ? AND ?").params(today, today.plusDays(7));
			case INHOUSE -> jdbc.sql(base + "JOIN reservation r ON r.guest_id = g.id WHERE g.blacklisted_at IS NULL AND r.status = 'CHECKED_IN'");
			case STAFF -> null;
		};
		return q == null ? List.of() : q.query(UUID.class).list();
	}

	private int staffCount() {
		return jdbc.sql("SELECT count(*) FROM app_user WHERE role <> 'GUEST' AND status = 'ACTIVE'").query(Integer.class).single();
	}

	private static BroadcastDto toDto(Broadcast b) {
		return new BroadcastDto(b.getId(), b.getCreatedAt(), b.getTitle(), b.getBody(), b.getKind(), b.getAudience(),
				b.getChannels().stream().map(c -> Channel.valueOf(c).wire()).toList(), b.getStatus(), b.getScheduledAt(), b.getSentAt(),
				b.getRecipients(), b.getDelivered(), b.getFailed(), b.getByName());
	}
}
