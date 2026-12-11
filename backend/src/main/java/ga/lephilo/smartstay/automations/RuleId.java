package ga.lephilo.smartstay.automations;

import ga.lephilo.smartstay.messaging.Template;

/**
 * The automated guest messages (frontend {@code seedRules}). What they say and when they go is fixed
 * here; whether they are on and on which channels is in {@code auto_rule}.
 */
public enum RuleId {
	R1("Booking confirmation", "Confirmation de réservation", "Immediately after booking", "Juste après la réservation", Template.BOOKING_CONFIRMATION),
	R2("Pre-arrival + directions", "Pré-arrivée + itinéraire", "1–2 days before check-in", "1 à 2 jours avant l’arrivée", Template.PRE_ARRIVAL),
	R3("Check-in reminder", "Rappel d’arrivée", "Morning of check-in", "Matin de l’arrivée", Template.CHECKIN_REMINDER),
	R4("Check-out reminder", "Rappel de départ", "08:00 on departure day", "8h le jour du départ", Template.CHECKOUT_REMINDER),
	R5("Post-stay thank you + review", "Remerciement + avis", "1–3 days after check-out", "1 à 3 jours après le départ", Template.POST_STAY),
	R6("Deposit reminder", "Rappel d’acompte", "24 h after booking if unpaid, before arrival", "24 h après la réservation si impayé, avant l’arrivée", Template.DEPOSIT_REMINDER);

	final String en;
	final String fr;
	final String whenEn;
	final String whenFr;
	final Template template;

	RuleId(String en, String fr, String whenEn, String whenFr, Template template) {
		this.en = en;
		this.fr = fr;
		this.whenEn = whenEn;
		this.whenFr = whenFr;
		this.template = template;
	}
}
