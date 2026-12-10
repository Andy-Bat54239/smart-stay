package ga.lephilo.smartstay.billing;

import java.util.List;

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
import ga.lephilo.smartstay.common.ApiException;
import ga.lephilo.smartstay.events.Live;
import ga.lephilo.smartstay.events.Topic;
import ga.lephilo.smartstay.pricing.TaxLine;
import ga.lephilo.smartstay.pricing.TaxLineRepository;

/**
 * Billing settings: the tax lines (and promo codes). Reading needs billing view; changing them needs billing
 * edit and the finance, manager or admin role. Every change is audited. A tax change applies to bookings made
 * from now on: each booking keeps the rates it was made with.
 */
@Service
public class PriceSettings {

	/** A tax line; {@code rate} is a fraction (0.1 = 10 %). */
	public record TaxLineDto(String code, String en, String fr, double rate, boolean active, String updatedBy, java.time.Instant updatedAt) {

		static TaxLineDto of(TaxLine l) {
			return new TaxLineDto(l.getCode(), l.getEn(), l.getFr(), l.getBp() / 10_000.0, l.isActive(), l.getUpdatedBy(), l.getUpdatedAt());
		}
	}

	/** {@code rate} 0–0.30, to 0.01 % (one basis point). */
	public record TaxUpdate(Double rate, Boolean active) {
	}

	private final TaxLineRepository taxes;
	private final BillingAccess access;
	private final AuditService audit;
	private final Live live;

	public PriceSettings(TaxLineRepository taxes, BillingAccess access, AuditService audit, Live live) {
		this.taxes = taxes;
		this.access = access;
		this.audit = audit;
		this.live = live;
	}

	@Transactional(readOnly = true)
	public List<TaxLineDto> taxLines() {
		access.requireStaff(CurrentUser.require(), Perm.VIEW);
		return taxes.findAllByOrderBySort().stream().map(TaxLineDto::of).toList();
	}

	@Transactional
	public TaxLineDto updateTax(String code, TaxUpdate u) {
		SessionUser me = editor();
		TaxLine l = taxes.findById(code.toUpperCase()).orElseThrow(() -> ApiException.notFound("Tax line " + code));
		if (u == null || u.rate() == null || u.active() == null || u.rate().isNaN() || u.rate() < 0 || u.rate() > 0.30) {
			throw ApiException.badRequest("invalid-tax", "A tax rate is between 0 and 30 %");
		}
		int bp = (int) Math.round(u.rate() * 10_000);
		if (bp == l.getBp() && u.active() == l.isActive()) {
			return TaxLineDto.of(l);
		}
		int oldBp = l.getBp();
		boolean wasActive = l.isActive();
		l.update(bp, u.active(), me.name());
		audit.record(AuditCat.SETTINGS, "billing.tax", l.getCode(),
				new Text(l.getEn() + ": " + describe(oldBp, wasActive, false) + " → " + describe(bp, u.active(), false) + " (bookings made from now on)",
						l.getFr() + " : " + describe(oldBp, wasActive, true) + " → " + describe(bp, u.active(), true)
								+ " (réservations faites à partir de maintenant)"),
				Risk.MEDIUM);
		live.changed(Topic.BILLING);
		return TaxLineDto.of(l);
	}

	private SessionUser editor() {
		SessionUser me = CurrentUser.require();
		access.requireStaff(me, Perm.EDIT);
		if (!BillingAccess.mayRefund(me.role())) {
			throw new ApiException(HttpStatus.FORBIDDEN, "billing-settings-not-allowed", "Only finance, managers and admins change tax and promo codes");
		}
		return me;
	}

	private static String describe(int bp, boolean active, boolean fr) {
		return active ? pct(bp) : (fr ? "désactivée (" : "off (") + pct(bp) + ")";
	}

	static String pct(int bp) {
		return bp % 100 == 0 ? (bp / 100) + " %" : String.format(java.util.Locale.ROOT, "%.2f %%", bp / 100.0);
	}
}
