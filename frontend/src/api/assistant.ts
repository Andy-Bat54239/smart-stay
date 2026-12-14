// API mode: Philo, the virtual assistant (backend assistant/ module, Claude in the ai/ service).
import { api, apiStream } from './client';
import type { RoomType } from '@/data/seed';

export type ChatStatus = 'ai' | 'waiting' | 'staff' | 'closed';
export type Author = 'person' | 'ai' | 'staff' | 'event';

/** A booking or cancellation Philo proposes (the guest confirms it), a "Book a stay" button, or a line in the chat. */
export type Card =
  | { kind: 'booking'; id: string; roomType: RoomType; checkIn: string; checkOut: string; nights: number; adults: number; addOns: { id: string; en: string; fr: string }[]; total: number; deposit: number; note: string; expiresAt: string }
  | { kind: 'cancellation'; id: string; ref: string; roomType: RoomType; checkIn: string; checkOut: string; nights: number; paid: number; expiresAt: string }
  | { kind: 'book'; checkIn?: string; checkOut?: string; adults?: number; roomType?: RoomType }
  | { kind: 'event'; en: string; fr: string };

export interface ChatMessageDto {
  id: string;
  author: Author;
  text: string;
  cards: Card[];
  staffName: string | null;
  rating: number | null;
  at: string;
}

export interface ProposalState {
  state: 'open' | 'expired' | 'booked' | 'cancelled';
  ref: string | null;
  expiresAt: string;
}

export interface ConversationDto {
  id: string;
  audience: 'visitor' | 'guest' | 'staff';
  lang: 'en' | 'fr';
  status: ChatStatus;
  topic: string | null;
  assignedName: string | null;
  guestName: string | null;
  messages: ChatMessageDto[];
  proposals: Record<string, ProposalState>;
}

export interface InboxRow {
  id: string;
  audience: 'visitor' | 'guest';
  guestName: string | null;
  /** As stored: EN or FR. */
  lang: string;
  status: ChatStatus;
  topic: string | null;
  assignedTo: string | null;
  assignedName: string | null;
  escalationReason: string | null;
  escalatedAt: string | null;
  lastText: string | null;
  lastAuthor: 'PERSON' | 'AI' | 'STAFF' | null;
  updatedAt: string;
  messages: number;
}

export interface FaqDto {
  id: string;
  questionEn: string;
  answerEn: string;
  questionFr: string;
  answerFr: string;
  sort: number;
  updatedBy: string | null;
  updatedAt: string;
}

export interface Unanswered {
  id: string;
  conversationId: string | null;
  question: string;
  /** As stored: EN or FR. */
  lang: string;
  at: string;
}

export interface AssistantStats {
  days: number;
  conversations: number;
  escalated: number;
  escalationRate: number;
  aiReplies: number;
  up: number;
  down: number;
  topics: { topic: string; count: number }[];
  unanswered: number;
}

/** What the reply stream says, as it comes. */
export type StreamEvent =
  | { type: 'text'; text: string }
  | { type: 'tool'; name: string; state: 'running' | 'done' | 'error' }
  | { type: 'card'; card: Card }
  | { type: 'escalate' }
  | { type: 'reset' }
  | { type: 'queued'; status: ChatStatus }
  | { type: 'done'; messageId: string; status: ChatStatus }
  | { type: 'error'; code: string };

// ── Visitors keep their conversation (id + secret key) in this browser ─────

const VISITOR = 'smartstay.chat';

export function visitorChat(): { id: string; key: string } | null {
  try {
    return JSON.parse(localStorage.getItem(VISITOR) ?? 'null');
  } catch {
    return null;
  }
}

export function saveVisitorChat(v: { id: string; key: string } | null) {
  if (v) localStorage.setItem(VISITOR, JSON.stringify(v));
  else localStorage.removeItem(VISITOR);
}

const keyHeader = (key?: string | null): Record<string, string> => (key ? { 'X-Visitor-Key': key } : {});

// ── The chat ───────────────────────────────────────────────────────────────

export const startChat = (lang: string) => api<{ id: string; key: string | null }>('/assistant/conversations', { method: 'POST', body: { lang } });
export const currentChat = () => api<ConversationDto | undefined>('/assistant/conversations/current');
export const getChat = (id: string, key?: string | null) => api<ConversationDto>(`/assistant/conversations/${id}`, { headers: keyHeader(key) });
export const escalateChat = (id: string, key?: string | null) =>
  api<ConversationDto>(`/assistant/conversations/${id}/escalate`, { method: 'POST', body: {}, headers: keyHeader(key) });
export const rateMessage = (id: string, value: 1 | -1 | 0, key?: string | null) =>
  api<void>(`/assistant/messages/${id}/rating`, { method: 'POST', body: { value }, headers: keyHeader(key) });
export const confirmProposal = (id: string) => api<{ ref: string; reservationId: string; status: string }>(`/assistant/proposals/${id}/confirm`, { method: 'POST' });

/** Sends a message and calls `onEvent` for each event of the reply stream until it ends. */
export async function sendChat(id: string, key: string | null | undefined, text: string, lang: string, onEvent: (e: StreamEvent) => void) {
  const res = await apiStream(`/assistant/conversations/${id}/messages`, { text, lang }, keyHeader(key));
  const reader = res.body?.getReader();
  if (!reader) return;
  const decoder = new TextDecoder();
  let buffer = '';
  const flush = (block: string) => {
    let name = 'message';
    const data: string[] = [];
    for (const line of block.split('\n')) {
      if (line.startsWith('event:')) name = line.slice(6).trim();
      else if (line.startsWith('data:')) data.push(line.slice(5).replace(/^ /, ''));
    }
    if (!data.length) return;
    try {
      onEvent({ type: name, ...JSON.parse(data.join('\n')) } as StreamEvent);
    } catch {
      /* ignore a malformed event */
    }
  };
  for (;;) {
    const { value, done } = await reader.read();
    if (done) break;
    buffer += decoder.decode(value, { stream: true }).replace(/\r\n/g, '\n');
    let cut;
    while ((cut = buffer.indexOf('\n\n')) >= 0) {
      flush(buffer.slice(0, cut));
      buffer = buffer.slice(cut + 2);
    }
  }
  if (buffer.trim()) flush(buffer);
}

// ── Staff ──────────────────────────────────────────────────────────────────

export const inbox = () => api<InboxRow[]>('/assistant/inbox');
export const takeChat = (id: string) => api<ConversationDto>(`/assistant/conversations/${id}/take`, { method: 'POST' });
export const replyChat = (id: string, text: string) => api<ConversationDto>(`/assistant/conversations/${id}/reply`, { method: 'POST', body: { text } });
export const releaseChat = (id: string) => api<ConversationDto>(`/assistant/conversations/${id}/release`, { method: 'POST' });
export const closeChat = (id: string) => api<ConversationDto>(`/assistant/conversations/${id}/close`, { method: 'POST' });

export type FaqInput = Pick<FaqDto, 'questionEn' | 'answerEn' | 'questionFr' | 'answerFr'>;
export const listFaq = () => api<FaqDto[]>('/assistant/faq');
export const addFaq = (f: FaqInput) => api<FaqDto>('/assistant/faq', { method: 'POST', body: f });
export const updateFaq = (id: string, f: FaqInput) => api<FaqDto>(`/assistant/faq/${id}`, { method: 'PATCH', body: f });
export const deleteFaq = (id: string) => api<void>(`/assistant/faq/${id}`, { method: 'DELETE' });
export const listUnanswered = () => api<Unanswered[]>('/assistant/unanswered');
export const resolveUnanswered = (id: string) => api<void>(`/assistant/unanswered/${id}/resolve`, { method: 'POST' });
export const assistantStats = (days = 7) => api<AssistantStats>('/assistant/stats', { query: { days } });

/** The topics the backend tags conversations with (assistant/Topics.java). */
export const TOPIC_LABEL: Record<string, { en: string; fr: string }> = {
  booking: { en: 'Booking', fr: 'Réservation' },
  cancellation: { en: 'Cancellation', fr: 'Annulation' },
  'my-booking': { en: 'Their booking', fr: 'Leur réservation' },
  availability: { en: 'Availability & prices', fr: 'Disponibilités & tarifs' },
  directions: { en: 'Directions & shuttle', fr: 'Itinéraire & navette' },
  payment: { en: 'Payment', fr: 'Paiement' },
  activities: { en: 'Activities', fr: 'Activités' },
  times: { en: 'Check-in times', fr: 'Horaires' },
  escalation: { en: 'Asked for a person', fr: 'Demande une personne' },
  staff: { en: 'Staff question', fr: 'Question du personnel' },
  other: { en: 'Other', fr: 'Autre' },
};

/** What a running tool shows in the chat ("Checking availability…"). */
export const TOOL_LABEL: Record<string, { en: string; fr: string }> = {
  check_availability: { en: 'Checking availability', fr: 'Vérification des disponibilités' },
  quote: { en: 'Pricing the stay', fr: 'Calcul du prix' },
  packages_and_add_ons: { en: 'Looking at rooms and extras', fr: 'Consultation des chambres et options' },
  escalate_to_staff: { en: 'Calling the reception', fr: 'Appel de la réception' },
  note_unanswered: { en: 'Noting the question for the team', fr: 'Question notée pour l’équipe' },
  my_bookings: { en: 'Looking at your bookings', fr: 'Consultation de vos réservations' },
  propose_booking: { en: 'Preparing your booking', fr: 'Préparation de la réservation' },
  propose_cancellation: { en: 'Preparing the cancellation', fr: 'Préparation de l’annulation' },
  arrivals_departures: { en: 'Reading arrivals and departures', fr: 'Lecture des arrivées et départs' },
  rooms_status: { en: 'Reading the rooms', fr: 'Lecture des chambres' },
  find_reservation: { en: 'Searching bookings', fr: 'Recherche de réservations' },
  find_guest: { en: 'Searching guests', fr: 'Recherche de clients' },
  outstanding_balances: { en: 'Reading balances', fr: 'Lecture des soldes' },
  housekeeping_tasks: { en: 'Reading housekeeping', fr: 'Lecture du ménage' },
  forecast_summary: { en: 'Reading the forecast', fr: 'Lecture des prévisions' },
};
