package ga.lephilo.smartstay.billing;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ga.lephilo.smartstay.access.Perm;
import ga.lephilo.smartstay.audit.AuditCat;
import ga.lephilo.smartstay.audit.AuditService;
import ga.lephilo.smartstay.audit.AuditService.Text;
import ga.lephilo.smartstay.auth.CurrentUser;
import ga.lephilo.smartstay.auth.Lang;
import ga.lephilo.smartstay.billing.BillingDtos.FolioDto;
import ga.lephilo.smartstay.common.ApiException;
import ga.lephilo.smartstay.common.HotelClock;
import ga.lephilo.smartstay.common.HotelProperties;
import ga.lephilo.smartstay.common.Money;
import ga.lephilo.smartstay.guests.Guest;
import ga.lephilo.smartstay.guests.GuestRepository;
import ga.lephilo.smartstay.messaging.EmailSender;
import ga.lephilo.smartstay.messaging.GuestNotifier;
import ga.lephilo.smartstay.messaging.NotificationService;
import ga.lephilo.smartstay.messaging.Template;
import ga.lephilo.smartstay.reservations.Reservation;

/**
 * The invoice of a booking as a PDF, made on request (not stored): downloaded by staff with billing view or
 * by the guest for their own booking, or emailed to the guest by staff with billing edit.
 */
@Service
public class Invoices {

	public record InvoiceFile(String fileName, byte[] bytes) {
	}

	/** Where the invoice went. */
	public record Sent(String to, String invoiceNo) {
	}

	private final BillingAccess access;
	private final FolioService folios;
	private final GuestRepository guests;
	private final GuestNotifier notifier;
	private final NotificationService notifications;
	private final InvoicePdf pdf;
	private final HotelClock clock;
	private final AuditService audit;
	private final HotelProperties hotel;

	public Invoices(BillingAccess access, FolioService folios, GuestRepository guests, GuestNotifier notifier,
			NotificationService notifications, InvoicePdf pdf, HotelClock clock, AuditService audit, HotelProperties hotel) {
		this.hotel = hotel;
		this.access = access;
		this.folios = folios;
		this.guests = guests;
		this.notifier = notifier;
		this.notifications = notifications;
		this.pdf = pdf;
		this.clock = clock;
		this.audit = audit;
	}

	/** In {@code lang} (en/fr), or the guest's language. */
	@Transactional(readOnly = true)
	public InvoiceFile pdf(UUID reservationId, String lang) {
		Reservation r = access.reservation(reservationId, Perm.VIEW);
		Guest g = guest(r);
		Lang l = "fr".equalsIgnoreCase(lang) ? Lang.FR : "en".equalsIgnoreCase(lang) ? Lang.EN : notifier.lang(g.getId());
		return file(r, g, l);
	}

	/** Sent whatever the guest's contact preferences say: staff asked for it. Shows in the guest's message history. */
	@Transactional
	public Sent email(UUID reservationId) {
		access.requireStaff(CurrentUser.require(), Perm.EDIT);
		Reservation r = access.reservation(reservationId, Perm.EDIT);
		Guest g = guest(r);
		if (g.getEmail() == null || g.getEmail().isBlank()) {
			throw ApiException.badRequest("guest-no-email", g.getName() + " has no email address");
		}
		Lang lang = notifier.lang(g.getId());
		FolioDto f = folios.folio(r, g.getName());
		InvoiceFile file = file(r, g, lang);
		notifications.email(g.getEmail(), lang, Template.INVOICE,
				Map.of("name", g.getName(), "invoiceNo", f.invoiceNo(), "ref", r.getRef(), "total", Money.fcfa(f.total()),
						"balance", Money.fcfa(Math.max(0, f.balance())), "file", file.fileName(), "phone", hotel.phone()),
				g.getId(), List.of(new EmailSender.Attachment(file.fileName(), "application/pdf", file.bytes())));
		audit.record(AuditCat.GUEST_DATA, "billing.invoice.email", r.getRef(),
				new Text("Emailed invoice " + f.invoiceNo() + " to " + g.getName() + " (" + g.getEmail() + ")",
						"Facture " + f.invoiceNo() + " envoyée à " + g.getName() + " (" + g.getEmail() + ")"),
				null);
		return new Sent(g.getEmail(), f.invoiceNo());
	}

	private InvoiceFile file(Reservation r, Guest g, Lang lang) {
		FolioDto f = folios.folio(r, g.getName());
		return new InvoiceFile(f.invoiceNo() + ".pdf", pdf.render(f, r, lang, clock.today(), clock.zone()));
	}

	private Guest guest(Reservation r) {
		return guests.findById(r.getGuestId()).orElseThrow(() -> ApiException.notFound("Guest"));
	}
}
