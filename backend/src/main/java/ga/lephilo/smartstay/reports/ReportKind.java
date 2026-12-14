package ga.lephilo.smartstay.reports;

import ga.lephilo.smartstay.auth.Lang;
import ga.lephilo.smartstay.common.WireEnum;

/** Reports that can be exported; all but CUSTOM can also be scheduled. */
public enum ReportKind implements WireEnum {
	/** KPIs against the previous period, revenue, channels, nationalities, length of stay. */
	PERFORMANCE("Performance summary", "Synthèse de performance"),
	/** Revenue day by day. */
	REVENUE("Daily revenue", "Chiffre d’affaires quotidien"),
	/** Arrivals and departures of one day. */
	ARRIVALS("Arrivals & departures", "Arrivées & départs"),
	/** The occupancy forecast from today: nights, price suggestions and overbooking risks. */
	FORECAST("Occupancy forecast", "Prévision d’occupation"),
	/** The report builder's table. */
	CUSTOM("Custom report", "Rapport personnalisé");

	private final String en;
	private final String fr;

	ReportKind(String en, String fr) {
		this.en = en;
		this.fr = fr;
	}

	public String title(Lang lang) {
		return lang == Lang.FR ? fr : en;
	}

	public boolean schedulable() {
		return this != CUSTOM;
	}

	@Override
	public String wire() {
		return name().toLowerCase();
	}
}
