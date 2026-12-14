package ga.lephilo.smartstay.reports;

import java.awt.Color;
import java.io.ByteArrayOutputStream;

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
import ga.lephilo.smartstay.reports.ReportDoc.Cell;

/** A {@link ReportDoc} as an A4 PDF in the hotel's colours. */
@Component
class PdfRenderer {

	private static final Color FOREST = new Color(0x1f, 0x3d, 0x2f);
	private static final Color GOLD = new Color(0xb8, 0x8a, 0x2e);
	private static final Color CREAM = new Color(0xf6, 0xf1, 0xe6);
	private static final Color MUTED = new Color(0x6b, 0x6b, 0x6b);

	byte[] render(ReportDoc doc, Lang lang) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		Document pdf = new Document(PageSize.A4, 36, 36, 40, 40);
		PdfWriter.getInstance(pdf, out);
		pdf.addTitle(doc.title());
		pdf.addAuthor("SmartStay · Auberge Le Philo");
		pdf.open();
		pdf.add(new Paragraph("AUBERGE LE PHILO", FontFactory.getFont(FontFactory.HELVETICA_BOLD, 9, Font.NORMAL, GOLD)));
		pdf.add(new Paragraph(clean(doc.title()), FontFactory.getFont(FontFactory.HELVETICA_BOLD, 18, Font.NORMAL, FOREST)));
		pdf.add(new Paragraph(clean(doc.subtitle()), FontFactory.getFont(FontFactory.HELVETICA, 10, Font.NORMAL, MUTED)));
		for (ReportDoc.Table t : doc.tables()) {
			Paragraph heading = new Paragraph(clean(t.title()), FontFactory.getFont(FontFactory.HELVETICA_BOLD, 12, Font.NORMAL, FOREST));
			heading.setSpacingBefore(14);
			heading.setSpacingAfter(6);
			pdf.add(heading);
			PdfPTable table = new PdfPTable(t.headers().size());
			table.setWidthPercentage(100);
			table.setHeaderRows(1);
			for (int i = 0; i < t.headers().size(); i++) {
				// a header sits on the same side as its column's values
				boolean right = t.rows().isEmpty() ? i > 0 : t.rows().get(0).get(i).kind() != ReportDoc.Kind.TEXT;
				PdfPCell c = cell(t.headers().get(i), FontFactory.getFont(FontFactory.HELVETICA_BOLD, 8.5f, Font.NORMAL, Color.WHITE), right);
				c.setBackgroundColor(FOREST);
				table.addCell(c);
			}
			for (int r = 0; r < t.rows().size(); r++) {
				boolean total = t.total() && r == t.rows().size() - 1;
				Font font = FontFactory.getFont(total ? FontFactory.HELVETICA_BOLD : FontFactory.HELVETICA, 8.5f, Font.NORMAL, Color.BLACK);
				var row = t.rows().get(r);
				for (int i = 0; i < row.size(); i++) {
					PdfPCell c = cell(format(row.get(i), lang), font, row.get(i).kind() != ReportDoc.Kind.TEXT);
					if (total || r % 2 == 1) {
						c.setBackgroundColor(total ? CREAM : new Color(0xfa, 0xf8, 0xf3));
					}
					table.addCell(c);
				}
			}
			if (t.rows().isEmpty()) {
				PdfPCell c = cell(lang == Lang.FR ? "Aucune donnée" : "No data", FontFactory.getFont(FontFactory.HELVETICA, 8.5f, Font.NORMAL, MUTED), false);
				c.setColspan(t.headers().size());
				table.addCell(c);
			}
			pdf.add(table);
		}
		if (doc.footnote() != null) {
			Paragraph note = new Paragraph(clean(doc.footnote()), FontFactory.getFont(FontFactory.HELVETICA, 7.5f, Font.NORMAL, MUTED));
			note.setSpacingBefore(16);
			pdf.add(note);
		}
		pdf.close();
		return out.toByteArray();
	}

	private static PdfPCell cell(String text, Font font, boolean right) {
		PdfPCell c = new PdfPCell(new Phrase(clean(text), font));
		c.setPadding(4);
		c.setBorder(Rectangle.BOTTOM);
		c.setBorderColor(new Color(0xe5, 0xe0, 0xd5));
		c.setHorizontalAlignment(right ? Element.ALIGN_RIGHT : Element.ALIGN_LEFT);
		return c;
	}

	/** Cell text in the reader's language: 139 990 FCFA, 54,4 % in French. */
	static String format(Cell c, Lang lang) {
		if (c.kind() == ReportDoc.Kind.TEXT) {
			return c.text() == null ? "—" : c.text();
		}
		if (c.number() == null) {
			return "—";
		}
		double n = c.number();
		return switch (c.kind()) {
			case INT -> group(Math.round(n));
			case MONEY -> group(Math.round(n)) + " FCFA";
			case PERCENT -> decimal(n, lang) + (lang == Lang.FR ? " %" : "%");
			case CHANGE -> (n > 0.05 ? "+" : "") + decimal(n, lang) + (lang == Lang.FR ? " %" : "%");
			case DECIMAL -> decimal(n, lang);
			case TEXT -> "";
		};
	}

	private static String group(long n) {
		String s = String.format("%,d", Math.abs(n)).replace(',', ' ');
		return (n < 0 ? "-" : "") + s;
	}

	private static String decimal(double n, Lang lang) {
		String s = String.format(java.util.Locale.ROOT, "%.1f", n);
		return lang == Lang.FR ? s.replace('.', ',') : s;
	}

	/** The built-in PDF fonts are WinAnsi: no narrow spaces or arrows. */
	static String clean(String s) {
		return s == null ? "" : s.replace(' ', ' ').replace(' ', ' ').replace("→", "->");
	}
}
