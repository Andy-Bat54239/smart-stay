package ga.lephilo.smartstay.reports;

import java.util.ArrayList;
import java.util.List;

/**
 * A report as titled tables, independent of the file format ({@link PdfRenderer}, {@link XlsxRenderer}).
 * Numbers stay numbers so Excel can add them up; the PDF formats them.
 */
record ReportDoc(String title, String subtitle, String footnote, List<Table> tables) {

	/** CHANGE: a signed percentage (+2.6%). */
	enum Kind { TEXT, INT, MONEY, PERCENT, CHANGE, DECIMAL }

	/** A cell: {@code text} for TEXT, {@code number} otherwise (null shows as —). */
	record Cell(Kind kind, String text, Double number) {

		static Cell text(String s) {
			return new Cell(Kind.TEXT, s, null);
		}

		static Cell integer(long n) {
			return new Cell(Kind.INT, null, (double) n);
		}

		static Cell money(Long n) {
			return new Cell(Kind.MONEY, null, n == null ? null : n.doubleValue());
		}

		static Cell percent(Double n) {
			return new Cell(Kind.PERCENT, null, n);
		}

		static Cell change(Double n) {
			return new Cell(Kind.CHANGE, null, n);
		}

		static Cell decimal(double n) {
			return new Cell(Kind.DECIMAL, null, n);
		}
	}

	/** A table; the last row is a total when {@code total} is set. */
	record Table(String title, List<String> headers, List<List<Cell>> rows, boolean total) {

		Table(String title, List<String> headers) {
			this(title, headers, new ArrayList<>(), false);
		}

		Table withTotal() {
			return new Table(title, headers, rows, true);
		}

		void add(Cell... cells) {
			rows.add(List.of(cells));
		}
	}
}
