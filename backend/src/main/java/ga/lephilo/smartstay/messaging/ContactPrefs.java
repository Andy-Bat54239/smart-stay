package ga.lephilo.smartstay.messaging;

import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ga.lephilo.smartstay.audit.AuditCat;
import ga.lephilo.smartstay.audit.AuditService;
import ga.lephilo.smartstay.audit.AuditService.Text;
import ga.lephilo.smartstay.common.WireEnum;
import ga.lephilo.smartstay.events.Live;
import ga.lephilo.smartstay.events.Topic;
import ga.lephilo.smartstay.guests.Guest;

/**
 * How each guest wants to hear from the auberge: per kind of message ({@link PrefCategory}) and
 * channel. Unset pairs use {@link #DEFAULTS}; promotions also need the guest's marketing consent,
 * which saving keeps in step.
 */
@Service
public class ContactPrefs {

	/** Channels a guest can choose, in the order a single message tries them. */
	public static final List<Channel> CHANNELS = List.of(Channel.EMAIL, Channel.SMS, Channel.WHATSAPP);

	static final Map<PrefCategory, Map<Channel, Boolean>> DEFAULTS = Map.of(
			PrefCategory.BOOKING, Map.of(Channel.EMAIL, true, Channel.SMS, true, Channel.WHATSAPP, true),
			PrefCategory.REMINDERS, Map.of(Channel.EMAIL, false, Channel.SMS, true, Channel.WHATSAPP, true),
			PrefCategory.PROMOS, Map.of(Channel.EMAIL, true, Channel.SMS, false, Channel.WHATSAPP, false));

	private final ContactPrefRepository prefs;
	private final AuditService audit;
	private final Live live;

	public ContactPrefs(ContactPrefRepository prefs, AuditService audit, Live live) {
		this.prefs = prefs;
		this.audit = audit;
		this.live = live;
	}

	public Map<PrefCategory, Map<Channel, Boolean>> get(Guest g) {
		Map<PrefCategory, Map<Channel, Boolean>> out = new EnumMap<>(PrefCategory.class);
		DEFAULTS.forEach((cat, row) -> out.put(cat, new EnumMap<>(row)));
		prefs.findByGuestId(g.getId()).forEach(p -> out.get(p.getCategory()).put(p.getChannel(), p.isEnabled()));
		if (!g.isMarketing()) {
			out.get(PrefCategory.PROMOS).replaceAll((ch, on) -> false);
		}
		return out;
	}

	public boolean allows(Guest g, PrefCategory category, Channel channel) {
		return get(g).get(category).getOrDefault(channel, false);
	}

	@Transactional
	public Map<PrefCategory, Map<Channel, Boolean>> set(Guest g, Map<PrefCategory, Map<Channel, Boolean>> wanted) {
		wanted.forEach((cat, row) -> row.forEach((ch, on) -> {
			ContactPref p = prefs.findById(new ContactPref.Key(g.getId(), cat, ch)).orElseGet(() -> new ContactPref(g.getId(), cat, ch, on));
			p.setEnabled(on);
			prefs.save(p);
		}));
		Map<Channel, Boolean> promos = wanted.get(PrefCategory.PROMOS);
		if (promos != null) {
			g.setMarketing(promos.containsValue(true));
		}
		audit.record(AuditCat.GUEST_DATA, "guest.contact-prefs", g.getId().toString(),
				new Text("Contact preferences of " + g.getName() + " changed", "Préférences de contact de " + g.getName() + " modifiées"), null);
		live.changed(Topic.GUESTS);
		return get(g);
	}

	/** {@code {booking: {email: true, sms: true, whatsapp: true}, reminders: {...}, promos: {...}}} */
	public static Map<String, Map<String, Boolean>> toJson(Map<PrefCategory, Map<Channel, Boolean>> prefs) {
		Map<String, Map<String, Boolean>> out = new LinkedHashMap<>();
		prefs.forEach((cat, row) -> {
			Map<String, Boolean> r = new LinkedHashMap<>();
			CHANNELS.forEach(ch -> r.put(ch.wire(), row.getOrDefault(ch, false)));
			out.put(cat.wire(), r);
		});
		return out;
	}

	public static Map<PrefCategory, Map<Channel, Boolean>> fromJson(Map<String, Map<String, Boolean>> json) {
		Map<PrefCategory, Map<Channel, Boolean>> out = new EnumMap<>(PrefCategory.class);
		json.forEach((cat, row) -> {
			Map<Channel, Boolean> r = new EnumMap<>(Channel.class);
			row.forEach((ch, on) -> {
				Channel c = WireEnum.parse(Channel.class, ch);
				if (!CHANNELS.contains(c)) {
					throw ga.lephilo.smartstay.common.ApiException.badRequest("invalid-value", "Unknown channel: " + ch);
				}
				r.put(c, Boolean.TRUE.equals(on));
			});
			out.put(WireEnum.parse(PrefCategory.class, cat), r);
		});
		return out;
	}
}
