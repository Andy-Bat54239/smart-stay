package ga.lephilo.smartstay.pricing;

import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The tax lines on a folio. Each line is {@code round(subtotal × rate)} on the subtotal (rooms, add-ons, charges,
 * discounts), the same maths as {@code taxesOf()} in frontend/src/data/store.tsx. New bookings take the
 * {@link #current()} rates; a booking keeps its own afterwards.
 */
@Service
public class Taxes {

	/** Rates in basis points (1000 = 10 %); 0 when the line is off. */
	public record Rates(int vatBp, int serviceBp) {

		public static final Rates LEGACY = new Rates(1000, 0);

		/** All lines together, as a fraction (0.15 = 15 %). */
		public double total() {
			return (vatBp + serviceBp) / 10_000.0;
		}
	}

	/** One tax line of a bill: its rate as a fraction and the amount. */
	public record TaxAmount(String code, String en, String fr, double rate, long amount) {
	}

	private final TaxLineRepository lines;

	public Taxes(TaxLineRepository lines) {
		this.lines = lines;
	}

	/** The rates a booking made now gets. */
	@Transactional(readOnly = true)
	public Rates current() {
		int vat = 0;
		int service = 0;
		for (TaxLine l : lines.findAll()) {
			if (!l.isActive()) {
				continue;
			}
			if (TaxLine.VAT.equals(l.getCode())) {
				vat = l.getBp();
			} else if (TaxLine.SERVICE.equals(l.getCode())) {
				service = l.getBp();
			}
		}
		return new Rates(vat, service);
	}

	/** The lines with an amount, in their order (a line at 0 % is left out). */
	@Transactional(readOnly = true)
	public List<TaxAmount> apply(long subtotal, Rates r) {
		List<TaxAmount> out = new ArrayList<>();
		for (TaxLine l : lines.findAllByOrderBySort()) {
			int bp = TaxLine.VAT.equals(l.getCode()) ? r.vatBp() : TaxLine.SERVICE.equals(l.getCode()) ? r.serviceBp() : 0;
			if (bp > 0) {
				out.add(new TaxAmount(l.getCode(), l.getEn(), l.getFr(), bp / 10_000.0, line(subtotal, bp)));
			}
		}
		return out;
	}

	/** The tax on a subtotal at these rates (the sum of the rounded lines). */
	public static long total(long subtotal, Rates r) {
		return line(subtotal, r.vatBp()) + line(subtotal, r.serviceBp());
	}

	private static long line(long subtotal, int bp) {
		return Math.round(subtotal * bp / 10_000.0);
	}
}
