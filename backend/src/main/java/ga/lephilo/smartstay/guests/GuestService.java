package ga.lephilo.smartstay.guests;

import ga.lephilo.smartstay.events.Topic;
import ga.lephilo.smartstay.events.Live;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Sort;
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

	public GuestService(GuestRepository guests, AuditService audit, Live live) {
		this.live = live;
		this.guests = guests;
		this.audit = audit;
	}

	@Transactional(readOnly = true)
	public List<GuestDto> search(String q, String nationality, Boolean vip, Boolean blacklisted) {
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

	/** UTF-8 CSV with a BOM (opens correctly in Excel). ID numbers are never exported. */
	@Transactional
	public byte[] exportCsv() {
		List<Guest> all = guests.findAll(Sort.by("name"));
		StringBuilder sb = new StringBuilder("﻿name,email,phone,nationality,loyalty,stays,vip\n");
		for (Guest g : all) {
			sb.append(String.join(",", cell(g.getName()), cell(g.getEmail()), cell(g.getPhone()), cell(g.getNationality()),
					cell(String.valueOf(g.getLoyalty())), cell(String.valueOf(g.getStays())), cell(g.isVip() ? "yes" : "no"))).append('\n');
		}
		audit.record(AuditCat.GUEST_DATA, "guest.export", null,
				new Text("Exported guest list (CSV, " + all.size() + ")", "Liste clients exportée (CSV, " + all.size() + ")"), Risk.MEDIUM);
		return sb.toString().getBytes(StandardCharsets.UTF_8);
	}

	public Guest find(UUID id) {
		return guests.findById(id).orElseThrow(() -> ApiException.notFound("Guest"));
	}

	/** Quotes the value and neutralises spreadsheet formulas (=, +, -, @). */
	static String cell(String v) {
		if (v == null) {
			return "\"\"";
		}
		String s = v;
		if (!s.isEmpty() && "=+-@".indexOf(s.charAt(0)) >= 0 && !s.matches("[+-]?[0-9 ]+")) {
			s = "'" + s;
		}
		return "\"" + s.replace("\"", "\"\"") + "\"";
	}

	private static String blank(String s) {
		return s == null || s.isBlank() ? null : s.trim();
	}
}
