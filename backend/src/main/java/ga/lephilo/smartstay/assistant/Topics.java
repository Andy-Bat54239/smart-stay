package ga.lephilo.smartstay.assistant;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;

/**
 * What a conversation is about, for the inbox and the "top topics" chart: from the tools Philo used, else from
 * words in the person's message (EN/FR). A fixed list so the chart stays readable.
 */
final class Topics {

	static final List<String> ALL = List.of("booking", "cancellation", "my-booking", "availability", "directions", "payment",
			"activities", "times", "escalation", "staff", "other");

	private Topics() {
	}

	static String classify(List<String> tools, String message, Audience audience) {
		if (audience == Audience.STAFF) {
			return "staff";
		}
		if (tools.contains("escalate_to_staff")) {
			return "escalation";
		}
		if (tools.contains("propose_booking")) {
			return "booking";
		}
		if (tools.contains("propose_cancellation")) {
			return "cancellation";
		}
		if (tools.contains("my_bookings")) {
			return "my-booking";
		}
		if (tools.contains("check_availability") || tools.contains("quote")) {
			return "availability";
		}
		String q = Normalizer.normalize(message == null ? "" : message, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
		if (has(q, "where", "address", "adresse", "get there", "venir", "navette", "shuttle", "transport", "route", "ozouri")) {
			return "directions";
		}
		if (has(q, "pay", "airtel", "moov", "card", "carte", "cash", "espece", "virement", "deposit", "acompte")) {
			return "payment";
		}
		if (has(q, "activit", "quad", "boat", "bateau", "billard", "concert", "excursion", "pool", "piscine")) {
			return "activities";
		}
		if (has(q, "check-in", "check-out", "checkin", "checkout", "heure", "time", "horaire", "arrivee", "depart")) {
			return "times";
		}
		if (has(q, "price", "prix", "tarif", "how much", "combien", "free", "dispo", "available", "chambre", "room")) {
			return "availability";
		}
		return "other";
	}

	private static boolean has(String q, String... words) {
		for (String w : words) {
			if (q.contains(w)) {
				return true;
			}
		}
		return false;
	}
}
