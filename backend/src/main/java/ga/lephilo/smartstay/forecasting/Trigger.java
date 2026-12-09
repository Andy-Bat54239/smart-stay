package ga.lephilo.smartstay.forecasting;

/** What started a forecast run. */
public enum Trigger {
	/** 02:00 hotel time. */
	NIGHTLY,
	/** No forecast from today yet (start-up, or after the service was down). */
	CATCH_UP,
	/** A local event was added or removed. */
	EVENT,
	/** A manager's "Refresh". */
	MANUAL
}
