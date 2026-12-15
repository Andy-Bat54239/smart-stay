package ga.lephilo.smartstay.billing;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import ga.lephilo.smartstay.access.Module;
import ga.lephilo.smartstay.reservations.ReservationDtos.ReservationDto;
import ga.lephilo.smartstay.access.Perm;
import ga.lephilo.smartstay.access.RequiresPermission;
import ga.lephilo.smartstay.common.HotelClock;
import ga.lephilo.smartstay.common.PageOf;
import ga.lephilo.smartstay.billing.BillingDtos.ChargeDto;
import ga.lephilo.smartstay.billing.BillingDtos.FolioDto;
import ga.lephilo.smartstay.billing.BillingDtos.FolioRecord;
import ga.lephilo.smartstay.billing.BillingDtos.NewCharge;
import ga.lephilo.smartstay.billing.BillingDtos.NewDiscount;
import ga.lephilo.smartstay.billing.BillingDtos.NewPayment;
import ga.lephilo.smartstay.billing.BillingDtos.NewRefund;
import ga.lephilo.smartstay.billing.BillingDtos.PaymentDto;
import ga.lephilo.smartstay.billing.BillingDtos.PromoDto;
import ga.lephilo.smartstay.billing.BillingDtos.Reconciliation;
import ga.lephilo.smartstay.payments.MobileMoneyService;
import jakarta.validation.Valid;

/**
 * Folios and the payment ledger. The folio is also open to guests for their own bookings, so it is
 * checked in {@link BillingAccess} rather than with {@code @RequiresPermission}.
 */
@RestController
public class BillingController {

	private final BillingService billing;
	private final MobileMoneyService mobileMoney;

	private final PriceSettings settings;
	private final Invoices invoices;
	private final HotelClock clock;

	public BillingController(BillingService billing, MobileMoneyService mobileMoney, PriceSettings settings, Invoices invoices,
			HotelClock clock) {
		this.clock = clock;
		this.invoices = invoices;
		this.settings = settings;
		this.billing = billing;
		this.mobileMoney = mobileMoney;
	}

	@GetMapping("/api/reservations/{id}/folio")
	public FolioDto folio(@PathVariable UUID id) {
		return billing.folio(id);
	}

	@PostMapping("/api/reservations/{id}/charges")
	@ResponseStatus(HttpStatus.CREATED)
	@RequiresPermission(module = Module.BILLING, level = Perm.EDIT)
	public ChargeDto charge(@PathVariable UUID id, @Valid @RequestBody NewCharge body) {
		return billing.addCharge(id, body);
	}

	@PostMapping("/api/reservations/{id}/discounts")
	@ResponseStatus(HttpStatus.CREATED)
	@RequiresPermission(module = Module.BILLING, level = Perm.EDIT)
	public ChargeDto discount(@PathVariable UUID id, @Valid @RequestBody NewDiscount body) {
		return billing.addDiscount(id, body);
	}

	@PostMapping("/api/reservations/{id}/payments")
	@ResponseStatus(HttpStatus.CREATED)
	@RequiresPermission(module = Module.BILLING, level = Perm.EDIT)
	public PaymentDto pay(@PathVariable UUID id, @Valid @RequestBody NewPayment body) {
		return billing.recordPayment(id, body);
	}

	@PostMapping("/api/reservations/{id}/refunds")
	@ResponseStatus(HttpStatus.CREATED)
	@RequiresPermission(module = Module.BILLING, level = Perm.EDIT)
	public PaymentDto refund(@PathVariable UUID id, @Valid @RequestBody NewRefund body) {
		return billing.refund(id, body);
	}

	@GetMapping("/api/payments")
	@RequiresPermission(module = Module.BILLING)
	public List<PaymentDto> ledger(@RequestParam(required = false) LocalDate from, @RequestParam(required = false) LocalDate to,
			@RequestParam(required = false) PayMethod method, @RequestParam(required = false) String scope) {
		return billing.ledger(from, to, method, "current".equals(scope));
	}

	/** The ledger one page at a time, newest first. */
	@GetMapping("/api/payments/page")
	@RequiresPermission(module = Module.BILLING)
	public PageOf<PaymentDto> ledgerPage(@RequestParam(required = false) LocalDate from, @RequestParam(required = false) LocalDate to,
			@RequestParam(required = false) PayMethod method, @RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "" + PageOf.DEFAULT_SIZE) int size) {
		return billing.ledgerPage(from, to, method, page, size);
	}

	@GetMapping("/api/charges")
	@RequiresPermission(module = Module.BILLING)
	public List<ChargeDto> charges(@RequestParam(required = false) UUID reservationId, @RequestParam(required = false) String scope) {
		return billing.charges(reservationId, "current".equals(scope));
	}

	@GetMapping("/api/billing/reconciliation")
	@RequiresPermission(module = Module.BILLING)
	public Reconciliation reconciliation(@RequestParam(required = false) LocalDate from, @RequestParam(required = false) LocalDate to) {
		return billing.reconciliation(from, to, mobileMoney.pendingCount());
	}

	/** Bookings with their folio totals, for staff who see billing but not reservations (finance). */
	@GetMapping("/api/billing/folios")
	@RequiresPermission(module = Module.BILLING)
	public List<ReservationDto> folios(@RequestParam(required = false) String scope) {
		return billing.folios("current".equals(scope));
	}

	@GetMapping("/api/billing/folios/page")
	@RequiresPermission(module = Module.BILLING)
	public PageOf<ReservationDto> folioPage(@RequestParam(required = false) String q, @RequestParam(required = false) FolioFilter filter,
			@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "" + PageOf.DEFAULT_SIZE) int size) {
		return billing.folioPage(q, filter, page, size);
	}

	/** One folio with its charges and payments, also when it is too old for {@code scope=current}. */
	@GetMapping("/api/billing/folios/{id}")
	@RequiresPermission(module = Module.BILLING)
	public FolioRecord folioRecord(@PathVariable UUID id) {
		return billing.folioRecord(id);
	}

	/** The financial report: every folio and the whole payment ledger, as CSV (audited). */
	@GetMapping("/api/billing/export.csv")
	@RequiresPermission(module = Module.BILLING)
	public ResponseEntity<byte[]> export() {
		return ResponseEntity.ok()
				.header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"financial-report-" + clock.today() + ".csv\"")
				.contentType(new MediaType("text", "csv", StandardCharsets.UTF_8)).body(billing.exportCsv());
	}

	@GetMapping("/api/reservations/{id}/invoice.pdf")
	public ResponseEntity<byte[]> invoice(@PathVariable UUID id, @RequestParam(required = false) String lang) {
		Invoices.InvoiceFile f = invoices.pdf(id, lang);
		return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
				.header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(f.fileName()).build().toString())
				.body(f.bytes());
	}

	@PostMapping("/api/reservations/{id}/invoice/email")
	@RequiresPermission(module = Module.BILLING, level = Perm.EDIT)
	public Invoices.Sent emailInvoice(@PathVariable UUID id) {
		return invoices.email(id);
	}

	@GetMapping("/api/tax-lines")
	@RequiresPermission(module = Module.BILLING)
	public List<PriceSettings.TaxLineDto> taxLines() {
		return settings.taxLines();
	}

	@PutMapping("/api/tax-lines/{code}")
	@RequiresPermission(module = Module.BILLING, level = Perm.EDIT)
	public PriceSettings.TaxLineDto updateTax(@PathVariable String code, @RequestBody PriceSettings.TaxUpdate body) {
		return settings.updateTax(code, body);
	}

	@GetMapping("/api/promo-codes")
	@RequiresPermission(module = Module.BILLING)
	public List<PromoDto> promoCodes() {
		return billing.promoCodes();
	}

	@PostMapping("/api/promo-codes")
	@ResponseStatus(HttpStatus.CREATED)
	@RequiresPermission(module = Module.BILLING, level = Perm.EDIT)
	public PromoDto addPromo(@RequestBody BillingDtos.PromoInput body) {
		return settings.addPromo(body);
	}

	@PatchMapping("/api/promo-codes/{code}")
	@RequiresPermission(module = Module.BILLING, level = Perm.EDIT)
	public PromoDto updatePromo(@PathVariable String code, @RequestBody BillingDtos.PromoInput body) {
		return settings.updatePromo(code, body);
	}
}
