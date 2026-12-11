import { useCallback } from 'react';
import { toast } from 'sonner';
import { useLanguage } from '@/context/LanguageContext';
import { ApiError } from './client';

type Text = { en: string; fr: string };

/** EN/FR text for every `code` the API can answer with (backend common/ApiException and friends). */
const MESSAGES: Record<string, Text> = {
  // sign-in and accounts
  unauthenticated: { en: 'Please sign in again.', fr: 'Veuillez vous reconnecter.' },
  forbidden: { en: 'You don’t have access to this.', fr: 'Vous n’avez pas accès à cette fonction.' },
  'invalid-credentials': { en: 'Wrong email or password.', fr: 'Email ou mot de passe incorrect.' },
  'account-suspended': { en: 'This account is suspended. Contact the administrator.', fr: 'Ce compte est suspendu. Contactez l’administrateur.' },
  'account-not-activated': { en: 'This account isn’t activated yet. Use the code from your invitation email.', fr: 'Ce compte n’est pas encore activé. Utilisez le code reçu par email.' },
  'account-not-verified': { en: 'Verify your account with the code we sent first.', fr: 'Vérifiez d’abord votre compte avec le code envoyé.' },
  'invalid-code': { en: 'That code is wrong.', fr: 'Ce code est incorrect.' },
  'code-expired': { en: 'That code has expired. Ask for a new one.', fr: 'Ce code a expiré. Demandez-en un nouveau.' },
  'too-many-attempts': { en: 'Too many wrong codes. Ask for a new one.', fr: 'Trop de codes erronés. Demandez-en un nouveau.' },
  'resend-too-soon': { en: 'Please wait a few seconds before asking for a new code.', fr: 'Patientez quelques secondes avant de redemander un code.' },
  'weak-password': { en: 'Choose a stronger password (8+ characters, letters and numbers).', fr: 'Choisissez un mot de passe plus fort (8 caractères, lettres et chiffres).' },
  'email-taken': { en: 'An account already uses this email.', fr: 'Un compte utilise déjà cet email.' },
  'message-failed': { en: 'We couldn’t send the code. Try again.', fr: 'Le code n’a pas pu être envoyé. Réessayez.' },
  'cannot-change-self': { en: 'You can’t change your own role or suspend yourself.', fr: 'Vous ne pouvez pas modifier votre propre rôle ni vous suspendre.' },
  'last-admin': { en: 'There must always be at least one active administrator.', fr: 'Il doit toujours rester au moins un administrateur actif.' },
  'locked-permission': { en: 'This permission can’t be changed.', fr: 'Cette permission ne peut pas être modifiée.' },
  'invalid-role': { en: 'That role isn’t allowed here.', fr: 'Ce rôle n’est pas autorisé ici.' },
  // rooms and bookings
  'not-found': { en: 'Not found — it may have been removed.', fr: 'Introuvable — l’élément a peut-être été supprimé.' },
  'room-unavailable': { en: 'That room is already booked for those nights.', fr: 'Cette chambre est déjà réservée pour ces nuits.' },
  'room-in-maintenance': { en: 'That room is in maintenance.', fr: 'Cette chambre est en maintenance.' },
  'room-not-ready': { en: 'The room isn’t ready for check-in yet (still occupied, being cleaned or in maintenance).', fr: 'La chambre n’est pas encore prête (occupée, en ménage ou en maintenance).' },
  'room-occupied': { en: 'The room is occupied: check the guest out first.', fr: 'La chambre est occupée : faites d’abord partir le client.' },
  'room-too-small': { en: 'The room is too small for this party.', fr: 'La chambre est trop petite pour ce groupe.' },
  'sold-out': { en: 'No room of that type is free for those dates.', fr: 'Aucune chambre de ce type n’est libre à ces dates.' },
  'use-check-in': { en: 'A room becomes occupied through a check-in.', fr: 'Une chambre devient occupée par un enregistrement d’arrivée.' },
  'assign-room-first': { en: 'Assign a room before checking in.', fr: 'Attribuez une chambre avant l’arrivée.' },
  'not-arrival-day': { en: 'Check-in is only possible from the arrival date.', fr: 'L’arrivée n’est possible qu’à partir de la date prévue.' },
  'invalid-transition': { en: 'That status change isn’t allowed.', fr: 'Ce changement de statut n’est pas autorisé.' },
  'invalid-status': { en: 'That status isn’t allowed here.', fr: 'Ce statut n’est pas autorisé ici.' },
  'too-late-to-cancel': { en: 'It’s too late to cancel online. Please call the reception.', fr: 'Il est trop tard pour annuler en ligne. Appelez la réception.' },
  'invalid-dates': { en: 'Check-out must be after check-in.', fr: 'Le départ doit suivre l’arrivée.' },
  'invalid-range': { en: 'Those dates aren’t valid.', fr: 'Ces dates ne sont pas valides.' },
  'date-in-past': { en: 'That date is in the past.', fr: 'Cette date est passée.' },
  'stay-too-long': { en: 'Stays are limited to 60 nights.', fr: 'Les séjours sont limités à 60 nuits.' },
  'invalid-adults': { en: 'Check the number of guests.', fr: 'Vérifiez le nombre de personnes.' },
  'unknown-room-type': { en: 'Unknown room type.', fr: 'Type de chambre inconnu.' },
  'unknown-add-on': { en: 'Unknown option.', fr: 'Option inconnue.' },
  'guest-required': { en: 'Choose a guest or enter a new one.', fr: 'Choisissez un client ou saisissez-en un nouveau.' },
  'guest-blacklisted': { en: 'This guest is on the blacklist.', fr: 'Ce client est sur liste noire.' },
  // billing
  'reservation-closed': { en: 'This booking is cancelled: no more charges or payments.', fr: 'Cette réservation est annulée : plus de débits ni de paiements.' },
  'use-discount': { en: 'Use “Discount” to lower a bill.', fr: 'Utilisez « Remise » pour réduire une facture.' },
  'unknown-promo-code': { en: 'Unknown or expired promo code.', fr: 'Code promo inconnu ou expiré.' },
  'discount-required': { en: 'Enter a promo code or a percentage.', fr: 'Saisissez un code promo ou un pourcentage.' },
  'nothing-to-discount': { en: 'There is nothing to discount on this bill.', fr: 'Rien à remiser sur cette facture.' },
  'use-mobile-money': { en: 'Airtel and Moov payments go through a payment request.', fr: 'Les paiements Airtel et Moov passent par une demande de paiement.' },
  'use-refund': { en: 'Use “Refund” to give money back.', fr: 'Utilisez « Rembourser » pour rendre de l’argent.' },
  'amount-exceeds-balance': { en: 'That’s more than the balance due.', fr: 'C’est plus que le solde dû.' },
  'duplicate-payment-ref': { en: 'A payment with that reference already exists.', fr: 'Un paiement avec cette référence existe déjà.' },
  'refund-not-allowed': { en: 'Only finance, managers and administrators can refund.', fr: 'Seuls la finance, les managers et les administrateurs peuvent rembourser.' },
  'refund-exceeds-paid': { en: 'You can’t refund more than was paid.', fr: 'Impossible de rembourser plus que le montant payé.' },
  'not-mobile-money': { en: 'Only Airtel Money and Moov Money use payment requests.', fr: 'Seuls Airtel Money et Moov Money passent par une demande de paiement.' },
  'payment-in-progress': { en: 'A payment request is already waiting on this phone.', fr: 'Une demande de paiement attend déjà sur ce numéro.' },
  'pending-exceeds-balance': { en: 'The requests already waiting plus this one would be more than the balance.', fr: 'Les demandes en attente et celle-ci dépasseraient le solde.' },
  'guest-no-email': { en: 'This guest has no email address. Add one on their profile first.', fr: 'Ce client n’a pas d’adresse e-mail. Ajoutez-en une sur sa fiche.' },
  'promo-exists': { en: 'That promo code already exists.', fr: 'Ce code promo existe déjà.' },
  'invalid-promo': { en: 'Check the code (3–20 letters or digits), the percentage (1–50) and the label.', fr: 'Vérifiez le code (3 à 20 lettres ou chiffres), le pourcentage (1 à 50) et le libellé.' },
  'invalid-tax': { en: 'A tax rate must be between 0 and 30 %.', fr: 'Un taux doit être compris entre 0 et 30 %.' },
  'billing-settings-not-allowed': { en: 'Only finance, managers and admins change taxes and promo codes.', fr: 'Seuls la comptabilité, les responsables et les administrateurs modifient taxes et codes promo.' },
  'invalid-points': { en: 'Give between 1 and 1 000 points.', fr: 'Donnez entre 1 et 1 000 points.' },
  'points-reason-required': { en: 'Say why the points are given.', fr: 'Indiquez pourquoi les points sont offerts.' },
  'phone-required': { en: 'Enter the phone number to send the request to.', fr: 'Saisissez le numéro auquel envoyer la demande.' },
  'gateway-error': { en: 'The mobile-money operator didn’t answer. Try again.', fr: 'L’opérateur mobile money n’a pas répondu. Réessayez.' },
  'idempotency-key-reused': { en: 'This request was already sent with other details.', fr: 'Cette demande a déjà été envoyée avec d’autres informations.' },
  'invalid-idempotency-key': { en: 'Invalid request key.', fr: 'Clé de requête invalide.' },
  // housekeeping
  'inspect-first': { en: 'The room must be inspected before it’s ready.', fr: 'La chambre doit être inspectée avant d’être prête.' },
  'task-closed': { en: 'This cleaning task is already closed.', fr: 'Cette tâche de ménage est déjà terminée.' },
  'invalid-stage': { en: 'That stage isn’t allowed here.', fr: 'Cette étape n’est pas autorisée ici.' },
  'invalid-assignee': { en: 'Tasks can only go to active housekeeping staff.', fr: 'Les tâches ne vont qu’au personnel de ménage actif.' },
  'invalid-quantity': { en: 'A restock adds, a use removes, and neither can be zero.', fr: 'Un réappro ajoute, une utilisation retire, et aucun ne peut être nul.' },
  'not-enough-stock': { en: 'There isn’t that much left in stock.', fr: 'Il n’en reste pas autant en stock.' },
  // automated messages and broadcasts
  'channels-required': { en: 'Choose at least one channel.', fr: 'Choisissez au moins un canal.' },
  'broadcast-text-required': { en: 'A broadcast needs a title and a message.', fr: 'Une diffusion doit avoir un titre et un message.' },
  'broadcast-too-long': { en: 'The title is 120 characters at most and the message 1 000.', fr: 'Le titre fait 120 caractères au plus et le message 1 000.' },
  'schedule-in-past': { en: 'Choose a time in the future.', fr: 'Choisissez une heure dans le futur.' },
  'schedule-too-far': { en: 'Broadcasts can be scheduled up to 90 days ahead.', fr: 'Une diffusion se programme au plus 90 jours à l’avance.' },
  'broadcast-not-scheduled': { en: 'This broadcast has already gone out or was cancelled.', fr: 'Cette diffusion est déjà partie ou a été annulée.' },
  // reports
  'range-too-long': { en: 'Reports cover three years at most.', fr: 'Un rapport couvre trois ans au plus.' },
  'schedule-incomplete': { en: 'Choose the report, how often and the format.', fr: 'Choisissez le rapport, la fréquence et le format.' },
  'schedule-name-required': { en: 'Give the schedule a name.', fr: 'Donnez un nom à la programmation.' },
  'invalid-report': { en: 'The report builder can’t be scheduled.', fr: 'Le générateur de rapports ne peut pas être programmé.' },
  'invalid-time': { en: 'Use a time like 08:00.', fr: 'Indiquez une heure comme 08:00.' },
  'recipients-required': { en: 'Choose at least one recipient.', fr: 'Choisissez au moins un destinataire.' },
  'invalid-recipient': { en: 'Reports only go to active staff who can view reports.', fr: 'Les rapports ne vont qu’au personnel actif ayant accès aux rapports.' },
  // forecasting
  'forecast-unavailable': { en: 'The forecasting service can’t be reached. The last forecast is still shown.', fr: 'Le service de prévision est injoignable. La dernière prévision reste affichée.' },
  'event-name-required': { en: 'Give the event a name.', fr: 'Donnez un nom à l’événement.' },
  'invalid-event-dates': { en: 'Choose dates from today within the next 90 days.', fr: 'Choisissez des dates à partir d’aujourd’hui, dans les 90 prochains jours.' },
  'invalid-event-points': { en: 'The impact is between 1 and 40 points.', fr: 'L’impact est compris entre 1 et 40 points.' },
  'invalid-recommendation': { en: 'This price suggestion is no longer offered.', fr: 'Cette suggestion de prix n’est plus proposée.' },
  'invalid-decision': { en: 'Accept or dismiss the suggestion.', fr: 'Acceptez ou ignorez la suggestion.' },
  // the assistant
  'assistant-offline': { en: 'Philo is offline right now. The reception can help: +241 074 10 60 80.', fr: 'Philo est hors ligne pour le moment. La réception peut vous aider : +241 074 10 60 80.' },
  'assistant-failed': { en: 'Philo couldn’t answer this time. Try again, or ask for a person.', fr: 'Philo n’a pas pu répondre cette fois. Réessayez, ou demandez une personne.' },
  'assistant-busy': { en: 'Too many messages for now. Try again in a while or call the reception.', fr: 'Trop de messages pour le moment. Réessayez plus tard ou appelez la réception.' },
  'assistant-replying': { en: 'Philo is still answering your last message.', fr: 'Philo répond encore à votre dernier message.' },
  // security: access requests, devices, settings, alerts
  'request-exists': { en: 'You already asked for this module. Wait for the answer or withdraw it.', fr: 'Vous avez déjà demandé ce module. Attendez la réponse ou retirez la demande.' },
  'already-allowed': { en: 'You already have this access.', fr: 'Vous avez déjà cet accès.' },
  'invalid-request': { en: 'Choose a module, view or edit, a reason, and an end date from today.', fr: 'Choisissez un module, lecture ou modification, un motif et une date de fin à partir d’aujourd’hui.' },
  'cannot-request-security': { en: 'Access to Security comes with the administrator role only.', fr: 'L’accès à la Sécurité est réservé au rôle administrateur.' },
  'request-decided': { en: 'This request was already answered.', fr: 'Cette demande a déjà reçu une réponse.' },
  'backup-not-running': { en: 'The backup service isn’t running. Start it with docker compose up -d.', fr: 'Le service de sauvegarde ne tourne pas. Lancez-le avec docker compose up -d.' },
  'backup-in-progress': { en: 'A backup is already being made.', fr: 'Une sauvegarde est déjà en cours.' },
  'own-session': { en: 'This is your own session: sign out instead.', fr: 'C’est votre propre session : déconnectez-vous plutôt.' },
  'invalid-setting': { en: 'Pick one of the values offered.', fr: 'Choisissez l’une des valeurs proposées.' },
  'invalid-note': { en: 'Keep the note under 200 characters.', fr: 'La note fait 200 caractères au plus.' },
  'message-required': { en: 'Write a message.', fr: 'Écrivez un message.' },
  'message-too-long': { en: 'That message is too long (1 000 characters at most).', fr: 'Ce message est trop long (1 000 caractères au maximum).' },
  'proposal-expired': { en: 'This proposal has expired. Ask Philo again.', fr: 'Cette proposition a expiré. Redemandez à Philo.' },
  'proposal-used': { en: 'This was already confirmed.', fr: 'C’est déjà confirmé.' },
  'conversation-taken': { en: 'Someone else from the reception is already answering.', fr: 'Une autre personne de la réception répond déjà.' },
  'not-a-guest-chat': { en: 'Staff conversations can’t be handed to the reception.', fr: 'Les conversations du personnel ne peuvent pas être transmises à la réception.' },
  'faq-incomplete': { en: 'Write the question and the answer in English and French.', fr: 'Écrivez la question et la réponse en anglais et en français.' },
  'faq-too-long': { en: 'Keep each question and answer under 2 000 characters.', fr: 'Gardez chaque question et réponse sous 2 000 caractères.' },
  // generic
  validation: { en: 'Some fields are invalid.', fr: 'Certains champs sont invalides.' },
  'invalid-value': { en: 'A value is invalid.', fr: 'Une valeur est invalide.' },
  network: { en: 'Can’t reach the server. Is the API running?', fr: 'Serveur injoignable. L’API est-elle démarrée ?' },
  'server-error': { en: 'Something went wrong on the server.', fr: 'Une erreur est survenue sur le serveur.' },
};

/** Mobile-money failure reasons (payment intent `failureReason`). */
export const PAY_FAILURES: Record<string, Text> = {
  'insufficient-funds': { en: 'Not enough money on the account', fr: 'Solde insuffisant' },
  'cancelled-by-user': { en: 'The payer declined the request', fr: 'Le payeur a refusé la demande' },
  'no-answer': { en: 'No answer — the request expired', fr: 'Pas de réponse — la demande a expiré' },
};

/** The EN/FR text for an error code (e.g. one sent in a chat stream). */
export function codeText(code: string): Text {
  return MESSAGES[code] ?? MESSAGES['server-error'];
}

export function errorText(err: unknown): Text {
  if (err instanceof ApiError) {
    const known = MESSAGES[err.code];
    if (known) {
      if (err.code === 'validation' && err.fields && Object.keys(err.fields).length) {
        const list = Object.keys(err.fields).join(', ');
        return { en: `${known.en} (${list})`, fr: `${known.fr} (${list})` };
      }
      return known;
    }
    return { en: err.message || 'Request failed.', fr: err.message || 'La requête a échoué.' };
  }
  if (err instanceof TypeError) return MESSAGES.network;
  return MESSAGES['server-error'];
}

/** `const fail = useApiError(); … catch (e) { fail(e) }` shows the error as a toast in the UI language. */
export function useApiError() {
  const { t } = useLanguage();
  return useCallback((err: unknown) => {
    const m = errorText(err);
    toast.error(t(m.en, m.fr));
  }, [t]);
}
