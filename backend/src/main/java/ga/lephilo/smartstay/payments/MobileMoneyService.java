package ga.lephilo.smartstay.payments;

import ga.lephilo.smartstay.notifications.NoticeService;
import ga.lephilo.smartstay.notifications.NoticeKind;
import ga.lephilo.smartstay.events.Topic;
import ga.lephilo.smartstay.events.Live;
import ga.lephilo.smartstay.access.Role;
import java.util.Set;
import java.util.EnumSet;
import java.time.Instant;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ga.lephilo.smartstay.access.Perm;
import ga.lephilo.smartstay.audit.AuditCat;
import ga.lephilo.smartstay.audit.AuditService;
import ga.lephilo.smartstay.audit.AuditService.Text;
import ga.lephilo.smartstay.audit.Risk;
import ga.lephilo.smartstay.auth.CurrentUser;
import ga.lephilo.smartstay.auth.SessionUser;
import ga.lephilo.smartstay.billing.BillingAccess;
import ga.lephilo.smartstay.billing.BillingService;
import ga.lephilo.smartstay.billing.PaymentKind;
import ga.lephilo.smartstay.common.ApiException;
import ga.lephilo.smartstay.common.Money;
import ga.lephilo.smartstay.guests.Guest;
import ga.lephilo.smartstay.guests.GuestRepository;
import ga.lephilo.smartstay.payments.MobileMoneyDtos.IntentDto;
import ga.lephilo.smartstay.payments.MobileMoneyDtos.NewMobileMoney;
import ga.lephilo.smartstay.payments.MobileMoneyGateway.CallbackEvent;
import ga.lephilo.smartstay.payments.MobileMoneyGateway.InvalidCallbackException;
import ga.lephilo.smartstay.payments.MobileMoneyGateway.Outcome;
import ga.lephilo.smartstay.payments.MobileMoneyGateway.PushRequest;
import ga.lephilo.smartstay.reservations.Reservation;
import ga.lephilo.smartstay.reservations.ReservationRepository;

/**
 * Airtel/Moov Money: a push request to the payer's phone ({@code payment_intent}), settled by polling,
 * by the provider's callback or by the background sweep, whichever comes first. Settling locks the
 * request row and only acts on a pending request, so each succeeded request becomes exactly one payment.
 */
@Service
public class MobileMoneyService {

	private static final Logger log = LoggerFactory.getLogger(MobileMoneyService.class);

	private final PaymentIntentRepository intents;
	private final MobileMoneyGateway gateway;
	private final BillingAccess access;
	private final BillingService billing;
	private final GuestRepository guests;
	private final AuditService audit;
	private final PaymentsProperties props;
	private final ReservationRepository reservations;
	private final NoticeService notices;
	private final Live live;

	public MobileMoneyService(PaymentIntentRepository intents, MobileMoneyGateway gateway, BillingAccess access, BillingService billing,
			GuestRepository guests, AuditService audit, PaymentsProperties props, ReservationRepository reservations, NoticeService notices, Live live) {
		this.notices = notices;
		this.live = live;
		this.reservations = reservations;
		this.intents = intents;
		this.gateway = gateway;
		this.access = access;
		this.billing = billing;
		this.guests = guests;
		this.audit = audit;
		this.props = props;
	}

	/**
	 * Sends a push request. Retrying with the same {@code Idempotency-Key} returns the first request
	 * instead of charging the guest twice.
	 */
	@Transactional(noRollbackFor = ApiException.class)
	public IntentDto start(NewMobileMoney n, String idempotencyKey) {
		SessionUser me = CurrentUser.require();
		String key = idempotencyKey == null || idempotencyKey.isBlank() ? UUID.randomUUID().toString() : idempotencyKey.trim();
		if (key.length() > 100) {
			throw ApiException.badRequest("invalid-idempotency-key", "Idempotency-Key is too long");
		}
		var earlier = intents.findByCreatedByAndIdempotencyKey(me.id(), key);
		if (earlier.isPresent()) {
			PaymentIntent i = earlier.get();
			if (!i.getReservationId().equals(n.reservationId()) || i.getAmount() != n.amount() || i.getMethod() != n.method()) {
				throw ApiException.conflict("idempotency-key-reused", "This Idempotency-Key was used for another payment");
			}
			return IntentDto.of(i);
		}
		if (!n.method().isMobileMoney()) {
			throw ApiException.badRequest("not-mobile-money", "Only Airtel Money and Moov Money are requested on a phone");
		}
		PaymentKind kind = n.kind() == null ? PaymentKind.PAYMENT : n.kind();
		if (kind == PaymentKind.REFUND) {
			throw ApiException.badRequest("use-refund", "Record refunds with the refund action");
		}
		Reservation r = BillingService.open(access.reservation(n.reservationId(), Perm.EDIT));
		billing.checkWithinBalance(r, n.amount());
		String phone = n.phone() != null && !n.phone().isBlank() ? n.phone() : guests.findById(r.getGuestId()).map(Guest::getPhone).orElse(null);
		if (phone == null || phone.isBlank()) {
			throw ApiException.badRequest("phone-required", "Enter the phone number to send the request to");
		}
		phone = phone.replaceAll("[^+0-9]", "");
		// a split bill sends several requests at once: to different phones, and together within the balance
		if (intents.existsByReservationIdAndStatusAndPhone(r.getId(), IntentStatus.PENDING, phone)) {
			throw ApiException.conflict("payment-in-progress", "A mobile-money request is already waiting for the PIN on this phone for " + r.getRef());
		}
		long waiting = intents.pendingTotal(r.getId());
		if (waiting > 0) {
			long balance = billing.balance(r);
			if (waiting + n.amount() > balance) {
				throw ApiException.conflict("pending-exceeds-balance", "Requests already waiting on " + r.getRef() + " come to " + Money.fcfa(waiting)
						+ "; at most " + Money.fcfa(Math.max(0, balance - waiting)) + " more can be asked");
			}
		}

		Instant now = Instant.now();
		PaymentIntent i = intents.saveAndFlush(new PaymentIntent(r.getId(), n.method(), gateway.provider(), phone, n.amount(), kind, key, me.id(),
				now.plus(props.mobileMoney().intentTtl())));
		String what = Money.fcfa(n.amount()) + " (" + n.method().en() + ") on " + r.getRef();
		String quoi = Money.fcfa(n.amount()) + " (" + n.method().fr() + ") sur " + r.getRef();
		try {
			i.setProviderRef(gateway.initiate(new PushRequest(i.getId(), n.method(), phone, n.amount(), r.getRef())));
		}
		catch (RuntimeException ex) {
			log.warn("Mobile-money request {} failed at {}", i.getId(), gateway.provider(), ex);
			i.fail("gateway-error", now);
			audit.record(AuditCat.BILLING, "payment.mobile-money.error", r.getRef(),
					new Text("Mobile-money request " + what + " could not be sent", "Demande mobile money " + quoi + " non envoyée"), null);
			throw new ApiException(HttpStatus.BAD_GATEWAY, "gateway-error", n.method().en() + " is not answering. Try again or use another method.");
		}
		audit.record(AuditCat.BILLING, "payment.mobile-money.request", r.getRef(),
				new Text("Mobile-money request " + what + " sent to " + IntentDto.of(i).phoneHint(),
						"Demande mobile money " + quoi + " envoyée au " + IntentDto.of(i).phoneHint()), null);
		return IntentDto.of(i);
	}

	/** The request, settled first if the provider has answered. */
	@Transactional
	public IntentDto get(UUID id) {
		PaymentIntent i = intents.findById(id).orElseThrow(() -> ApiException.notFound("Payment request"));
		access.reservation(i.getReservationId(), Perm.VIEW);
		if (i.isPending()) {
			return refresh(id);
		}
		return IntentDto.of(i);
	}

	/** Asks the provider about a pending request and settles it (also used by the sweep). */
	@Transactional
	public IntentDto refresh(UUID id) {
		PaymentIntent i = intents.lockById(id).orElseThrow(() -> ApiException.notFound("Payment request"));
		if (i.isPending()) {
			Outcome o = i.getProviderRef() == null ? new Outcome(MobileMoneyGateway.Result.PENDING, null, null) : gateway.status(i.getProviderRef());
			apply(i, o);
		}
		return IntentDto.of(i);
	}

	/** A provider callback: signature checked by the gateway, then settled like a poll. */
	@Transactional(noRollbackFor = ApiException.class)
	public IntentDto callback(String provider, String body, HttpHeaders headers) {
		if (!gateway.provider().equals(provider)) {
			throw ApiException.notFound("Payment provider");
		}
		CallbackEvent event;
		try {
			event = gateway.parseCallback(body, headers);
		}
		catch (InvalidCallbackException ex) {
			audit.recordSystem(AuditCat.BILLING, "payment.callback.rejected", provider,
					new Text("Rejected a " + provider + " payment callback: " + ex.getMessage(),
							"Rappel de paiement " + provider + " refusé : " + ex.getMessage()), Risk.HIGH);
			throw new ApiException(HttpStatus.UNAUTHORIZED, "invalid-signature", "Callback signature is not valid");
		}
		PaymentIntent found = intents.findByProviderAndProviderRef(provider, event.providerRef())
				.orElseThrow(() -> ApiException.notFound("Payment request"));
		PaymentIntent i = intents.lockById(found.getId()).orElseThrow();
		if (!i.isPending()) {
			if (event.outcome().result() != MobileMoneyGateway.Result.PENDING && !i.getStatus().name().equals(event.outcome().result().name())) {
				log.warn("Callback for {} says {} but it is already {}", event.providerRef(), event.outcome().result(), i.getStatus());
			}
			return IntentDto.of(i);
		}
		apply(i, event.outcome());
		return IntentDto.of(i);
	}

	public long pendingCount() {
		return intents.findPendingIds().size();
	}

	private void apply(PaymentIntent i, Outcome o) {
		Instant now = Instant.now();
		switch (o.result()) {
			case SUCCEEDED -> {
				i.succeed(now);
				String payer = reservations.findById(i.getReservationId()).flatMap(r -> guests.findById(r.getGuestId())).map(Guest::getName).orElse(null);
				billing.recordGatewayPayment(i.getReservationId(), i.getId(), i.getMethod(), i.getAmount(), i.getKind(), payer, o.operatorRef(),
						i.getCreatedBy());
			}
			case FAILED -> {
				i.fail(o.reason() == null ? "failed" : o.reason(), now);
				auditOutcome(i, "failed (" + i.getFailureReason() + ")", "échouée (" + i.getFailureReason() + ")");
			}
			case PENDING -> {
				if (now.isAfter(i.getExpiresAt())) {
					i.expire(now);
					auditOutcome(i, "expired: no answer from the guest", "expirée : pas de réponse du client");
				}
			}
		}
		intents.flush();
		live.changed(Topic.BILLING);
	}

	private void auditOutcome(PaymentIntent i, String en, String fr) {
		String ref = reservations.findById(i.getReservationId()).map(Reservation::getRef).orElse(null);
		Text text = new Text("Mobile-money request " + Money.fcfa(i.getAmount()) + " (" + i.getMethod().en() + ") " + en,
				"Demande mobile money " + Money.fcfa(i.getAmount()) + " (" + i.getMethod().fr() + ") " + fr);
		audit.recordSystem(AuditCat.BILLING, "payment.mobile-money." + i.getStatus().wire(), ref, text, null);
		notices.post(NoticeKind.PAYMENT, FAILED_PAYMENT, text.en() + " · " + ref, text.fr() + " · " + ref);
	}

	/** Who hears about a mobile-money request that failed: the desk that asked for it, and finance. */
	private static final Set<Role> FAILED_PAYMENT = EnumSet.of(Role.RECEPTIONIST, Role.FINANCE, Role.MANAGER);
}
