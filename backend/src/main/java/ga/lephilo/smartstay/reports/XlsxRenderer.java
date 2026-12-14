package ga.lephilo.smartstay.reports;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.HashSet;
import java.util.Set;

import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.WorkbookUtil;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Component;

import ga.lephilo.smartstay.reports.ReportDoc.Cell;

/** A {@link ReportDoc} as an Excel workbook: one sheet per table, numbers as numbers. */
@Component
class XlsxRenderer {

	byte[] render(ReportDoc doc) {
		try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
			Font bold = wb.createFont();
			bold.setBold(true);
			CellStyle head = wb.createCellStyle();
			head.setFont(bold);
			head.setFillForegroundColor(IndexedColors.LIGHT_GREEN.getIndex());
			head.setFillPattern(FillPatternType.SOLID_FOREGROUND);
			CellStyle title = wb.createCellStyle();
			Font big = wb.createFont();
			big.setBold(true);
			big.setFontHeightInPoints((short) 14);
			title.setFont(big);
			var format = wb.createDataFormat();
			CellStyle money = wb.createCellStyle();
			money.setDataFormat(format.getFormat("#,##0\" FCFA\""));
			CellStyle integer = wb.createCellStyle();
			integer.setDataFormat(format.getFormat("#,##0"));
			CellStyle percent = wb.createCellStyle();
			percent.setDataFormat(format.getFormat("0.0\"%\""));
			CellStyle change = wb.createCellStyle();
			change.setDataFormat(format.getFormat("+0.0\"%\";-0.0\"%\";0.0\"%\""));
			CellStyle decimal = wb.createCellStyle();
			decimal.setDataFormat(format.getFormat("0.0"));

			Set<String> names = new HashSet<>();
			for (ReportDoc.Table t : doc.tables()) {
				String name = WorkbookUtil.createSafeSheetName(t.title());
				for (int i = 2; !names.add(name); i++) {
					name = WorkbookUtil.createSafeSheetName(t.title() + " " + i);
				}
				Sheet sheet = wb.createSheet(name);
				Row r0 = sheet.createRow(0);
				r0.createCell(0).setCellValue(doc.title() + " — " + t.title());
				r0.getCell(0).setCellStyle(title);
				sheet.createRow(1).createCell(0).setCellValue(doc.subtitle());
				Row h = sheet.createRow(3);
				for (int i = 0; i < t.headers().size(); i++) {
					var c = h.createCell(i);
					c.setCellValue(t.headers().get(i));
					c.setCellStyle(head);
				}
				int r = 4;
				for (var row : t.rows()) {
					Row x = sheet.createRow(r++);
					for (int i = 0; i < row.size(); i++) {
						Cell cell = row.get(i);
						var c = x.createCell(i);
						if (cell.kind() == ReportDoc.Kind.TEXT || cell.number() == null) {
							c.setCellValue(cell.kind() == ReportDoc.Kind.TEXT ? cell.text() : "");
						}
						else {
							c.setCellValue(cell.number());
							c.setCellStyle(switch (cell.kind()) {
								case MONEY -> money;
								case PERCENT -> percent;
								case CHANGE -> change;
								case DECIMAL -> decimal;
								default -> integer;
							});
						}
					}
				}
				if (doc.footnote() != null) {
					sheet.createRow(r + 1).createCell(0).setCellValue(doc.footnote());
				}
				for (int i = 0; i < t.headers().size(); i++) {
					sheet.setColumnWidth(i, i == 0 ? 7000 : 4600);
				}
			}
			wb.write(out);
			return out.toByteArray();
		}
		catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}
}
