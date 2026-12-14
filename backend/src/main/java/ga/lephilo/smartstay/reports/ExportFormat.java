package ga.lephilo.smartstay.reports;

import ga.lephilo.smartstay.common.WireEnum;

public enum ExportFormat implements WireEnum {
	PDF("application/pdf", "pdf"),
	XLSX("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "xlsx");

	final String mediaType;
	final String extension;

	ExportFormat(String mediaType, String extension) {
		this.mediaType = mediaType;
		this.extension = extension;
	}

	@Override
	public String wire() {
		return name().toLowerCase();
	}
}
