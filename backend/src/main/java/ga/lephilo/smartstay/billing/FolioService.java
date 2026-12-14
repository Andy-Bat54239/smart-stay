package ga.lephilo.smartstay.billing;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ga.lephilo.smartstay.billing.BillingDtos.FolioDto;
import ga.lephilo.smartstay.billing.BillingDtos.FolioLine;
import ga.lephilo.smartstay.billing.BillingDtos.PaymentDto;
import ga.lephilo.smartstay.pricing.AddOn;
import ga.lephilo.smartstay.pricing.AddOnRepository;
import ga.lephilo.smartstay.pricing.Taxes;
import ga.lephilo.smartstay.pricing.Taxes.TaxAmount;
import ga.lephilo.smartstay.reservations.BookedAddOn;
import ga.lephilo.smartstay.reservations.Reservation;
import ga.lephilo.smartstay.rooms.Room;
import ga.lephilo.smartstay.rooms.RoomRepository;

/**
 * The guest bill, same maths as {@code folio()} in frontend/src/data/store.tsx: room × nights, add-ons
 * and extra charges (discounts negative) make the subtotal; the booking's tax lines are added on top; payments (refunds
 * negative) are taken off to give the balance. The room line uses the rate kept on the booking.
 */
@Service
public class FolioService {

	/** Totals of one folio, for lists. */
	public record Summary(long subtotal, long tax, long total, long paid, long balance) {
	}

	private final ChargeRepository charges;
	private final PaymentRepository payments;
	private final AddOnRepository addOns;
	private final RoomRepository rooms;
	private final Taxes taxes;

	public FolioService(ChargeRepository charges, PaymentRepository payments, AddOnRepository addOns, RoomRepository rooms,
			Taxes taxes) {
		this.charges = charges;
		this.payments = payments;
		this.addOns = addOns;
		this.rooms = rooms;
		this.taxes = taxes;
	}

	@Transactional(readOnly = true)
	public FolioDto folio(Reservation r, String guestName) {
		List<FolioLine> lines = new ArrayList<>();
		int n = r.nights();
		String type = r.getRoomType().wire();
		Room room = r.getRoomId() == null ? null : rooms.findById(r.getRoomId()).orElse(null);
		lines.add(room != null
				? new FolioLine(type + " room " + room.getNumber(), "Chambre " + type + " " + room.getNumber(), n, r.getNightlyRate(), r.getNightlyRate() * n, "room", null)
				: new FolioLine(type + " room (to be assigned)", "Chambre " + type + " (à attribuer)", n, r.getNightlyRate(), r.getNightlyRate() * n, "room", null));
		Map<String, AddOn> catalogue = new HashMap<>();
		addOns.findAllById(r.getAddOns().stream().map(BookedAddOn::getAddOnId).toList()).forEach(a -> catalogue.put(a.getId(), a));
		for (BookedAddOn a : r.getAddOns()) {
			int qty = a.getPer().quantity(r.getAdults(), n);
			AddOn info = catalogue.get(a.getAddOnId());
			lines.add(new FolioLine(info == null ? a.getAddOnId() : info.getEn(), info == null ? a.getAddOnId() : info.getFr(), qty,
					a.getUnitPrice(), a.getUnitPrice() * qty, "addon", null));
		}
		for (Charge c : charges.findByReservationIdOrderByAt(r.getId())) {
			lines.add(new FolioLine(c.getEn(), c.getFr(), 1, c.getAmount(), c.getAmount(), c.getKind().wire(), c.getAt()));
		}
		long subtotal = lines.stream().mapToLong(FolioLine::amount).sum();
		List<TaxAmount> taxLines = taxes.apply(subtotal, r.getTaxRates());
		long tax = taxLines.stream().mapToLong(TaxAmount::amount).sum();
		long total = subtotal + tax;
		List<PaymentDto> pays = payments.findByReservationIdOrderByAt(r.getId()).stream()
				.map(p -> PaymentDto.of(p, r.getRef(), guestName)).toList();
		long paid = pays.stream().mapToLong(PaymentDto::amount).sum();
		long balance = total - paid;
		return new FolioDto(r.getId(), r.getRef(), "FAC-" + r.getRef().substring(3), guestName, r.getStatus(), lines, subtotal,
				r.getTaxRates().total(), taxLines, tax, total, pays, paid, balance, status(paid, balance));
	}

	/** Folio totals for many reservations in three queries. */
	@Transactional(readOnly = true)
	public Map<UUID, Summary> summaries(Collection<Reservation> list) {
		List<UUID> ids = list.stream().map(Reservation::getId).toList();
		Map<UUID, Long> extra = sums(ids.isEmpty() ? List.of() : charges.sumByReservation(ids));
		Map<UUID, Long> paid = sums(ids.isEmpty() ? List.of() : payments.sumByReservation(ids));
		Map<UUID, Summary> out = new HashMap<>();
		for (Reservation r : list) {
			long subtotal = stay(r) + extra.getOrDefault(r.getId(), 0L);
			long tax = Taxes.total(subtotal, r.getTaxRates());
			long p = paid.getOrDefault(r.getId(), 0L);
			out.put(r.getId(), new Summary(subtotal, tax, subtotal + tax, p, subtotal + tax - p));
		}
		return out;
	}

	public Summary summary(Reservation r) {
		return summaries(List.of(r)).get(r.getId());
	}

	/** Room and add-ons before tax. */
	public static long stay(Reservation r) {
		int n = r.nights();
		return r.getNightlyRate() * n + r.getAddOns().stream().mapToLong(a -> a.getUnitPrice() * a.getPer().quantity(r.getAdults(), n)).sum();
	}

	/** paid, partial or unpaid, as on the frontend's invoice. */
	public static String status(long paid, long balance) {
		return balance <= 0 ? "paid" : paid > 0 ? "partial" : "unpaid";
	}

	private static Map<UUID, Long> sums(List<Object[]> rows) {
		Map<UUID, Long> m = new HashMap<>();
		rows.forEach(row -> m.put((UUID) row[0], ((Number) row[1]).longValue()));
		return m;
	}

}
