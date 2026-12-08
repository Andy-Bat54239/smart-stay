package ga.lephilo.smartstay.pricing;

import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Stay prices, same maths as {@code quote()} in frontend/src/data/store.tsx: room × nights + add-ons,
 * minus a percentage discount, plus tax (10 % in the prototype's invoices; {@code smartstay.pricing.tax-rate}).
 */
@Service
public class PricingService {

	/** An add-on line: unit price and how it is counted. */
	public record Extra(long unitPrice, AddOnPer per) {
	}

	public record Quote(int nights, long room, long extras, long discount, long subtotal, long tax, long total) {
	}

	private final double taxRate;

	public PricingService(@Value("${smartstay.pricing.tax-rate:0.10}") double taxRate) {
		this.taxRate = taxRate;
	}

	public double taxRate() {
		return taxRate;
	}

	public Quote quote(long nightly, int nights, int adults, List<Extra> extras, int discountPct) {
		long room = nightly * nights;
		long ex = extras.stream().mapToLong(e -> e.unitPrice() * e.per().quantity(adults, nights)).sum();
		long discount = Math.round((room + ex) * (discountPct / 100.0));
		long subtotal = room + ex - discount;
		long tax = Math.round(subtotal * taxRate);
		return new Quote(nights, room, ex, discount, subtotal, tax, subtotal + tax);
	}
}
