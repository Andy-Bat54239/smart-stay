package ga.lephilo.smartstay.loyalty;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ga.lephilo.smartstay.access.Module;
import ga.lephilo.smartstay.access.Perm;
import ga.lephilo.smartstay.access.PermissionService;
import ga.lephilo.smartstay.audit.AuditCat;
import ga.lephilo.smartstay.audit.AuditService;
import ga.lephilo.smartstay.audit.AuditService.Text;
import ga.lephilo.smartstay.audit.Risk;
import ga.lephilo.smartstay.auth.CurrentUser;
import ga.lephilo.smartstay.auth.SessionUser;
import ga.lephilo.smartstay.common.ApiException;
import ga.lephilo.smartstay.events.Live;
import ga.lephilo.smartstay.events.Topic;
import ga.lephilo.smartstay.guests.Guest;
import ga.lephilo.smartstay.guests.GuestRepository;

/**
 * Loyalty points. {@code guest.loyalty} is the balance and every change to it is a {@link LoyaltyEntry}, written
 * in the same transaction through the {@link Guest} entity (a plain SQL increment would be overwritten when the
 * entity is flushed). Points are earned at check-out (1 point per 1 000 FCFA of the stay before tax, a demo
 * rate: {@code smartstay.loyalty.points-per-thousand}), given at sign-up, and added by staff as goodwill.
 * They can't be redeemed yet.
 */
@Service
public class LoyaltyService {

	public static final int WELCOME_POINTS = 100;
	public static final int MAX_GOODWILL = 1000;

	/** One line of a guest's points history. */
	public record EntryDto(UUID id, int points, LoyaltyKind kind, String ref, String note, String by, Instant at) {
	}

	/** {@code points} 1–1 000, {@code note} required (why). */
	public record Goodwill(Integer points, String note) {
	}

	public record History(int balance, List<EntryDto> entries) {
	}

	private final LoyaltyEntryRepository entries;
	private final GuestRepository guests;
	private final PermissionService permissions;
	private final AuditService audit;
	private final Live live;
	private final org.springframework.jdbc.core.simple.JdbcClient jdbc;
	private final int perThousand;

	public LoyaltyService(LoyaltyEntryRepository entries, GuestRepository guests, PermissionService permissions, AuditService audit, Live live,
			org.springframework.jdbc.core.simple.JdbcClient jdbc, @Value("${smartstay.loyalty.points-per-thousand:1}") int perThousand) {
		this.entries = entries;
		this.guests = guests;
		this.permissions = permissions;
		this.audit = audit;
		this.live = live;
		this.jdbc = jdbc;
		this.perThousand = perThousand;
	}

	/** Points for a stay costing {@code beforeTax} FCFA. */
	public int pointsFor(long beforeTax) {
		return (int) Math.max(0, beforeTax / 1000 * perThousand);
	}

	/** At check-out, once per booking: called inside the check-out's transaction. */
	@Transactional
	public int earnStay(Guest g, UUID reservationId, long beforeTax) {
		int points = pointsFor(beforeTax);
		if (points == 0 || entries.existsByReservationIdAndKind(reservationId, LoyaltyKind.STAY)) {
			return 0;
		}
		add(g, points, LoyaltyKind.STAY, reservationId, null, null);
		return points;
	}

	/** The sign-up bonus. */
	@Transactional
	public void welcome(Guest g) {
		add(g, WELCOME_POINTS, LoyaltyKind.WELCOME, null, null, null);
	}

	@Transactional
	public History goodwill(UUID guestId, Goodwill in) {
		SessionUser me = CurrentUser.require();
		requireStaff(me, Perm.EDIT);
		if (in == null || in.points() == null || in.points() < 1 || in.points() > MAX_GOODWILL) {
			throw ApiException.badRequest("invalid-points", "Give between 1 and " + MAX_GOODWILL + " points");
		}
		String note = in.note() == null ? "" : in.note().trim();
		if (note.isEmpty() || note.length() > 200) {
			throw ApiException.badRequest("points-reason-required", "Say why the points are given (200 characters at most)");
		}
		Guest g = guests.findById(guestId).orElseThrow(() -> ApiException.notFound("Guest"));
		add(g, in.points(), LoyaltyKind.GOODWILL, null, note, me.name());
		audit.record(AuditCat.GUEST_DATA, "guest.loyalty.goodwill", g.getId().toString(),
				new Text("Gave " + in.points() + " goodwill points to " + g.getName() + ": " + note,
						in.points() + " points offerts à " + g.getName() + " : " + note),
				Risk.MEDIUM);
		live.changed(Topic.GUESTS);
		return history(g);
	}

	/** Staff with guests view. */
	@Transactional(readOnly = true)
	public History forGuest(UUID guestId) {
		requireStaff(CurrentUser.require(), Perm.VIEW);
		return history(guests.findById(guestId).orElseThrow(() -> ApiException.notFound("Guest")));
	}

	/** A signed-in guest's own history. */
	@Transactional(readOnly = true)
	public History mine() {
		SessionUser me = CurrentUser.require();
		if (me.role().isStaff() || me.guestId() == null) {
			throw new ApiException(HttpStatus.FORBIDDEN, "not-a-guest", "Only guests have loyalty points");
		}
		return history(guests.findById(me.guestId()).orElseThrow(() -> ApiException.notFound("Guest")));
	}

	private History history(Guest g) {
		List<UUID> ids = entries.findByGuestIdOrderByAtDesc(g.getId()).stream().map(LoyaltyEntry::getReservationId)
				.filter(java.util.Objects::nonNull).toList();
		java.util.Map<UUID, String> refs = new java.util.HashMap<>();
		if (!ids.isEmpty()) {
			jdbc.sql("SELECT id, ref FROM reservation WHERE id IN (:ids)").param("ids", ids)
					.query((rs, i) -> refs.put(rs.getObject("id", UUID.class), rs.getString("ref"))).list();
		}
		return new History(g.getLoyalty(), entries.findByGuestIdOrderByAtDesc(g.getId()).stream()
				.map(e -> new EntryDto(e.getId(), e.getPoints(), e.getKind(), refs.get(e.getReservationId()), e.getNote(), e.getByName(), e.getAt()))
				.toList());
	}

	private void add(Guest g, int points, LoyaltyKind kind, UUID reservationId, String note, String by) {
		entries.save(new LoyaltyEntry(g.getId(), points, kind, reservationId, note, by));
		g.setLoyalty(g.getLoyalty() + points);
	}

	private void requireStaff(SessionUser me, Perm level) {
		if (!me.role().isStaff() || !permissions.allows(me.role(), Module.GUESTS, level)) {
			throw new ApiException(HttpStatus.FORBIDDEN, "forbidden", "Your role can't " + (level == Perm.EDIT ? "change" : "open") + " guests");
		}
	}
}
