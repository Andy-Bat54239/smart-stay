package ga.lephilo.smartstay.automations;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ga.lephilo.smartstay.access.Role;
import ga.lephilo.smartstay.audit.AuditCat;
import ga.lephilo.smartstay.audit.AuditService;
import ga.lephilo.smartstay.audit.AuditService.Text;
import ga.lephilo.smartstay.audit.Risk;
import ga.lephilo.smartstay.auth.CurrentUser;
import ga.lephilo.smartstay.auth.SessionUser;
import ga.lephilo.smartstay.billing.FolioService;
import ga.lephilo.smartstay.billing.FolioService.Summary;
import ga.lephilo.smartstay.common.ApiException;
import ga.lephilo.smartstay.common.HotelProperties;
import ga.lephilo.smartstay.common.Money;
import ga.lephilo.smartstay.events.Live;
import ga.lephilo.smartstay.events.Topic;
import ga.lephilo.smartstay.messaging.Channel;
import ga.lephilo.smartstay.messaging.GuestNotifier;
import ga.lephilo.smartstay.reservations.ResStatus;
import ga.lephilo.smartstay.reservations.Reservation;
import ga.lephilo.smartstay.reservations.ReservationRepository;
import ga.lephilo.smartstay.rooms.RoomRepository;

/**
 * Automated guest messages: the rules (on/off, channels) and sending one rule's message for one
 * booking, at most once ({@link AutoSends}), on the first of the rule's channels the guest accepts.
 */
@Service
public class AutomationService {

	/** Frontend {@code AutoRule}. */
	public record RuleDto(RuleId id, String en, String fr, When when, List<String> channels, boolean on, int sent30) {

		public record When(String en, String fr) {
		}
	}

	private final AutoRuleRepository rules;
	private final AutoSends sends;
	private final GuestNotifier notifier;
	private final FolioService folios;
	private final RoomRepository rooms;
	private final ReservationRepository reservations;
	private final HotelProperties hotel;
	private final AuditService audit;
	private final Live live;

	public AutomationService(AutoRuleRepository rules, AutoSends sends, GuestNotifier notifier, FolioService folios, RoomRepository rooms,
			ReservationRepository reservations, HotelProperties hotel, AuditService audit, Live live) {
		this.rules = rules;
		this.sends = sends;
		this.notifier = notifier;
		this.folios = folios;
		this.rooms = rooms;
		this.reservations = reservations;
		this.hotel = hotel;
		this.audit = audit;
		this.live = live;
	}

	@Transactional(readOnly = true)
	public List<RuleDto> list() {
		Map<RuleId, Integer> sent = sends.sentSince(Instant.now().minus(Duration.ofDays(30)));
		return rules.findAllByOrderById().stream().map(r -> toDto(r, sent)).toList();
	}

	/** Switches a rule on or off and/or sets its channels (in the order they are tried). Managers and admins. */
	@Transactional
	public RuleDto update(RuleId id, Boolean on, List<Channel> channels) {
		SessionUser me = requireManager();
		AutoRule r = rules.findById(id).orElseThrow(() -> ApiException.notFound("Automation"));
		StringBuilder en = new StringBuilder();
		StringBuilder fr = new StringBuilder();
		if (on != null && on != r.isEnabled()) {
			r.setEnabled(on);
			en.append(on ? "switched on" : "paused");
			fr.append(on ? "activée" : "suspendue");
		}
		if (channels != null) {
			List<String> names = new LinkedHashSet<>(channels).stream().map(Channel::name).toList();
			if (names.isEmpty()) {
				throw ApiException.badRequest("channels-required", "Choose at least one channel");
			}
			if (!names.equals(r.getChannels())) {
				r.setChannels(names);
				String list = String.join(" → ", channels.stream().map(Channel::wire).distinct().toList());
				en.append(en.isEmpty() ? "" : ", ").append("channels ").append(list);
				fr.append(fr.isEmpty() ? "" : ", ").append("canaux ").append(list);
			}
		}
		if (!en.isEmpty()) {
			r.touched(me.name());
			audit.record(AuditCat.SETTINGS, "automation.update", id.name(),
					new Text("Automation “" + id.en + "”: " + en, "Automatisation « " + id.fr + " » : " + fr), Risk.LOW);
			live.changed(Topic.MESSAGING);
		}
		return toDto(r, sends.sentSince(Instant.now().minus(Duration.ofDays(30))));
	}

	/** R1, from the booking's transaction: the confirmation, if the rule is on. */
	public void bookingCreated(Reservation r, Map<String, String> vars) {
		deliver(RuleId.R1, r, vars);
	}

	/** The booking states each scheduled rule still applies to. */
	static final Map<RuleId, Set<ResStatus>> STATUSES = Map.of(
			RuleId.R2, Set.of(ResStatus.PENDING, ResStatus.CONFIRMED),
			RuleId.R3, Set.of(ResStatus.PENDING, ResStatus.CONFIRMED),
			RuleId.R4, Set.of(ResStatus.CHECKED_IN),
			RuleId.R5, Set.of(ResStatus.CHECKED_OUT),
			RuleId.R6, Set.of(ResStatus.PENDING, ResStatus.CONFIRMED));

	/**
	 * A scheduled reminder ({@link Reminders}): checks again, in this transaction, that the booking
	 * is still in a state the rule applies to (and, for the deposit reminder, that nothing is paid yet).
	 */
	@Transactional
	public Channel remind(RuleId id, UUID reservationId) {
		Reservation r = reservations.findById(reservationId).orElse(null);
		if (r == null || !STATUSES.getOrDefault(id, Set.of()).contains(r.getStatus())) {
			return null;
		}
		if (id == RuleId.R6) {
			Summary s = folios.summary(r);
			if (s.paid() > 0 || s.total() <= 0) {
				return null;
			}
		}
		return deliver(id, r, Map.of());
	}

	/**
	 * Sends the rule's message for this booking unless it already did (or the rule is off). Must run in a
	 * transaction: the message goes out after it commits. Returns the channel used (null: none accepted
	 * or nothing to do).
	 */
	@Transactional
	public Channel deliver(RuleId id, Reservation r, Map<String, String> extra) {
		AutoRule rule = rules.findById(id).orElse(null);
		if (rule == null || !rule.isEnabled() || !sends.claim(id, r.getId())) {
			return null;
		}
		Map<String, String> vars = new HashMap<>(vars(r));
		vars.putAll(extra);
		List<Channel> order = rule.getChannels().stream().map(Channel::valueOf).toList();
		Channel used = notifier.send(r.getGuestId(), id.template, vars, order);
		sends.used(id, r.getId(), used);
		if (used != null) {
			live.changed(Topic.MESSAGING);
		}
		return used;
	}

	/** Variables every reminder can use. */
	private Map<String, String> vars(Reservation r) {
		Map<String, String> v = new HashMap<>();
		v.put("ref", r.getRef());
		String number = r.getRoomId() == null ? null : rooms.findById(r.getRoomId()).map(x -> x.getNumber()).orElse(null);
		v.put("room", number == null ? r.getRoomType().wire() : r.getRoomType().wire() + " " + number);
		v.put("checkIn", GuestNotifier.date(r.getCheckIn()));
		v.put("checkOut", GuestNotifier.date(r.getCheckOut()));
		Summary s = folios.summary(r);
		v.put("total", Money.fcfa(s.total()));
		v.put("balance", Money.fcfa(s.balance()));
		v.put("deposit", Money.fcfa(hotel.deposit(s.total())));
		v.put("directions", GuestNotifier.text(hotel.directionsEn(), hotel.directionsFr()));
		return v;
	}

	private static RuleDto toDto(AutoRule r, Map<RuleId, Integer> sent) {
		RuleId id = r.getId();
		return new RuleDto(id, id.en, id.fr, new RuleDto.When(id.whenEn, id.whenFr),
				r.getChannels().stream().map(c -> Channel.valueOf(c).wire()).toList(), r.isEnabled(), sent.getOrDefault(id, 0));
	}

	/** Staff only: guests have a notification centre but no automations or broadcasts. */
	public static SessionUser requireStaff() {
		SessionUser me = CurrentUser.require();
		if (!me.role().isStaff()) {
			throw new ApiException(HttpStatus.FORBIDDEN, "forbidden", "Staff only");
		}
		return me;
	}

	/** Automations and broadcasts are the manager's and the administrator's (as on the frontend). */
	public static SessionUser requireManager() {
		SessionUser me = CurrentUser.require();
		if (me.role() != Role.MANAGER && me.role() != Role.ADMIN) {
			throw new ApiException(HttpStatus.FORBIDDEN, "forbidden", "Only managers and administrators can do this");
		}
		return me;
	}
}
