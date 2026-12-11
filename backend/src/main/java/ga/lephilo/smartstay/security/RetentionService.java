package ga.lephilo.smartstay.security;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ga.lephilo.smartstay.assistant.AssistantService;
import ga.lephilo.smartstay.audit.AuditCat;
import ga.lephilo.smartstay.audit.AuditService;
import ga.lephilo.smartstay.audit.AuditService.Text;
import ga.lephilo.smartstay.audit.Risk;
import ga.lephilo.smartstay.auth.SessionRevoker;
import ga.lephilo.smartstay.billing.FolioService;
import ga.lephilo.smartstay.common.HotelClock;
import ga.lephilo.smartstay.reservations.Reservation;
import ga.lephilo.smartstay.reservations.ReservationRepository;

/**
 * The retention periods of Security → settings. Signed-in chats are deleted after their months; guests with no
 * stay for {@code guestRetentionMonths}, nothing booked and nothing owed are anonymised when the switch is on.
 * Anonymising clears the person's details and keeps bookings, folios, payments and loyalty (the accounts need them).
 * The audit log is never deleted.
 */
@Service
public class RetentionService {

	public static final String ANONYMISED = "Anonymised guest";

	private final JdbcClient jdbc;
	private final SecuritySettingsService settings;
	private final AssistantService assistant;
	private final ReservationRepository reservations;
	private final FolioService folios;
	private final SessionRevoker revoker;
	private final AuditService audit;
	private final HotelClock clock;

	public RetentionService(JdbcClient jdbc, SecuritySettingsService settings, AssistantService assistant, ReservationRepository reservations,
			FolioService folios, SessionRevoker revoker, AuditService audit, HotelClock clock) {
		this.jdbc = jdbc;
		this.settings = settings;
		this.assistant = assistant;
		this.reservations = reservations;
		this.folios = folios;
		this.revoker = revoker;
		this.audit = audit;
		this.clock = clock;
	}

	/** Deletes signed-in chats past their months (visitors' after {@code smartstay.assistant.visitor-retention}). */
	public int purgeChats() {
		return assistant.purge(settings.current().chatRetentionMonths());
	}

	/** How many guests the next run would anonymise (shown on the settings card, whether the switch is on or not). */
	@Transactional(readOnly = true)
	public long due() {
		return candidates().size();
	}

	/** Anonymises the guests past the period; does nothing while the switch is off. */
	@Transactional
	public int anonymiseDue() {
		if (!settings.current().anonymiseGuests()) {
			return 0;
		}
		List<UUID> ids = candidates();
		if (ids.isEmpty()) {
			return 0;
		}
		UUID[] arr = ids.toArray(UUID[]::new);
		List<UUID> accounts = jdbc.sql("SELECT id FROM app_user WHERE guest_id = ANY(?)").param(arr).query(UUID.class).list();
		jdbc.sql("""
				UPDATE guest SET name = ?, email = NULL, phone = NULL, address = NULL, id_type = NULL, id_number = NULL, preferences = '{}',
				  notes = NULL, marketing = false, blacklist_reason = NULL, blacklisted_at = NULL, anonymised_at = now()
				WHERE id = ANY(?)""")
			.params(ANONYMISED, arr).update();
		jdbc.sql("""
				UPDATE app_user SET name = ?, email = 'anonymised-' || id || '@invalid', phone = NULL, password_hash = NULL, status = 'SUSPENDED'
				WHERE guest_id = ANY(?)""")
			.params(ANONYMISED, arr).update();
		jdbc.sql("UPDATE outbound_message SET recipient = '(anonymised)', body = NULL WHERE guest_id = ANY(?)").param(arr).update();
		jdbc.sql("DELETE FROM assistant_conversation WHERE guest_id = ANY(?) OR user_id = ANY(?)")
			.params(arr, accounts.toArray(UUID[]::new)).update();
		accounts.forEach(revoker::revokeAll);
		audit.recordSystem(AuditCat.GUEST_DATA, "guest.anonymise", null,
				new Text("Anonymised " + ids.size() + " guest(s) with no stay for " + settings.current().guestRetentionMonths() + " months",
						ids.size() + " client(s) anonymisé(s) sans séjour depuis " + settings.current().guestRetentionMonths() + " mois"),
				Risk.HIGH);
		return ids.size();
	}

	/** Guests created and last checked out before the cut-off, with nothing booked or open and no balance owed. */
	private List<UUID> candidates() {
		LocalDate cutoff = clock.today().minusMonths(settings.current().guestRetentionMonths());
		List<UUID> ids = jdbc.sql("""
				SELECT g.id FROM guest g
				WHERE g.anonymised_at IS NULL AND g.created_at < ?::date
				  AND NOT EXISTS (SELECT 1 FROM reservation r WHERE r.guest_id = g.id
				                  AND (r.check_out >= ? OR r.status IN ('PENDING', 'CONFIRMED', 'CHECKED_IN')))""")
			.params(cutoff, cutoff).query(UUID.class).list();
		if (ids.isEmpty()) {
			return ids;
		}
		Set<UUID> idSet = Set.copyOf(ids);
		List<Reservation> stays = reservations.findAll((r, q, cb) -> r.get("guestId").in(idSet));
		Map<UUID, FolioService.Summary> sums = folios.summaries(stays);
		Set<UUID> owing = stays.stream().filter(r -> sums.get(r.getId()) != null && sums.get(r.getId()).balance() > 0)
			.map(Reservation::getGuestId).collect(Collectors.toSet());
		return ids.stream().filter(id -> !owing.contains(id)).toList();
	}
}
