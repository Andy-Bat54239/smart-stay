package ga.lephilo.smartstay.guests;

import ga.lephilo.smartstay.events.Topic;
import ga.lephilo.smartstay.events.Live;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ga.lephilo.smartstay.audit.AuditCat;
import ga.lephilo.smartstay.audit.AuditService;
import ga.lephilo.smartstay.audit.AuditService.Text;
import ga.lephilo.smartstay.audit.Risk;
import ga.lephilo.smartstay.auth.CurrentUser;
import ga.lephilo.smartstay.auth.SessionUser;
import ga.lephilo.smartstay.common.ApiException;
import ga.lephilo.smartstay.common.Csv;
import ga.lephilo.smartstay.common.HotelClock;
import ga.lephilo.smartstay.common.PageOf;
import ga.lephilo.smartstay.reservations.ReservationRepository;
import ga.lephilo.smartstay.reservations.ReservationService;
import ga.lephilo.smartstay.guests.GuestDtos.GuestDto;
import ga.lephilo.smartstay.guests.GuestDtos.GuestPatch;
import ga.lephilo.smartstay.guests.GuestDtos.NewGuest;
import ga.lephilo.smartstay.guests.GuestDtos.RevealedId;

/** Guest directory (Guests page). Reading full ID numbers and exporting are audited. */
@Service
public class GuestService {

	private final GuestRepository guests;
	private final AuditService audit;
	private final Live live;
	private final ReservationRepository reservations;
	private final JdbcClient jdbc;
	private final HotelClock clock;

	public GuestService(GuestRepository guests, AuditService audit, Live live, ReservationRepository reservations, JdbcClient jdbc,
			HotelClock clock) {
		this.live = live;
		this.guests = guests;
		this.audit = audit;
		this.reservations = reservations;
		this.jdbc = jdbc;
		this.clock = clock;
	}

	/**
	 * The guests the frontend keeps in its store: those of the reservations' working set
	 * ({@link ReservationService#current}), VIPs, blacklisted guests and guests added in the same window.
	 */
	@Transactional(readOnly = true)
	public List<GuestDto> current() {
		LocalDate today = clock.today();
		Set<UUID> ids = new HashSet<>();
		reservations.findAll(ReservationService.current(today)).forEach(r -> ids.add(r.getGuestId()));
		Instant since = today.minusDays(ReservationService.WINDOW_DAYS).atStartOfDay(clock.zone()).toInstant();
		Specification<Guest> spec = (g, q, cb) -> cb.or(g.get("id").in(ids.isEmpty() ? Set.of(new UUID(0, 0)) : ids), cb.isTrue(g.get("vip")),
				cb.isNotNull(g.get("blacklistReason")), cb.greaterThanOrEqualTo(g.get("createdAt"), since));
		return guests.findAll(spec, Sort.by("name")).stream().map(GuestDto::of).toList();
	}

	/** A guest with what their bookings add up to (non-cancelled stays); {@code next}/{@code last} are check-in days. */
	public record GuestRow(GuestDto guest, long spent, long nights, boolean inHouse, LocalDate next, LocalDate last) {
	}

	private static final String STATS = """
			WITH st AS (
				SELECT r.guest_id,
				       sum(f.total) AS spent,
				       sum(r.check_out - r.check_in) AS nights,
				       bool_or(r.status = 'CHECKED_IN') AS in_house,
				       min(r.check_in) FILTER (WHERE r.check_in > :today) AS next,
				       max(r.check_in) FILTER (WHERE r.check_in <= :today) AS last
				FROM reservation r JOIN folio_balance f ON f.reservation_id = r.id
				WHERE r.status <> 'CANCELLED'
				GROUP BY r.guest_id)
			""";

	/**
	 * One page of the guest directory. {@code filter}: all, inhouse, vip, upcoming, blacklist;
	 * {@code sort}: spent (default, highest first), name, loyalty (highest first).
	 */
	@Transactional(readOnly = true)
	public PageOf<GuestRow> page(String q, String nationality, String filter, String sort, int page, int size) {
		return query(q, nationality, filter, sort, page, size, null);
	}

	/** One guest with their stay figures (the profile). */
	@Transactional(readOnly = true)
	public GuestRow row(UUID id) {
		find(id);
		return query(null, null, "all", "name", 0, 1, id).items().getFirst();
	}

	/** Directory-wide figures for the Guests page header. */
	public record Summary(long total, long inHouse, long repeat, long loyalty) {
	}

	@Transactional(readOnly = true)
	public Summary summary() {
		return jdbc.sql("""
				SELECT count(*) AS total, count(*) FILTER (WHERE stays > 0) AS repeat, coalesce(sum(loyalty), 0) AS loyalty,
				       (SELECT count(DISTINCT guest_id) FROM reservation WHERE status = 'CHECKED_IN') AS in_house
				FROM guest""")
			.query((rs, i) -> new Summary(rs.getLong("total"), rs.getLong("in_house"), rs.getLong("repeat"), rs.getLong("loyalty")))
			.single();
	}

	private PageOf<GuestRow> query(String q, String nationality, String filter, String sort, int page, int size, UUID only) {
		StringBuilder where = new StringBuilder(" WHERE true");
		Map<String, Object> params = new HashMap<>();
		params.put("today", clock.today());
		if (only != null) {
			where.append(" AND g.id = :id");
			params.put("id", only);
		}
		if (q != null && !q.isBlank()) {
			where.append(" AND (lower(g.name) LIKE :q OR lower(coalesce(g.email, '')) LIKE :q OR coalesce(g.phone, '') LIKE :q)");
			params.put("q", "%" + q.trim().toLowerCase() + "%");
		}
		if (nationality != null && !nationality.isBlank() && !"all".equals(nationality)) {
			where.append(" AND g.nationality = :nat");
			params.put("nat", nationality);
		}
		switch (filter == null ? "all" : filter) {
			case "inhouse" -> where.append(" AND coalesce(st.in_house, false)");
			case "vip" -> where.append(" AND g.vip");
			case "upcoming" -> where.append(" AND st.next IS NOT NULL");
			case "blacklist" -> where.append(" AND g.blacklist_reason IS NOT NULL");
			default -> { }
		}
		String order = switch (sort == null ? "spent" : sort) {
			case "name" -> " ORDER BY lower(g.name), g.id";
			case "loyalty" -> " ORDER BY g.loyalty DESC, lower(g.name), g.id";
			default -> " ORDER BY coalesce(st.spent, 0) DESC, lower(g.name), g.id";
		};
		String from = " FROM guest g LEFT JOIN st ON st.guest_id = g.id";
		long total = jdbc.sql(STATS + "SELECT count(*)" + from + where).params(params).query(Long.class).single();

		PageRequest req = PageOf.request(page, size, Sort.unsorted());
		params.put("limit", req.getPageSize());
		params.put("offset", req.getOffset());
		record Stat(UUID id, long spent, long nights, boolean inHouse, LocalDate next, LocalDate last) {
		}
		List<Stat> stats = jdbc.sql(STATS + """
				SELECT g.id, coalesce(st.spent, 0) AS spent, coalesce(st.nights, 0) AS nights, coalesce(st.in_house, false) AS in_house,
				       st.next, st.last""" + from + where + order + " LIMIT :limit OFFSET :offset")
			.params(params)
			.query((rs, i) -> new Stat(rs.getObject("id", UUID.class), rs.getLong("spent"), rs.getLong("nights"), rs.getBoolean("in_house"),
					rs.getObject("next", LocalDate.class), rs.getObject("last", LocalDate.class)))
			.list();
		Map<UUID, Guest> byId = new HashMap<>();
		guests.findAllById(stats.stream().map(Stat::id).toList()).forEach(g -> byId.put(g.getId(), g));
		List<GuestRow> rows = stats.stream()
			.map(st -> new GuestRow(GuestDto.of(byId.get(st.id())), st.spent(), st.nights(), st.inHouse(), st.next(), st.last()))
			.toList();
		return new PageOf<>(rows, total, req.getPageNumber(), req.getPageSize());
	}

	/** Every nationality in the directory, for the filter. */
	@Transactional(readOnly = true)
	public List<String> nationalities() {
		return jdbc.sql("SELECT DISTINCT nationality FROM guest WHERE nationality IS NOT NULL ORDER BY nationality").query(String.class).list();
	}

	@Transactional(readOnly = true)
	public List<GuestDto> search(String q, String nationality, Boolean vip, Boolean blacklisted) {
		return search(q, nationality, vip, blacklisted, null);
	}

	/** As {@link #search(String, String, Boolean, Boolean)}, at most {@code limit} guests (by name) when given. */
	@Transactional(readOnly = true)
	public List<GuestDto> search(String q, String nationality, Boolean vip, Boolean blacklisted, Integer limit) {
		Specification<Guest> spec = (r, qy, cb) -> cb.conjunction();
		if (q != null && !q.isBlank()) {
			String like = "%" + q.trim().toLowerCase() + "%";
			spec = spec.and((r, qy, cb) -> cb.or(
					cb.like(cb.lower(r.get("name")), like),
					cb.like(cb.lower(cb.coalesce(r.get("email"), "")), like),
					cb.like(cb.coalesce(r.get("phone"), ""), like)));
		}
		if (nationality != null && !nationality.isBlank()) {
			spec = spec.and((r, qy, cb) -> cb.equal(r.get("nationality"), nationality));
		}
		if (vip != null) {
			spec = spec.and((r, qy, cb) -> cb.equal(r.get("vip"), vip));
		}
		if (blacklisted != null) {
			spec = spec.and((r, qy, cb) -> blacklisted ? cb.isNotNull(r.get("blacklistReason")) : cb.isNull(r.get("blacklistReason")));
		}
		if (limit != null) {
			return guests.findAll(spec, PageOf.request(0, limit, Sort.by("name"))).map(GuestDto::of).getContent();
		}
		return guests.findAll(spec, Sort.by("name")).stream().map(GuestDto::of).toList();
	}

	@Transactional(readOnly = true)
	public GuestDto get(UUID id) {
		return GuestDto.of(find(id));
	}

	/** The signed-in guest's own profile. */
	@Transactional(readOnly = true)
	public GuestDto mine() {
		SessionUser me = CurrentUser.require();
		if (me.guestId() == null) {
			throw new ApiException(HttpStatus.FORBIDDEN, "forbidden", "Only guests have a guest profile");
		}
		return GuestDto.of(find(me.guestId()));
	}

	/** Walk-in registration by the front desk. */
	@Transactional
	public GuestDto create(NewGuest n) {
		Guest g = new Guest(n.name().trim(), blank(n.email()), blank(n.phone()), n.nationality());
		g.setAddress(blank(n.address()));
		g.setIdType(n.idType());
		g.setIdNumber(blank(n.idNumber()));
		g.setPreferences(n.preferences());
		g.setNotes(blank(n.notes()));
		g.setVip(Boolean.TRUE.equals(n.vip()));
		g.setMarketing(Boolean.TRUE.equals(n.marketing()));
		g = guests.save(g);
		audit.record(AuditCat.GUEST_DATA, "guest.create", g.getId().toString(),
				new Text("Registered guest " + g.getName(), "Client " + g.getName() + " enregistré"), null);
		live.changed(Topic.GUESTS);
		return GuestDto.of(g);
	}

	@Transactional
	public GuestDto update(UUID id, GuestPatch p) {
		Guest g = find(id);
		List<String> changed = new ArrayList<>();
		if (p.name() != null) { g.setName(p.name().trim()); changed.add("name"); }
		if (p.email() != null) { g.setEmail(blank(p.email())); changed.add("email"); }
		if (p.phone() != null) { g.setPhone(blank(p.phone())); changed.add("phone"); }
		if (p.nationality() != null) { g.setNationality(p.nationality()); changed.add("nationality"); }
		if (p.address() != null) { g.setAddress(blank(p.address())); changed.add("address"); }
		if (p.idType() != null) { g.setIdType(p.idType()); changed.add("ID type"); }
		if (p.idNumber() != null) { g.setIdNumber(blank(p.idNumber())); changed.add("ID number"); }
		if (p.preferences() != null) { g.setPreferences(p.preferences()); changed.add("preferences"); }
		if (p.notes() != null) { g.setNotes(blank(p.notes())); changed.add("notes"); }
		if (p.vip() != null) { g.setVip(p.vip()); changed.add("VIP"); }
		if (p.marketing() != null) { g.setMarketing(p.marketing()); changed.add("marketing"); }
		if (!changed.isEmpty()) {
			String what = String.join(", ", changed);
			audit.record(AuditCat.GUEST_DATA, "guest.update", g.getId().toString(),
					new Text("Updated guest " + g.getName() + " (" + what + ")", "Client " + g.getName() + " modifié (" + what + ")"), null);
		}
		live.changed(Topic.GUESTS);
		return GuestDto.of(g);
	}

	@Transactional
	public GuestDto blacklist(UUID id, String reason) {
		Guest g = find(id);
		g.blacklist(reason.trim());
		audit.record(AuditCat.GUEST_DATA, "guest.blacklist", g.getId().toString(),
				new Text("Blacklisted guest " + g.getName() + ": " + reason.trim(), "Client " + g.getName() + " mis sur liste noire : " + reason.trim()),
				Risk.MEDIUM);
		live.changed(Topic.GUESTS);
		return GuestDto.of(g);
	}

	@Transactional
	public GuestDto unblacklist(UUID id) {
		Guest g = find(id);
		if (g.getBlacklistReason() != null) {
			g.blacklist(null);
			audit.record(AuditCat.GUEST_DATA, "guest.unblacklist", g.getId().toString(),
					new Text("Removed " + g.getName() + " from the blacklist", g.getName() + " retiré(e) de la liste noire"), Risk.MEDIUM);
		}
		live.changed(Topic.GUESTS);
		return GuestDto.of(g);
	}

	/** Shows the full ID number and records who looked at it. */
	@Transactional
	public RevealedId revealId(UUID id) {
		Guest g = find(id);
		if (g.getIdNumber() == null) {
			throw ApiException.notFound("ID document");
		}
		audit.record(AuditCat.GUEST_DATA, "guest.reveal-id", g.getId().toString(),
				new Text("Viewed ID document of " + g.getName(), "Pièce d’identité de " + g.getName() + " consultée"), null);
		return new RevealedId(g.getIdType(), g.getIdNumber());
	}

	/** The guest list as CSV. ID numbers are never exported. */
	@Transactional
	public byte[] exportCsv() {
		List<Guest> all = guests.findAll(Sort.by("name"));
		Csv csv = new Csv().header("name", "email", "phone", "nationality", "loyalty", "stays", "vip");
		for (Guest g : all) {
			csv.row(g.getName(), g.getEmail(), g.getPhone(), g.getNationality(), g.getLoyalty(), g.getStays(), g.isVip() ? "yes" : "no");
		}
		audit.record(AuditCat.GUEST_DATA, "guest.export", null,
				new Text("Exported guest list (CSV, " + all.size() + ")", "Liste clients exportée (CSV, " + all.size() + ")"), Risk.MEDIUM);
		return csv.bytes();
	}

	public Guest find(UUID id) {
		return guests.findById(id).orElseThrow(() -> ApiException.notFound("Guest"));
	}

	private static String blank(String s) {
		return s == null || s.isBlank() ? null : s.trim();
	}
}
