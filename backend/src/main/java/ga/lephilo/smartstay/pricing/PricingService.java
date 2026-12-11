package ga.lephilo.smartstay.pricing;

import java.util.List;

import org.springframework.stereotype.Service;

import ga.lephilo.smartstay.pricing.Taxes.Rates;
import ga.lephilo.smartstay.pricing.Taxes.TaxAmount;

/**
 * Stay prices, same maths as {@code quote()} in frontend/src/data/store.tsx: room × nights + add-ons,
 * minus a percentage discount, plus the tax lines in force now ({@link Taxes}, editable in Billing → settings).
 */
@Service
public class PricingService {

	/** An add-on line: unit price and how it is counted. */
	public record Extra(long unitPrice, AddOnPer per) {
	}

	/** {@code taxRate} is all tax lines together (0.1 = 10 %); {@code taxes} lists them. */
	public record Quote(int nights, long room, long extras, long discount, long subtotal, long tax, long total, double taxRate,
			List<TaxAmount> taxes) {
	}

	private final Taxes taxes;

	public PricingService(Taxes taxes) {
		this.taxes = taxes;
	}

	/** The rates a booking made now gets. */
	public Rates rates() {
		return taxes.current();
	}

	public Quote quote(long nightly, int nights, int adults, List<Extra> extras, int discountPct) {
		long room = nightly * nights;
		long ex = extras.stream().mapToLong(e -> e.unitPrice() * e.per().quantity(adults, nights)).sum();
		long discount = Math.round((room + ex) * (discountPct / 100.0));
		long subtotal = room + ex - discount;
		Rates rates = taxes.current();
		List<TaxAmount> lines = taxes.apply(subtotal, rates);
		long tax = lines.stream().mapToLong(TaxAmount::amount).sum();
		return new Quote(nights, room, ex, discount, subtotal, tax, subtotal + tax, rates.total(), lines);
	}
}
