package ga.lephilo.smartstay.messaging;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import ga.lephilo.smartstay.auth.AppUser;
import ga.lephilo.smartstay.auth.AppUserRepository;
import ga.lephilo.smartstay.auth.Lang;
import ga.lephilo.smartstay.common.HotelProperties;
import ga.lephilo.smartstay.guests.Guest;
import ga.lephilo.smartstay.guests.GuestRepository;

/**
 * Booking confirmations and payment receipts for guests. Sent once, on the first channel (email, SMS,
 * WhatsApp) the guest accepts for that kind of message ({@link ContactPrefs}) and has details for; in
 * the language of the guest's account, or French for guests without an account.
 *
 * <p>Messages go out only after the change is committed, and a failed send never undoes a booking
 * or a payment (it is logged in {@code outbound_message}).
 */
@Component
public class GuestNotifier {

	private static final Logger log = LoggerFactory.getLogger(GuestNotifier.class);
	private static final DateTimeFormatter EN = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);
	private static final DateTimeFormatter FR = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.FRENCH);

	private final NotificationService notifications;
	private final GuestRepository guests;
	private final AppUserRepository users;
	private final ContactPrefs prefs;
	private final HotelProperties hotel;

	public GuestNotifier(NotificationService notifications, GuestRepository guests, AppUserRepository users, ContactPrefs prefs,
			HotelProperties hotel) {
		this.hotel = hotel;
		this.notifications = notifications;
		this.guests = guests;
		this.users = users;
		this.prefs = prefs;
	}

	public void send(UUID guestId, Template template, Map<String, String> vars) {
		send(guestId, template, vars, ContactPrefs.CHANNELS);
	}

	/**
	 * Sends on the first of {@code order} the guest accepts for this kind of message and has contact
	 * details for. Returns that channel, or null when there is none (nothing is sent).
	 */
	public Channel send(UUID guestId, Template template, Map<String, String> vars, List<Channel> order) {
		Guest g = guests.findById(guestId).orElse(null);
		if (g == null) {
			return null;
		}
		Channel channel = firstAccepted(g, template.category(), order);
		if (channel == null) {
			return null;
		}
		String to = address(g, channel);
		Lang lang = lang(guestId);
		Map<String, String> all = new java.util.HashMap<>(vars);
		all.putIfAbsent("name", g.getName());
		all.putIfAbsent("phone", hotel.phone());
		all.replaceAll((k, v) -> v.startsWith("date:") ? date(LocalDate.parse(v.substring(5)), lang)
				: v.startsWith(BOTH) ? v.substring(BOTH.length()).split("\u0000", 2)[lang == Lang.FR ? 1 : 0] : v);
		afterCommit(() -> {
			try {
				notifications.send(channel, to, lang, template, all, guestId);
			}
			catch (RuntimeException ex) {
				log.warn("{} for guest {} not sent: {}", template, guestId, ex.getMessage());
			}
		});
		return channel;
	}

	/** The first channel of {@code order} the guest accepts for {@code category} (any, if null) and has details for. */
	public Channel firstAccepted(Guest g, PrefCategory category, List<Channel> order) {
		return order.stream()
				.filter(ch -> address(g, ch) != null)
				.filter(ch -> category == null || prefs.allows(g, category, ch))
				.findFirst().orElse(null);
	}

	public static String address(Guest g, Channel ch) {
		String a = ch.usesPhone() ? g.getPhone() : g.getEmail();
		return a == null || a.isBlank() ? null : a;
	}

	/** The language of the guest's account, French for guests without one. */
	public Lang lang(UUID guestId) {
		return users.findFirstByGuestId(guestId).map(AppUser::getLang).orElse(Lang.FR);
	}

	private static final String BOTH = "both:";

	/** A variable with English and French text; the recipient's language is used. */
	public static String text(String en, String fr) {
		return BOTH + en + "\u0000" + fr;
	}

	/** A date variable, written in the recipient's language. */
	public static String date(LocalDate d) {
		return "date:" + d;
	}

	private static String date(LocalDate d, Lang lang) {
		return d.format(lang == Lang.FR ? FR : EN);
	}

	private static void afterCommit(Runnable task) {
		if (TransactionSynchronizationManager.isSynchronizationActive()) {
			TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
				@Override
				public void afterCommit() {
					task.run();
				}
			});
		}
		else {
			task.run();
		}
	}
}
