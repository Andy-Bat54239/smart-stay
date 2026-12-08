package ga.lephilo.smartstay.messaging;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ga.lephilo.smartstay.access.Module;
import ga.lephilo.smartstay.access.Perm;
import ga.lephilo.smartstay.access.RequiresPermission;
import ga.lephilo.smartstay.audit.AuditController.PageOf;
import ga.lephilo.smartstay.auth.CurrentUser;
import ga.lephilo.smartstay.auth.SessionUser;
import ga.lephilo.smartstay.common.ApiException;
import ga.lephilo.smartstay.events.LiveHub;
import ga.lephilo.smartstay.guests.Guest;
import ga.lephilo.smartstay.guests.GuestService;

/** Guests' contact preferences, the channels' status and the history of messages sent. */
@RestController
public class MessagingController {

	public record ChannelStatus(String channel, String provider, boolean live, long sent30, long failed30, String lastError,
			Instant lastErrorAt) {
	}

	public record Status(List<ChannelStatus> channels, int liveConnections) {
	}

	public record MessageDto(UUID id, Instant at, Channel channel, String recipient, String template, String lang, String status,
			String provider, String error, UUID guestId, String body) {

		static MessageDto of(OutboundMessage m) {
			return new MessageDto(m.getId(), m.getAt(), m.getChannel(), m.getRecipient(), m.getTemplate().wire(),
					m.getLang().name().toLowerCase(), m.getStatus().name().toLowerCase(), m.getProvider(), m.getError(), m.getGuestId(),
					m.getTemplate().secret() ? null : m.getBody());
		}
	}

	private final ContactPrefs prefs;
	private final GuestService guests;
	private final OutboundMessageRepository messages;
	private final NotificationService notifications;
	private final LiveHub live;

	public MessagingController(ContactPrefs prefs, GuestService guests, OutboundMessageRepository messages,
			NotificationService notifications, LiveHub live) {
		this.prefs = prefs;
		this.guests = guests;
		this.messages = messages;
		this.notifications = notifications;
		this.live = live;
	}

	// ── Contact preferences ──────────────────────────────────────────────────

	@GetMapping("/api/me/notification-prefs")
	@Transactional(readOnly = true)
	public Map<String, Map<String, Boolean>> myPrefs() {
		return ContactPrefs.toJson(prefs.get(myGuest()));
	}

	@PutMapping("/api/me/notification-prefs")
	@Transactional
	public Map<String, Map<String, Boolean>> setMyPrefs(@RequestBody Map<String, Map<String, Boolean>> body) {
		return ContactPrefs.toJson(prefs.set(myGuest(), ContactPrefs.fromJson(body)));
	}

	@GetMapping("/api/guests/{id}/notification-prefs")
	@RequiresPermission(module = Module.GUESTS)
	@Transactional(readOnly = true)
	public Map<String, Map<String, Boolean>> guestPrefs(@PathVariable UUID id) {
		return ContactPrefs.toJson(prefs.get(staffGuest(id)));
	}

	@PutMapping("/api/guests/{id}/notification-prefs")
	@RequiresPermission(module = Module.GUESTS, level = Perm.EDIT)
	@Transactional
	public Map<String, Map<String, Boolean>> setGuestPrefs(@PathVariable UUID id, @RequestBody Map<String, Map<String, Boolean>> body) {
		return ContactPrefs.toJson(prefs.set(staffGuest(id), ContactPrefs.fromJson(body)));
	}

	private Guest myGuest() {
		SessionUser me = CurrentUser.require();
		if (me.guestId() == null) {
			throw new ApiException(HttpStatus.FORBIDDEN, "forbidden", "Only guests have contact preferences");
		}
		return guests.find(me.guestId());
	}

	private Guest staffGuest(UUID id) {
		staffOnly();
		return guests.find(id);
	}

	private static void staffOnly() {
		if (!CurrentUser.require().role().isStaff()) {
			throw new ApiException(HttpStatus.FORBIDDEN, "forbidden", "Staff only");
		}
	}

	// ── Channels and history ─────────────────────────────────────────────────

	/** Per channel: the provider in use and the last 30 days of sends; plus open in-app (live) connections. */
	@GetMapping("/api/messaging/status")
	@RequiresPermission(module = Module.NOTIFICATIONS)
	@Transactional(readOnly = true)
	public Status status() {
		staffOnly();
		Instant since = Instant.now().minus(Duration.ofDays(30));
		List<Object[]> counts = messages.countSince(since);
		List<ChannelStatus> out = new ArrayList<>();
		for (Channel ch : ContactPrefs.CHANNELS) {
			long sent = count(counts, ch, OutboundMessage.Status.SENT);
			long failed = count(counts, ch, OutboundMessage.Status.FAILED);
			OutboundMessage lastError = messages.findFirstByChannelAndStatusOrderByAtDesc(ch, OutboundMessage.Status.FAILED).orElse(null);
			String provider = notifications.provider(ch);
			out.add(new ChannelStatus(ch.wire(), provider, !"log".equals(provider), sent, failed,
					lastError == null ? null : lastError.getError(), lastError == null ? null : lastError.getAt()));
		}
		return new Status(out, live.connections());
	}

	private static long count(List<Object[]> rows, Channel ch, OutboundMessage.Status st) {
		return rows.stream().filter(r -> r[0] == ch && r[1] == st).mapToLong(r -> ((Number) r[2]).longValue()).sum();
	}

	/**
	 * Messages sent, newest first; codes are never shown. Needs notifications edit (front desk,
	 * managers, admins): it lists guests' phone numbers and emails.
	 */
	@GetMapping("/api/messages")
	@RequiresPermission(module = Module.NOTIFICATIONS, level = Perm.EDIT)
	@Transactional(readOnly = true)
	public PageOf<MessageDto> history(@RequestParam(required = false) UUID guestId, @RequestParam(required = false) Channel channel,
			@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
		staffOnly();
		Page<OutboundMessage> p = messages.search(guestId, channel, PageRequest.of(Math.max(page, 0), Math.clamp(size, 1, 200)));
		return new PageOf<>(p.map(MessageDto::of).getContent(), p.getTotalElements(), p.getNumber(), p.getSize());
	}
}
