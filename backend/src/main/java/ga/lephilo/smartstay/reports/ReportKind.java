package ga.lephilo.smartstay.reports;

import ga.lephilo.smartstay.common.WireEnum;

/** Reports that can be exported; all but CUSTOM can also be scheduled. */
public enum ReportKind implements WireEnum {
	/** KPIs against the previous period, revenue, channels, nationalities, length of stay. */
	PERFORMANCE,
	/** Revenue day by day. */
	REVENUE,
	/** Arrivals and departures of one day. */
	ARRIVALS,
	/** The report builder's table. */
	CUSTOM;

	@Override
	public String wire() {
		return name().toLowerCase();
	}
}
