package ga.lephilo.smartstay.billing;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

import org.openpdf.text.Document;
import org.openpdf.text.Element;
import org.openpdf.text.Font;
import org.openpdf.text.FontFactory;
import org.openpdf.text.PageSize;
import org.openpdf.text.Paragraph;
import org.openpdf.text.Phrase;
import org.openpdf.text.Rectangle;
import org.openpdf.text.pdf.PdfPCell;
import org.openpdf.text.pdf.PdfPTable;
import org.openpdf.text.pdf.PdfWriter;
import org.springframework.stereotype.Component;

import ga.lephilo.smartstay.auth.Lang;
import ga.lephilo.smartstay.billing.BillingDtos.FolioDto;
import ga.lephilo.smartstay.billing.BillingDtos.FolioLine;
import ga.lephilo.smartstay.billing.BillingDtos.PaymentDto;
import ga.lephilo.smartstay.common.HotelProperties;
import ga.lephilo.smartstay.common.Money;
import ga.lephilo.smartstay.pricing.Taxes.TaxAmount;
import ga.lephilo.smartstay.reservations.Reservation;

/** A folio as an A4 invoice in the guest's language, in the hotel's colours (as the report PDFs). */
@Component
class InvoicePdf {

	private static final Color FOREST = new Color(0x1f, 0x3d, 0x2f);
	private static final Color GOLD = new Color(0xb8, 0x8a, 0x2e);
	private static final Color CREAM = new Color(0xf6, 0xf1, 0xe6);
	private static final Color MUTED = new Color(0x6b, 0x6b, 0x6b);
	private static final Color LINE = new Color(0xe5, 0xe0, 0xd5);
	private static final DateTimeFormatter EN = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.UK);
	private static final DateTimeFormatter FR = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.FRANCE);

	private final HotelProperties hotel;

	InvoicePdf(HotelProperties hotel) {
		this.hotel = hotel;
	}

	byte[] render(FolioDto f, Reservation r, Lang lang, LocalDate issued, ZoneId zone) {
		boolean fr = lang == Lang.FR;
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		Document pdf = new Document(PageSize.A4, 40, 40, 40, 40);
		PdfWriter.getInstance(pdf, out);
		pdf.addTitle((fr ? "Facture " : "Invoice ") + f.invoiceNo());
		pdf.addAuthor("Auberge Le Philo");
		pdf.open();

		pdf.add(new Paragraph("AUBERGE LE PHILO", font(true, 10, GOLD)));
		pdf.add(new Paragraph(clean((fr ? hotel.directionsFr() : hotel.directionsEn()) + " · " + hotel.phone()), font(false, 8.5f, MUTED)));
		Paragraph title = new Paragraph((fr ? "Facture " : "Invoice ") + f.invoiceNo(), font(true, 20, FOREST));
		title.setSpacingBefore(14);
		pdf.add(title);

		PdfPTable head = new PdfPTable(2);
		head.setWidthPercentage(100);
		head.setSpacingBefore(8);
		head.addCell(plain(text(fr ? "Client" : "Guest", f.guestName(), fr) + "\n"
				+ text(fr ? "Réservation" : "Booking", f.ref(), fr), false));
		head.addCell(plain(text("Date", day(issued, lang), fr) + "\n"
				+ text(fr ? "Séjour" : "Stay", day(r.getCheckIn(), lang) + " – " + day(r.getCheckOut(), lang) + " (" + r.nights()
						+ (fr ? " nuit(s))" : " night(s))"), fr), true));
		pdf.add(head);

		PdfPTable lines = new PdfPTable(new float[] { 6, 1, 2.2f, 2.4f });
		lines.setWidthPercentage(100);
		lines.setSpacingBefore(14);
		lines.setHeaderRows(1);
		for (String h : fr ? new String[] { "Désignation", "Qté", "Prix unitaire", "Montant" } : new String[] { "Description", "Qty", "Unit price", "Amount" }) {
			PdfPCell c = cell(h, font(true, 8.5f, Color.WHITE), !h.startsWith("D"));
			c.setBackgroundColor(FOREST);
			lines.addCell(c);
		}
		for (FolioLine l : f.lines()) {
			Font body = font(false, 9, Color.BLACK);
			lines.addCell(cell(fr ? l.fr() : l.en(), body, false));
			lines.addCell(cell(Integer.toString(l.qty()), body, true));
			lines.addCell(cell(Money.fcfa(l.unit()), body, true));
			lines.addCell(cell(Money.fcfa(l.amount()), body, true));
		}
		pdf.add(lines);

		PdfPTable totals = new PdfPTable(new float[] { 6, 2.4f });
		totals.setWidthPercentage(55);
		totals.setHorizontalAlignment(Element.ALIGN_RIGHT);
		totals.setSpacingBefore(8);
		total(totals, fr ? "Sous-total" : "Subtotal", f.subtotal(), false);
		for (TaxAmount t : f.taxes()) {
			total(totals, (fr ? t.fr() : t.en()) + " " + pct(t.rate(), lang), t.amount(), false);
		}
		total(totals, fr ? "Total TTC" : "Total", f.total(), true);
		total(totals, fr ? "Payé" : "Paid", f.paid(), false);
		total(totals, f.balance() <= 0 ? (fr ? "Soldé" : "Paid in full") : (fr ? "Reste à payer" : "Balance due"), Math.max(0, f.balance()), true);
		pdf.add(totals);

		if (!f.payments().isEmpty()) {
			Paragraph h = new Paragraph(fr ? "Paiements" : "Payments", font(true, 11, FOREST));
			h.setSpacingBefore(16);
			h.setSpacingAfter(4);
			pdf.add(h);
			PdfPTable pays = new PdfPTable(new float[] { 2.4f, 3, 2.4f, 2.4f });
			pays.setWidthPercentage(100);
			for (PaymentDto p : f.payments()) {
				Font body = font(false, 8.5f, Color.BLACK);
				pays.addCell(cell(day(p.at().atZone(zone).toLocalDate(), lang), body, false));
				pays.addCell(cell((fr ? p.method().fr() : p.method().en()) + (p.amount() < 0 ? (fr ? " (remboursement)" : " (refund)") : ""), body, false));
				pays.addCell(cell(p.ref(), body, false));
				pays.addCell(cell(Money.fcfa(p.amount()), body, true));
			}
			pdf.add(pays);
		}

		Paragraph note = new Paragraph(fr ? "Montants en francs CFA (FCFA). Merci de votre séjour à l'Auberge Le Philo !"
				: "Amounts in CFA francs (FCFA). Thank you for staying at Auberge Le Philo!", font(false, 8, MUTED));
		note.setSpacingBefore(20);
		pdf.add(note);
		pdf.close();
		return out.toByteArray();
	}

	private static void total(PdfPTable t, String label, long amount, boolean strong) {
		Font f = font(strong, 9.5f, strong ? FOREST : Color.BLACK);
		PdfPCell a = cell(label, f, false);
		PdfPCell b = cell(Money.fcfa(amount), f, true);
		if (strong) {
			a.setBackgroundColor(CREAM);
			b.setBackgroundColor(CREAM);
		}
		t.addCell(a);
		t.addCell(b);
	}

	private static PdfPCell plain(String text, boolean right) {
		PdfPCell c = new PdfPCell(new Phrase(clean(text), font(false, 9, Color.BLACK)));
		c.setBorder(Rectangle.NO_BORDER);
		c.setHorizontalAlignment(right ? Element.ALIGN_RIGHT : Element.ALIGN_LEFT);
		return c;
	}

	private static PdfPCell cell(String text, Font font, boolean right) {
		PdfPCell c = new PdfPCell(new Phrase(clean(text), font));
		c.setPadding(4);
		c.setBorder(Rectangle.BOTTOM);
		c.setBorderColor(LINE);
		c.setHorizontalAlignment(right ? Element.ALIGN_RIGHT : Element.ALIGN_LEFT);
		return c;
	}

	private static Font font(boolean bold, float size, Color color) {
		return FontFactory.getFont(bold ? FontFactory.HELVETICA_BOLD : FontFactory.HELVETICA, size, Font.NORMAL, color);
	}

	private static String text(String label, String value, boolean fr) {
		return label + (fr ? " : " : ": ") + value;
	}

	private static String day(LocalDate d, Lang lang) {
		return d.format(lang == Lang.FR ? FR : EN);
	}

	private static String pct(double rate, Lang lang) {
		double p = rate * 100;
		String s = p == Math.rint(p) ? Long.toString(Math.round(p)) : String.format(Locale.ROOT, "%.2f", p);
		return (lang == Lang.FR ? s.replace('.', ',') : s) + " %";
	}

	/** The built-in PDF fonts are WinAnsi: no narrow spaces or dashes beyond it. */
	static String clean(String s) {
		return s == null ? "" : s.replace(' ', ' ').replace(' ', ' ').replace("→", "->").replace('’', '\'');
	}
}
