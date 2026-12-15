package ga.lephilo.smartstay.messaging;

import java.util.EnumMap;
import java.util.LinkedHashMap;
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
 * Which emails each guest wants, per kind of message ({@link PrefCategory}). Everything is on until they say
 * otherwise; promotions also need the guest's marketing consent, which saving keeps in step.
 */
@Service
public class ContactPrefs {

	private final ContactPrefRepository prefs;
	private final AuditService audit;
	private final Live live;

	public ContactPrefs(ContactPrefRepository prefs, AuditService audit, Live live) {
		this.prefs = prefs;
		this.audit = audit;
		this.live = live;
	}

	public Map<PrefCategory, Boolean> get(Guest g) {
		Map<PrefCategory, Boolean> out = new EnumMap<>(PrefCategory.class);
		for (PrefCategory cat : PrefCategory.values()) {
			out.put(cat, true);
		}
		prefs.findByGuestId(g.getId()).forEach(p -> out.put(p.getCategory(), p.isEnabled()));
		if (!g.isMarketing()) {
			out.put(PrefCategory.PROMOS, false);
		}
		return out;
	}

	public boolean allows(Guest g, PrefCategory category) {
		return get(g).get(category);
	}

	@Transactional
	public Map<PrefCategory, Boolean> set(Guest g, Map<PrefCategory, Boolean> wanted) {
		wanted.forEach((cat, on) -> {
			ContactPref p = prefs.findById(new ContactPref.Key(g.getId(), cat)).orElseGet(() -> new ContactPref(g.getId(), cat, on));
			p.setEnabled(on);
			prefs.save(p);
		});
		if (wanted.containsKey(PrefCategory.PROMOS)) {
			g.setMarketing(wanted.get(PrefCategory.PROMOS));
		}
		audit.record(AuditCat.GUEST_DATA, "guest.contact-prefs", g.getId().toString(),
				new Text("Contact preferences of " + g.getName() + " changed", "Préférences de contact de " + g.getName() + " modifiées"), null);
		live.changed(Topic.GUESTS);
		return get(g);
	}

	/** {@code {booking: true, reminders: true, promos: false}} */
	public static Map<String, Boolean> toJson(Map<PrefCategory, Boolean> prefs) {
		Map<String, Boolean> out = new LinkedHashMap<>();
		prefs.forEach((cat, on) -> out.put(cat.wire(), on));
		return out;
	}

	public static Map<PrefCategory, Boolean> fromJson(Map<String, Boolean> json) {
		Map<PrefCategory, Boolean> out = new EnumMap<>(PrefCategory.class);
		json.forEach((cat, on) -> out.put(WireEnum.parse(PrefCategory.class, cat), Boolean.TRUE.equals(on)));
		return out;
	}
}
