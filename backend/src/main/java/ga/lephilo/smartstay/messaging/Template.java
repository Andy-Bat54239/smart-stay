package ga.lephilo.smartstay.messaging;

import ga.lephilo.smartstay.auth.Lang;

/**
 * Message texts in English and French. {@code {code}}, {@code {name}} and {@code {minutes}} are
 * replaced by {@link NotificationService}. SMS texts stay short (one SMS segment where possible).
 */
public enum Template {

	LOGIN_CODE(
			"SmartStay sign-in code",
			"Code de connexion SmartStay",
			"SmartStay: your sign-in code is {code}. It expires in {minutes} min. Never share it.",
			"SmartStay : votre code de connexion est {code}. Il expire dans {minutes} min. Ne le partagez jamais."),
	SIGNUP_CODE(
			"Confirm your Auberge Le Philo account",
			"Confirmez votre compte Auberge Le Philo",
			"Welcome {name}! Your Auberge Le Philo verification code is {code}. It expires in {minutes} min.",
			"Bienvenue {name} ! Votre code de vérification Auberge Le Philo est {code}. Il expire dans {minutes} min."),
	STAFF_INVITE(
			"Your SmartStay staff account",
			"Votre compte personnel SmartStay",
			"Hello {name},\n\nAn account was created for you on SmartStay, Auberge Le Philo's management system.\n"
					+ "Your activation code is {code}. Use it with your email to choose a password. It expires in {minutes} min.\n\nSmartStay · Auberge Le Philo",
			"Bonjour {name},\n\nUn compte a été créé pour vous sur SmartStay, le système de gestion de l'Auberge Le Philo.\n"
					+ "Votre code d'activation est {code}. Utilisez-le avec votre e-mail pour choisir un mot de passe. Il expire dans {minutes} min.\n\nSmartStay · Auberge Le Philo"),
	BOOKING_CONFIRMATION(
			"Your booking {ref} at Auberge Le Philo",
			"Votre réservation {ref} à l'Auberge Le Philo",
			"Hello {name}, your booking {ref} at Auberge Le Philo is registered: {room}, {checkIn} to {checkOut} ({nights} night(s)). "
					+ "Total {total}. See you soon in Port-Gentil!",
			"Bonjour {name}, votre réservation {ref} à l'Auberge Le Philo est enregistrée : {room}, du {checkIn} au {checkOut} ({nights} nuit(s)). "
					+ "Total {total}. À bientôt à Port-Gentil !"),
	PAYMENT_RECEIPT(
			"Payment receipt {payRef} · {ref}",
			"Reçu de paiement {payRef} · {ref}",
			"Auberge Le Philo: we received {amount} by {method} for booking {ref} (receipt {payRef}). Balance due: {balance}. Thank you!",
			"Auberge Le Philo : nous avons reçu {amount} par {method} pour la réservation {ref} (reçu {payRef}). Reste à payer : {balance}. Merci !");

	private final String subjectEn;
	private final String subjectFr;
	private final String bodyEn;
	private final String bodyFr;

	Template(String subjectEn, String subjectFr, String bodyEn, String bodyFr) {
		this.subjectEn = subjectEn;
		this.subjectFr = subjectFr;
		this.bodyEn = bodyEn;
		this.bodyFr = bodyFr;
	}

	/** The guest preference that decides whether and where it is sent; null for sign-in and account codes. */
	public PrefCategory category() {
		return switch (this) {
			case BOOKING_CONFIRMATION, PAYMENT_RECEIPT -> PrefCategory.BOOKING;
			default -> null;
		};
	}

	/** Its text contains a code: never shown back in the message history. */
	public boolean secret() {
		return category() == null;
	}

	public String wire() {
		return name().toLowerCase().replace('_', '-');
	}

	public String subject(Lang lang) {
		return lang == Lang.FR ? subjectFr : subjectEn;
	}

	public String body(Lang lang) {
		return lang == Lang.FR ? bodyFr : bodyEn;
	}
}
