package ga.lephilo.smartstay.messaging;

import ga.lephilo.smartstay.auth.Lang;

/**
 * Message texts in English and French. {@code {code}}, {@code {name}}, {@code {phone}} (the auberge's
 * number) and the other {@code {…}} variables are replaced by {@link NotificationService}. SMS texts
 * stay short (one SMS segment where possible).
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
			"Auberge Le Philo : nous avons reçu {amount} par {method} pour la réservation {ref} (reçu {payRef}). Reste à payer : {balance}. Merci !"),
	PRE_ARRIVAL(
			"See you soon at Auberge Le Philo · {ref}",
			"À bientôt à l'Auberge Le Philo · {ref}",
			"Hello {name}, we look forward to welcoming you on {checkIn} (booking {ref}, {room}). "
					+ "Getting here: {directions} Any question: {phone}.",
			"Bonjour {name}, nous avons hâte de vous accueillir le {checkIn} (réservation {ref}, {room}). "
					+ "Pour venir : {directions} Une question : {phone}."),
	CHECKIN_REMINDER(
			"We're expecting you today · {ref}",
			"Nous vous attendons aujourd'hui · {ref}",
			"Hello {name}, Auberge Le Philo is expecting you today (booking {ref}). Safe travels! {phone}",
			"Bonjour {name}, l'Auberge Le Philo vous attend aujourd'hui (réservation {ref}). Bon voyage ! {phone}"),
	CHECKOUT_REMINDER(
			"Departure day · {ref}",
			"Jour du départ · {ref}",
			"Good morning {name}, today is your departure day (booking {ref}). Balance due: {balance}. Thank you for staying with us!",
			"Bonjour {name}, c'est aujourd'hui votre jour de départ (réservation {ref}). Reste à payer : {balance}. Merci de votre séjour !"),
	POST_STAY(
			"Thank you for your stay, {name}",
			"Merci pour votre séjour, {name}",
			"Thank you for staying at Auberge Le Philo, {name}! How was your stay? Reply to this message: your review helps us. See you soon!",
			"Merci d'avoir séjourné à l'Auberge Le Philo, {name} ! Comment s'est passé votre séjour ? Répondez à ce message : votre avis nous aide. À bientôt !"),
	DEPOSIT_REMINDER(
			"Deposit for your booking {ref}",
			"Acompte pour votre réservation {ref}",
			"Hello {name}, your booking {ref} ({checkIn}) is waiting for its deposit of {deposit}. "
					+ "Pay by Airtel Money, Moov Money or at the reception: {phone}.",
			"Bonjour {name}, votre réservation {ref} ({checkIn}) attend son acompte de {deposit}. "
					+ "Payez par Airtel Money, Moov Money ou à la réception : {phone}."),
	/** A scheduled report, sent to staff with the file attached. */
	INVOICE(
			"Your invoice {invoiceNo} · Auberge Le Philo",
			"Votre facture {invoiceNo} · Auberge Le Philo",
			"Hello {name},\n\nPlease find attached your invoice {invoiceNo} for booking {ref} ({file}). Total {total}, balance due {balance}.\n\n"
					+ "Thank you for choosing Auberge Le Philo. Any question: {phone}.\n\nAuberge Le Philo · Port-Gentil",
			"Bonjour {name},\n\nVeuillez trouver ci-joint votre facture {invoiceNo} pour la réservation {ref} ({file}). Total {total}, reste à payer {balance}.\n\n"
					+ "Merci d'avoir choisi l'Auberge Le Philo. Une question : {phone}.\n\nAuberge Le Philo · Port-Gentil"),
	REPORT(
			"{report} · {period}",
			"{report} · {period}",
			"Hello {name},\n\nHere is the report “{schedule}” for {period}: {report}, attached ({file}).\n\n"
					+ "Sent automatically by SmartStay. A manager can change or stop it on the Reports page.\n\nSmartStay · Auberge Le Philo",
			"Bonjour {name},\n\nVoici le rapport « {schedule} » pour la période {period} : {report}, en pièce jointe ({file}).\n\n"
					+ "Envoyé automatiquement par SmartStay. Un responsable peut le modifier ou l'arrêter depuis la page Rapports.\n\nSmartStay · Auberge Le Philo"),
	/** A broadcast: the staff write one text, sent as it is whatever the guest's language. */
	BROADCAST(
			"{title}",
			"{title}",
			"{title}\n{body}",
			"{title}\n{body}");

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

	/**
	 * The guest preference that decides whether and where it is sent; null for sign-in and account
	 * codes, and for broadcasts (their kind decides: promotion or service notice).
	 */
	public PrefCategory category() {
		return switch (this) {
			case BOOKING_CONFIRMATION, PAYMENT_RECEIPT -> PrefCategory.BOOKING;
			case PRE_ARRIVAL, CHECKIN_REMINDER, CHECKOUT_REMINDER, POST_STAY, DEPOSIT_REMINDER -> PrefCategory.REMINDERS;
			default -> null;
		};
	}

	/** Its text contains a code: never shown back in the message history. */
	public boolean secret() {
		return this == LOGIN_CODE || this == SIGNUP_CODE || this == STAFF_INVITE;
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
