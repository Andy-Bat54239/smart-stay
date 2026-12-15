package ga.lephilo.smartstay.billing;

import ga.lephilo.smartstay.notifications.NoticeService;
import ga.lephilo.smartstay.notifications.NoticeKind;
import ga.lephilo.smartstay.events.Topic;
import ga.lephilo.smartstay.events.Live;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import ga.lephilo.smartstay.access.Perm;
import ga.lephilo.smartstay.activity.ActivityKind;
import ga.lephilo.smartstay.activity.ActivityService;
import ga.lephilo.smartstay.audit.AuditCat;
import ga.lephilo.smartstay.audit.AuditService;
import ga.lephilo.smartstay.audit.AuditService.Text;
import ga.lephilo.smartstay.audit.Risk;
import ga.lephilo.smartstay.auth.CurrentUser;
import ga.lephilo.smartstay.auth.SessionUser;
import ga.lephilo.smartstay.billing.BillingDtos.ChargeDto;
import ga.lephilo.smartstay.billing.BillingDtos.FolioDto;
import ga.lephilo.smartstay.billing.BillingDtos.FolioRecord;
import ga.lephilo.smartstay.billing.BillingDtos.MethodTotal;
import ga.lephilo.smartstay.billing.BillingDtos.NewCharge;
import ga.lephilo.smartstay.billing.BillingDtos.NewDiscount;
import ga.lephilo.smartstay.billing.BillingDtos.NewPayment;
import ga.lephilo.smartstay.billing.BillingDtos.NewRefund;
import ga.lephilo.smartstay.billing.BillingDtos.PaymentDto;
import ga.lephilo.smartstay.billing.BillingDtos.PromoDto;
import ga.lephilo.smartstay.billing.BillingDtos.Reconciliation;
import ga.lephilo.smartstay.common.PageOf;
import ga.lephilo.smartstay.common.ApiException;
import ga.lephilo.smartstay.common.Csv;
import ga.lephilo.smartstay.common.HotelClock;
import ga.lephilo.smartstay.common.Money;
import ga.lephilo.smartstay.guests.Guest;
import ga.lephilo.smartstay.reservations.ReservationService;
import ga.lephilo.smartstay.reservations.ReservationDtos.ReservationDto;
import ga.lephilo.smartstay.guests.GuestRepository;
import ga.lephilo.smartstay.messaging.GuestNotifier;
import ga.lephilo.smartstay.messaging.Template;
import ga.lephilo.smartstay.reservations.ResStatus;
import ga.lephilo.smartstay.reservations.Reservation;
import ga.lephilo.smartstay.reservations.ReservationRepository;

/**
 * Charges, discounts, payments and refunds on folios, the payment ledger and reconciliation.
 * Every amount is checked here against the folio computed on the server; the client's totals are
 * never trusted. Each change is audited (discounts and refunds as medium risk, discounts over 15 %
 * as high) inside its own transaction.
 */
@Service
public class BillingService {

	/** Discounts above this percentage are flagged high risk (the frontend warns about it). */
	static final int HIGH_RISK_DISCOUNT = 15;

	private final BillingAccess access;
	private final FolioService folios;
	private final ChargeRepository charges;
	private final PaymentRepository payments;
	private final PromoCodeRepository promos;
	private final ReservationRepository reservations;
	private final GuestRepository guests;
	private final AuditService audit;
	private final ActivityService activity;
	private final GuestNotifier notifier;
	private final HotelClock clock;
	private final NoticeService notices;
	private final Live live;

	private final ReservationService reservationService;

	public BillingService(BillingAccess access, FolioService folios, ChargeRepository charges, PaymentRepository payments,
			PromoCodeRepository promos, ReservationRepository reservations, GuestRepository guests, AuditService audit,
			ActivityService activity, GuestNotifier notifier, HotelClock clock, NoticeService notices, Live live,
			ReservationService reservationService) {
		this.reservationService = reservationService;
		this.notices = notices;
		this.live = live;
		this.access = access;
		this.folios = folios;
		this.charges = charges;
		this.payments = payments;
		this.promos = promos;
		this.reservations = reservations;
		this.guests = guests;
		this.audit = audit;
		this.activity = activity;
		this.notifier = notifier;
		this.clock = clock;
	}

	// ── Folio ────────────────────────────────────────────────────────────────

	/** Every booking with its folio totals, without the booking note (billing doesn't need it). Staff only. */
	@Transactional(readOnly = true)
	public List<ReservationDto> folios(boolean current) {
		access.requireStaff(CurrentUser.require(), Perm.VIEW);
		return reservationService.list(null, null, null, null, current).stream().map(BillingService::withoutNote).toList();
	}

	/**
	 * The whole history of {@link #folios}, one page at a time; {@code q} matches ref, guest name and room number.
	 * Without a filter: every booking, newest first. With one: the billing page's list, largest balance first.
	 */
	@Transactional(readOnly = true)
	public PageOf<ReservationDto> folioPage(String q, FolioFilter filter, int page, int size) {
		access.requireStaff(CurrentUser.require(), Perm.VIEW);
		if (filter != null) {
			PageOf<ReservationDto> list = reservationService.folioPage(q, filter, page, size);
			return new PageOf<>(list.items().stream().map(BillingService::withoutNote).toList(), list.total(), list.page(), list.size());
		}
		ReservationService.ReservationPage found = reservationService.page(q, null, null, null, null, null, page, size);
		return new PageOf<>(found.items().stream().map(BillingService::withoutNote).toList(), found.total(), found.page(), found.size());
	}

	/** One booking with its charges and payments, however old: what the billing page needs for a folio outside its store. */
	@Transactional(readOnly = true)
	public FolioRecord folioRecord(UUID reservationId) {
		access.requireStaff(CurrentUser.require(), Perm.VIEW);
		return new FolioRecord(withoutNote(reservationService.get(reservationId)), charges(reservationId, false), folio(reservationId).payments());
	}

	private static ReservationDto withoutNote(ReservationDto r) {
		return new ReservationDto(r.id(), r.ref(), r.guestId(), r.guestName(), r.roomId(), r.roomNumber(), r.roomType(), r.checkIn(),
				r.checkOut(), r.nights(), r.adults(), r.status(), r.channel(), r.addOns(), r.nightlyRate(), r.total(), r.paid(), r.balance(),
				null, r.createdAt(), r.vatRate(), r.serviceRate());
	}

	@Transactional(readOnly = true)
	public FolioDto folio(UUID reservationId) {
		Reservation r = access.reservation(reservationId, Perm.VIEW);
		return folios.folio(r, guestName(r));
	}

	// ── Charges and discounts ────────────────────────────────────────────────

	@Transactional
	public ChargeDto addCharge(UUID reservationId, NewCharge n) {
		if (n.kind() == ChargeKind.DISCOUNT) {
			throw ApiException.badRequest("use-discount", "Give discounts with the discount action");
		}
		Reservation r = open(access.reservation(reservationId, Perm.EDIT));
		String en = n.en().trim();
		String fr = n.fr() == null || n.fr().isBlank() ? en : n.fr().trim();
		Charge c = charges.save(new Charge(r.getId(), Instant.now(), en, fr, n.amount(), n.kind(), null, CurrentUser.require().id()));
		audit.record(AuditCat.BILLING, "billing.charge", r.getRef(),
				new Text("Charge " + Money.fcfa(c.getAmount()) + " on " + r.getRef() + ": " + en,
						"Débit " + Money.fcfa(c.getAmount()) + " sur " + r.getRef() + " : " + fr), null);
		live.changed(Topic.BILLING, Topic.RESERVATIONS);
		return ChargeDto.of(c);
	}

	@Transactional
	public ChargeDto addDiscount(UUID reservationId, NewDiscount n) {
		Reservation r = open(access.reservation(reservationId, Perm.EDIT));
		PromoCode promo = null;
		int pct;
		if (n.code() != null && !n.code().isBlank()) {
			promo = promos.findById(n.code().trim().toUpperCase()).filter(PromoCode::isActive)
					.orElseThrow(() -> ApiException.badRequest("unknown-promo-code", "Unknown promo code: " + n.code()));
			pct = promo.getPct();
		}
		else if (n.pct() != null) {
			pct = n.pct();
		}
		else {
			throw ApiException.badRequest("discount-required", "Enter a promo code or a percentage");
		}
		long subtotal = folios.summary(r).subtotal();
		long amount = -Math.round(subtotal * (pct / 100.0));
		if (amount >= 0) {
			throw ApiException.conflict("nothing-to-discount", r.getRef() + " has nothing to discount");
		}
		String en = promo != null ? promo.getEn() : "Discount " + pct + "%";
		String fr = promo != null ? promo.getFr() : "Remise " + pct + " %";
		Charge c = charges.save(new Charge(r.getId(), Instant.now(), en, fr, amount, ChargeKind.DISCOUNT,
				promo == null ? null : promo.getCode(), CurrentUser.require().id()));
		audit.record(AuditCat.BILLING, "billing.discount", r.getRef(),
				new Text("Discount " + pct + "% (" + Money.fcfa(-amount) + ") on " + r.getRef() + ": " + en,
						"Remise " + pct + " % (" + Money.fcfa(-amount) + ") sur " + r.getRef() + " : " + fr),
				pct > HIGH_RISK_DISCOUNT ? Risk.HIGH : Risk.MEDIUM);
		live.changed(Topic.BILLING, Topic.RESERVATIONS);
		return ChargeDto.of(c);
	}

	// ── Payments and refunds ─────────────────────────────────────────────────

	/** Cash, card or bank transfer taken by staff. Mobile money goes through the gateway instead. */
	@Transactional
	public PaymentDto recordPayment(UUID reservationId, NewPayment n) {
		if (n.method().isMobileMoney()) {
			throw ApiException.badRequest("use-mobile-money", n.method().en() + " payments are requested on the guest's phone");
		}
		PaymentKind kind = n.kind() == null ? PaymentKind.PAYMENT : n.kind();
		if (kind == PaymentKind.REFUND) {
			throw ApiException.badRequest("use-refund", "Record refunds with the refund action");
		}
		Reservation r = open(access.reservation(reservationId, Perm.EDIT));
		checkWithinBalance(r, n.amount());
		String ref = n.ref() == null || n.ref().isBlank() ? nextRef() : n.ref().trim();
		if (payments.exists((p, q, cb) -> cb.equal(p.get("ref"), ref))) {
			throw ApiException.conflict("duplicate-payment-ref", "A payment with reference " + ref + " is already recorded");
		}
		SessionUser me = CurrentUser.require();
		Payment p = payments.saveAndFlush(new Payment(r.getId(), Instant.now(), n.method(), n.amount(), ref, kind, blank(n.payer()), null, null, me.id()));
		paymentRecorded(r, p, false);
		return PaymentDto.of(p, r.getRef(), guestName(r));
	}

	/**
	 * Records the payment of a succeeded mobile-money request. Called once per intent, under its row lock;
	 * the unique {@code payment.intent_id} is the last guard against a second payment.
	 */
	@Transactional
	public Payment recordGatewayPayment(UUID reservationId, UUID intentId, PayMethod method, long amount, PaymentKind kind, String payer,
			String operatorRef, UUID requestedBy) {
		Reservation r = reservations.findById(reservationId).orElseThrow(() -> ApiException.notFound("Reservation"));
		Payment p = payments.saveAndFlush(new Payment(r.getId(), Instant.now(), method, amount, nextRef(), kind, payer,
				operatorRef == null ? null : "Operator ref " + operatorRef, intentId, requestedBy));
		paymentRecorded(r, p, true);
		return p;
	}

	@Transactional
	public PaymentDto refund(UUID reservationId, NewRefund n) {
		SessionUser me = CurrentUser.require();
		Reservation r = access.reservation(reservationId, Perm.EDIT);
		if (!BillingAccess.mayRefund(me.role())) {
			throw new ApiException(HttpStatus.FORBIDDEN, "refund-not-allowed", "Only finance, managers and admins can refund");
		}
		long paid = folios.summary(r).paid();
		if (n.amount() > paid) {
			throw ApiException.conflict("refund-exceeds-paid", "At most " + Money.fcfa(Math.max(0, paid)) + " can be refunded on " + r.getRef());
		}
		Payment p = payments.saveAndFlush(new Payment(r.getId(), Instant.now(), n.method(), -n.amount(), nextRef(), PaymentKind.REFUND, null,
				blank(n.reason()), null, me.id()));
		String name = guestName(r);
		activity.log(ActivityKind.PAYMENT, "Refund " + Money.fcfa(n.amount()) + " · " + n.method().en() + " · " + r.getRef(),
				"Remboursement " + Money.fcfa(n.amount()) + " · " + n.method().fr() + " · " + r.getRef());
		audit.record(AuditCat.BILLING, "billing.refund", r.getRef(),
				new Text("Refunded " + Money.fcfa(n.amount()) + " by " + n.method().en() + " on " + r.getRef() + " (" + name + ")"
						+ (p.getNote() == null ? "" : ": " + p.getNote()),
						"Remboursement de " + Money.fcfa(n.amount()) + " par " + n.method().fr() + " sur " + r.getRef() + " (" + name + ")"
								+ (p.getNote() == null ? "" : " : " + p.getNote())),
				Risk.MEDIUM);
		live.changed(Topic.BILLING, Topic.RESERVATIONS);
		return PaymentDto.of(p, r.getRef(), name);
	}

	private void paymentRecorded(Reservation r, Payment p, boolean byGateway) {
		String what = p.getKind() == PaymentKind.DEPOSIT ? "Deposit" : "Payment";
		String quoi = p.getKind() == PaymentKind.DEPOSIT ? "Acompte" : "Paiement";
		activity.log(ActivityKind.PAYMENT, what + " " + Money.fcfa(p.getAmount()) + " · " + p.getMethod().en() + " · " + r.getRef(),
				quoi + " " + Money.fcfa(p.getAmount()) + " · " + p.getMethod().fr() + " · " + r.getRef());
		Text text = new Text(what + " " + Money.fcfa(p.getAmount()) + " by " + p.getMethod().en() + " on " + r.getRef() + " (" + p.getRef() + ")",
				quoi + " " + Money.fcfa(p.getAmount()) + " par " + p.getMethod().fr() + " sur " + r.getRef() + " (" + p.getRef() + ")");
		if (byGateway) {
			audit.recordSystem(AuditCat.BILLING, "billing.payment", r.getRef(), text, null);
			String name = guestName(r);
			notices.post(NoticeKind.PAYMENT, NoticeService.FINANCE,
					p.getMethod().en() + " payment " + Money.fcfa(p.getAmount()) + " received · " + r.getRef() + " (" + name + ")",
					"Paiement " + p.getMethod().fr() + " de " + Money.fcfa(p.getAmount()) + " reçu · " + r.getRef() + " (" + name + ")");
		}
		else {
			audit.record(AuditCat.BILLING, "billing.payment", r.getRef(), text, null);
		}
		long balance = Math.max(0, folios.summary(r).balance());
		notifier.send(r.getGuestId(), Template.PAYMENT_RECEIPT, Map.of("ref", r.getRef(), "payRef", p.getRef(), "amount", Money.fcfa(p.getAmount()),
				"method", GuestNotifier.text(StringUtils.capitalize(p.getMethod().en()), StringUtils.capitalize(p.getMethod().fr())), "balance", Money.fcfa(balance)));
		live.changed(Topic.BILLING, Topic.RESERVATIONS);
	}

	/** Refuses a payment larger than what is still due. */
	public long balance(Reservation r) {
		return folios.summary(r).balance();
	}

	public void checkWithinBalance(Reservation r, long amount) {
		long balance = folios.summary(r).balance();
		if (amount > balance) {
			throw ApiException.conflict("amount-exceeds-balance", balance <= 0 ? r.getRef() + " is already paid"
					: "At most " + Money.fcfa(balance) + " is due on " + r.getRef());
		}
	}

	/** Charges and payments are refused on cancelled bookings (refunds are still allowed). */
	public static Reservation open(Reservation r) {
		if (r.getStatus() == ResStatus.CANCELLED) {
			throw ApiException.conflict("reservation-closed", r.getRef() + " is cancelled");
		}
		return r;
	}

	// ── Ledger and reconciliation ────────────────────────────────────────────

	@Transactional(readOnly = true)
	public List<PaymentDto> ledger(LocalDate from, LocalDate to, PayMethod method, boolean current) {
		access.requireStaff(CurrentUser.require(), Perm.VIEW);
		Specification<Payment> spec = ledgerFilter(from, to, method);
		if (current) {
			List<UUID> ids = reservationService.currentIds();
			spec = spec.and((p, q, cb) -> ids.isEmpty() ? cb.disjunction() : p.get("reservationId").in(ids));
		}
		return paymentDtos(payments.findAll(spec, Sort.by(Sort.Direction.DESC, "at")));
	}

	/** One page of the ledger, newest first. */
	@Transactional(readOnly = true)
	public PageOf<PaymentDto> ledgerPage(LocalDate from, LocalDate to, PayMethod method, int page, int size) {
		access.requireStaff(CurrentUser.require(), Perm.VIEW);
		Page<Payment> result = payments.findAll(ledgerFilter(from, to, method), PageOf.request(page, size, Sort.by(Sort.Direction.DESC, "at", "id")));
		return PageOf.of(result, paymentDtos(result.getContent()));
	}

	private Specification<Payment> ledgerFilter(LocalDate from, LocalDate to, PayMethod method) {
		Specification<Payment> spec = between(from, to);
		if (method != null) {
			spec = spec.and((p, q, cb) -> cb.equal(p.get("method"), method));
		}
		return spec;
	}

	/**
	 * The financial report (CSV) over the whole history: every folio not cancelled, the largest balance first, then
	 * the whole payment ledger, newest first, in hotel time. Audited.
	 */
	@Transactional
	public byte[] exportCsv() {
		access.requireStaff(CurrentUser.require(), Perm.VIEW);
		List<Reservation> list = reservations.findAll((r, q, cb) -> cb.notEqual(r.get("status"), ResStatus.CANCELLED));
		Map<UUID, FolioService.Summary> money = folios.summaries(list);
		Map<UUID, String> names = guests.findAllById(list.stream().map(Reservation::getGuestId).collect(Collectors.toSet())).stream()
				.collect(Collectors.toMap(Guest::getId, Guest::getName));
		List<Reservation> sorted = list.stream().sorted(Comparator.comparingLong((Reservation r) -> money.get(r.getId()).balance())
				.thenComparing(Reservation::getCheckIn).thenComparing(Reservation::getRef).reversed()).toList();
		Csv csv = new Csv().header("Ref", "Guest", "Check-in", "Check-out", "Subtotal", "Tax", "Total", "Paid", "Balance", "Status");
		for (Reservation r : sorted) {
			FolioService.Summary f = money.get(r.getId());
			csv.row(r.getRef(), names.get(r.getGuestId()), r.getCheckIn(), r.getCheckOut(), f.subtotal(), f.tax(), f.total(), f.paid(), f.balance(),
					r.getStatus().wire());
		}
		List<PaymentDto> ledger = ledger(null, null, null, false);
		DateTimeFormatter time = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(clock.zone());
		csv.row().header("Date", "Ref", "Method", "Type", "Amount", "Transaction");
		for (PaymentDto p : ledger) {
			csv.row(time.format(p.at()), p.reservationRef(), p.method().wire(), p.kind().wire(), p.amount(), p.ref());
		}
		audit.record(AuditCat.BILLING, "billing.export", null,
				new Text("Exported the financial report (CSV, " + sorted.size() + " folios, " + ledger.size() + " payments)",
						"Rapport financier exporté (CSV, " + sorted.size() + " factures, " + ledger.size() + " paiements)"), Risk.MEDIUM);
		return csv.bytes();
	}

	private List<PaymentDto> paymentDtos(List<Payment> list) {
		Map<UUID, Reservation> res = reservations.findAllById(list.stream().map(Payment::getReservationId).collect(Collectors.toSet())).stream()
				.collect(Collectors.toMap(Reservation::getId, r -> r));
		Map<UUID, String> names = guests.findAllById(res.values().stream().map(Reservation::getGuestId).collect(Collectors.toSet())).stream()
				.collect(Collectors.toMap(Guest::getId, Guest::getName));
		List<PaymentDto> out = new ArrayList<>(list.size());
		for (Payment p : list) {
			Reservation r = res.get(p.getReservationId());
			out.add(PaymentDto.of(p, r.getRef(), names.get(r.getGuestId())));
		}
		return out;
	}

	/**
	 * Totals by method for [from, to] (hotel days, default the last 30 days), and the amount still
	 * outstanding on stays that are not over.
	 */
	@Transactional(readOnly = true)
	public Reconciliation reconciliation(LocalDate from, LocalDate to, long pendingMobileMoney) {
		access.requireStaff(CurrentUser.require(), Perm.VIEW);
		LocalDate end = to == null ? clock.today() : to;
		LocalDate start = from == null ? end.minusDays(29) : from;
		if (start.isAfter(end)) {
			throw ApiException.badRequest("invalid-range", "The start date is after the end date");
		}
		List<Payment> list = payments.findAll(between(start, end));
		List<MethodTotal> byMethod = new ArrayList<>();
		for (PayMethod m : PayMethod.values()) {
			List<Payment> mine = list.stream().filter(p -> p.getMethod() == m).toList();
			byMethod.add(new MethodTotal(m, mine.size(), mine.stream().mapToLong(Payment::getAmount).sum()));
		}
		long collected = list.stream().filter(p -> p.getAmount() > 0).mapToLong(Payment::getAmount).sum();
		long refunds = list.stream().filter(p -> p.getAmount() < 0).mapToLong(p -> -p.getAmount()).sum();
		long deposits = list.stream().filter(p -> p.getKind() == PaymentKind.DEPOSIT).mapToLong(Payment::getAmount).sum();
		List<Reservation> live = reservations.findAll((r, q, cb) -> r.get("status").in(ResStatus.PENDING, ResStatus.CONFIRMED, ResStatus.CHECKED_IN));
		long outstanding = folios.summaries(live).values().stream().mapToLong(s -> Math.max(0, s.balance())).sum();
		return new Reconciliation(start, end, byMethod, collected, refunds, deposits, collected - refunds, outstanding, pendingMobileMoney);
	}

	/** Every extra charge and discount, or one booking's, oldest first (the frontend builds folios from them). */
	@Transactional(readOnly = true)
	public List<ChargeDto> charges(UUID reservationId, boolean current) {
		access.requireStaff(CurrentUser.require(), Perm.VIEW);
		List<Charge> list;
		if (reservationId != null) {
			list = charges.findByReservationIdOrderByAt(reservationId);
		}
		else if (current) {
			List<UUID> ids = reservationService.currentIds();
			list = ids.isEmpty() ? List.of() : charges.findByReservationIdInOrderByAt(ids);
		}
		else {
			list = charges.findAll(Sort.by("at"));
		}
		return list.stream().map(ChargeDto::of).toList();
	}

	@Transactional(readOnly = true)
	/** The codes staff can apply; those who manage them also see the ones turned off. */
	public List<PromoDto> promoCodes() {
		SessionUser me = CurrentUser.require();
		access.requireStaff(me, Perm.VIEW);
		return (BillingAccess.mayRefund(me.role()) ? promos.findAllByOrderByCode() : promos.findByActiveTrueOrderByCode()).stream()
				.map(PromoDto::of).toList();
	}

	// ── Helpers ──────────────────────────────────────────────────────────────

	private Specification<Payment> between(LocalDate from, LocalDate to) {
		ZoneId zone = clock.zone();
		Specification<Payment> spec = (p, q, cb) -> cb.conjunction();
		if (from != null) {
			Instant start = from.atStartOfDay(zone).toInstant();
			spec = spec.and((p, q, cb) -> cb.greaterThanOrEqualTo(p.get("at"), start));
		}
		if (to != null) {
			Instant end = to.plusDays(1).atStartOfDay(zone).toInstant();
			spec = spec.and((p, q, cb) -> cb.lessThan(p.get("at"), end));
		}
		return spec;
	}

	private String nextRef() {
		return "TX" + payments.nextRef();
	}

	private String guestName(Reservation r) {
		return guests.findById(r.getGuestId()).map(Guest::getName).orElse("—");
	}

	private static String blank(String s) {
		return s == null || s.isBlank() ? null : s.trim();
	}
}
