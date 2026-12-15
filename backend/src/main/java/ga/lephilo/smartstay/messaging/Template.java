package ga.lephilo.smartstay.messaging;

import ga.lephilo.smartstay.auth.Lang;

/**
 * The emails the system sends, in English and French: subject, heading and body. {@code {code}}, {@code {name}},
 * {@code {phone}} (the auberge's number) and the other {@code {…}} variables are replaced by
 * {@link EmailRenderer}, which also turns each line of the body into a block of the page:
 * <ul>
 * <li>{@code == text}: a one-time code, in a large box;
 * <li>{@code - label | value}: a line of the details table ({@code * label | value}: the one that matters most);
 * <li>{@code ~ text}: a highlighted note;
 * <li>anything else: a paragraph.
 * </ul>
 */
public enum Template {

	LOGIN_CODE(
			"SmartStay sign-in code", "Code de connexion SmartStay",
			"Your sign-in code", "Votre code de connexion",
			"""
			Hello {name}, enter this code to finish signing in to SmartStay.
			== {code}
			It expires in {minutes} minutes.
			~ Never share this code. If you didn't try to sign in, tell an administrator.""",
			"""
			Bonjour {name}, saisissez ce code pour terminer votre connexion à SmartStay.
			== {code}
			Il expire dans {minutes} minutes.
			~ Ne partagez jamais ce code. Si vous n'avez pas essayé de vous connecter, prévenez un administrateur."""),
	SIGNUP_CODE(
			"Confirm your Auberge Le Philo account", "Confirmez votre compte Auberge Le Philo",
			"Welcome {name}!", "Bienvenue {name} !",
			"""
			Enter this code to confirm your Auberge Le Philo account.
			== {code}
			It expires in {minutes} minutes.
			~ If you didn't create an account, you can ignore this email.""",
			"""
			Saisissez ce code pour confirmer votre compte Auberge Le Philo.
			== {code}
			Il expire dans {minutes} minutes.
			~ Si vous n'avez pas créé de compte, ignorez cet email."""),
	STAFF_INVITE(
			"Your SmartStay staff account", "Votre compte personnel SmartStay",
			"Welcome to the team, {name}", "Bienvenue dans l'équipe, {name}",
			"""
			An account was created for you on SmartStay, Auberge Le Philo's management system.
			Use this activation code with your email address to choose a password.
			== {code}
			It expires in {minutes} minutes.""",
			"""
			Un compte a été créé pour vous sur SmartStay, le système de gestion de l'Auberge Le Philo.
			Utilisez ce code d'activation avec votre adresse email pour choisir un mot de passe.
			== {code}
			Il expire dans {minutes} minutes."""),
	BOOKING_CONFIRMATION(
			"Your booking {ref} at Auberge Le Philo", "Votre réservation {ref} à l'Auberge Le Philo",
			"Your booking is registered", "Votre réservation est enregistrée",
			"""
			Hello {name}, thank you for choosing Auberge Le Philo. Here are the details of your stay.
			- Booking | {ref}
			- Room | {room}
			- Arrival | {checkIn}
			- Departure | {checkOut}
			- Nights | {nights}
			* Total | {total}
			See you soon in Port-Gentil!""",
			"""
			Bonjour {name}, merci d'avoir choisi l'Auberge Le Philo. Voici les détails de votre séjour.
			- Réservation | {ref}
			- Chambre | {room}
			- Arrivée | {checkIn}
			- Départ | {checkOut}
			- Nuits | {nights}
			* Total | {total}
			À bientôt à Port-Gentil !"""),
	PAYMENT_RECEIPT(
			"Payment receipt {payRef} · {ref}", "Reçu de paiement {payRef} · {ref}",
			"We received your payment", "Nous avons reçu votre paiement",
			"""
			Hello {name}, thank you for your payment.
			- Booking | {ref}
			- Receipt | {payRef}
			- Paid by | {method}
			* Amount | {amount}
			- Balance due | {balance}""",
			"""
			Bonjour {name}, merci pour votre paiement.
			- Réservation | {ref}
			- Reçu | {payRef}
			- Payé par | {method}
			* Montant | {amount}
			- Reste à payer | {balance}"""),
	PRE_ARRIVAL(
			"See you soon at Auberge Le Philo · {ref}", "À bientôt à l'Auberge Le Philo · {ref}",
			"See you soon!", "À très bientôt !",
			"""
			Hello {name}, we look forward to welcoming you.
			- Booking | {ref}
			- Room | {room}
			* Arrival | {checkIn}
			~ Getting here: {directions}
			Any question? Call us on {phone}.""",
			"""
			Bonjour {name}, nous avons hâte de vous accueillir.
			- Réservation | {ref}
			- Chambre | {room}
			* Arrivée | {checkIn}
			~ Pour venir : {directions}
			Une question ? Appelez-nous au {phone}."""),
	CHECKIN_REMINDER(
			"We're expecting you today · {ref}", "Nous vous attendons aujourd'hui · {ref}",
			"We're expecting you today", "Nous vous attendons aujourd'hui",
			"""
			Hello {name}, your room at Auberge Le Philo is booked for today.
			- Booking | {ref}
			- Room | {room}
			~ Getting here: {directions}
			Safe travels! If you are running late, call us on {phone}.""",
			"""
			Bonjour {name}, votre chambre à l'Auberge Le Philo est réservée pour aujourd'hui.
			- Réservation | {ref}
			- Chambre | {room}
			~ Pour venir : {directions}
			Bon voyage ! En cas de retard, appelez-nous au {phone}."""),
	CHECKOUT_REMINDER(
			"Departure day · {ref}", "Jour du départ · {ref}",
			"Today is your departure day", "C'est aujourd'hui votre départ",
			"""
			Good morning {name}, thank you for staying with us!
			- Booking | {ref}
			* Balance due | {balance}
			The reception is there if you need anything before you leave.""",
			"""
			Bonjour {name}, merci de votre séjour !
			- Réservation | {ref}
			* Reste à payer | {balance}
			La réception est à votre disposition avant votre départ."""),
	POST_STAY(
			"Thank you for your stay, {name}", "Merci pour votre séjour, {name}",
			"Thank you for your stay", "Merci pour votre séjour",
			"""
			Hello {name}, it was a pleasure to have you at Auberge Le Philo.
			How was your stay? Tell us on {phone}: your opinion helps us.
			See you soon!""",
			"""
			Bonjour {name}, ce fut un plaisir de vous recevoir à l'Auberge Le Philo.
			Comment s'est passé votre séjour ? Dites-le-nous au {phone} : votre avis nous aide.
			À bientôt !"""),
	DEPOSIT_REMINDER(
			"Deposit for your booking {ref}", "Acompte pour votre réservation {ref}",
			"Your booking is waiting for its deposit", "Votre réservation attend son acompte",
			"""
			Hello {name}, we haven't received the deposit for your booking yet.
			- Booking | {ref}
			- Arrival | {checkIn}
			* Deposit | {deposit}
			You can pay by Airtel Money, Moov Money or at the reception: {phone}.""",
			"""
			Bonjour {name}, nous n'avons pas encore reçu l'acompte de votre réservation.
			- Réservation | {ref}
			- Arrivée | {checkIn}
			* Acompte | {deposit}
			Vous pouvez payer par Airtel Money, Moov Money ou à la réception : {phone}."""),
	/** The invoice PDF, sent when staff ask for it. */
	INVOICE(
			"Your invoice {invoiceNo} · Auberge Le Philo", "Votre facture {invoiceNo} · Auberge Le Philo",
			"Your invoice", "Votre facture",
			"""
			Hello {name}, please find your invoice attached ({file}).
			- Invoice | {invoiceNo}
			- Booking | {ref}
			* Total | {total}
			- Balance due | {balance}
			Thank you for choosing Auberge Le Philo. Any question? Call us on {phone}.""",
			"""
			Bonjour {name}, veuillez trouver votre facture en pièce jointe ({file}).
			- Facture | {invoiceNo}
			- Réservation | {ref}
			* Total | {total}
			- Reste à payer | {balance}
			Merci d'avoir choisi l'Auberge Le Philo. Une question ? Appelez-nous au {phone}."""),
	/** A scheduled report, sent to staff with the file attached. */
	REPORT(
			"{report} · {period}", "{report} · {period}",
			"{report}", "{report}",
			"""
			Hello {name}, here is your scheduled report, attached.
			- Schedule | {schedule}
			- Period | {period}
			- File | {file}
			~ A manager can change or stop this email on the Reports page.""",
			"""
			Bonjour {name}, voici votre rapport programmé, en pièce jointe.
			- Programmation | {schedule}
			- Période | {period}
			- Fichier | {file}
			~ Un responsable peut modifier ou arrêter cet email depuis la page Rapports."""),
	/** A broadcast: the staff write one text, sent as it is whatever the guest's language. */
	BROADCAST("{title}", "{title}", "{title}", "{title}", "{body}", "{body}");

	private final String subjectEn;
	private final String subjectFr;
	private final String titleEn;
	private final String titleFr;
	private final String bodyEn;
	private final String bodyFr;

	Template(String subjectEn, String subjectFr, String titleEn, String titleFr, String bodyEn, String bodyFr) {
		this.subjectEn = subjectEn;
		this.subjectFr = subjectFr;
		this.titleEn = titleEn;
		this.titleFr = titleFr;
		this.bodyEn = bodyEn;
		this.bodyFr = bodyFr;
	}

	/**
	 * The guest preference that decides whether it is sent; null for sign-in and account codes, and for
	 * broadcasts (their kind decides: promotion or service notice).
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

	/** Goes to staff, not guests. */
	public boolean staff() {
		return this == LOGIN_CODE || this == STAFF_INVITE || this == REPORT;
	}

	public String wire() {
		return name().toLowerCase().replace('_', '-');
	}

	public String subject(Lang lang) {
		return lang == Lang.FR ? subjectFr : subjectEn;
	}

	public String title(Lang lang) {
		return lang == Lang.FR ? titleFr : titleEn;
	}

	public String body(Lang lang) {
		return lang == Lang.FR ? bodyFr : bodyEn;
	}
}
