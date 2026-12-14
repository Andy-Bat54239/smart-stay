package ga.lephilo.smartstay.reports;

import java.time.LocalDate;
import java.util.List;

import org.springframework.stereotype.Service;

import ga.lephilo.smartstay.audit.AuditCat;
import ga.lephilo.smartstay.audit.AuditService;
import ga.lephilo.smartstay.audit.AuditService.Text;
import ga.lephilo.smartstay.audit.Risk;
import ga.lephilo.smartstay.auth.Lang;

/** Report files (PDF or Excel). Every export by a person is audited; scheduled sends are audited by their schedule. */
@Service
public class ReportExports {

	public record Export(String fileName, String mediaType, byte[] bytes) {
	}

	private final ReportDocuments documents;
	private final PdfRenderer pdf;
	private final XlsxRenderer xlsx;
	private final AuditService audit;

	public ReportExports(ReportDocuments documents, PdfRenderer pdf, XlsxRenderer xlsx, AuditService audit) {
		this.documents = documents;
		this.pdf = pdf;
		this.xlsx = xlsx;
		this.audit = audit;
	}

	/** The file, without auditing (scheduled reports). */
	public Export file(ReportKind kind, LocalDate from, LocalDate to, Dimension dim, List<String> metrics, ExportFormat format, Lang lang) {
		LocalDate end = kind == ReportKind.ARRIVALS || to == null ? from : to;
		ReportDoc doc = documents.build(kind, from, end, dim, metrics, lang);
		byte[] bytes = format == ExportFormat.PDF ? pdf.render(doc, lang) : xlsx.render(doc);
		return new Export(ReportDocuments.fileName(kind, from, end) + "." + format.extension, format.mediaType, bytes);
	}

	/** Downloaded by the signed-in user: audited. */
	public Export download(ReportKind kind, LocalDate from, LocalDate to, Dimension dim, List<String> metrics, ExportFormat format, Lang lang) {
		if (from == null) {
			throw ga.lephilo.smartstay.common.ApiException.badRequest("invalid-range", "Choose the report's dates");
		}
		Export e = file(kind, from, to, dim, metrics, format, lang);
		String period = ReportDocuments.period(from, kind == ReportKind.ARRIVALS || to == null ? from : to, Lang.EN);
		String periode = ReportDocuments.period(from, kind == ReportKind.ARRIVALS || to == null ? from : to, Lang.FR);
		audit.record(AuditCat.BILLING, "report.export", kind.wire(),
				new Text("Exported the " + kind.wire() + " report (" + period + ", " + format.wire().toUpperCase() + ")",
						"Rapport " + kind.wire() + " exporté (" + periode + ", " + format.wire().toUpperCase() + ")"), Risk.LOW);
		return e;
	}
}
