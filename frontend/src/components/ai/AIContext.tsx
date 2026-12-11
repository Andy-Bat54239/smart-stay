import { createContext, useCallback, useContext, useEffect, useRef, useState, type ReactNode } from 'react';
import { toast } from 'sonner';
import { useLanguage } from '@/context/LanguageContext';
import { useSession } from '@/context/SessionContext';
import { useStore } from '@/data/store';
import { apiMode } from '@/api/mode';
import { codeText, errorText } from '@/api/errors';
import { CHAT_EVENT } from '@/api/live';
import {
  confirmProposal,
  currentChat,
  escalateChat,
  getChat,
  rateMessage,
  saveVisitorChat,
  sendChat,
  startChat,
  visitorChat,
  type Card,
  type ChatStatus,
  type ConversationDto,
  type ProposalState,
} from '@/api/assistant';
import { think, type AIAction } from './brain';

export interface ChatMsg {
  id: number;
  /** The stored message (API mode), for ratings. */
  serverId?: string;
  from: 'user' | 'ai' | 'staff' | 'event';
  text: string;
  actions?: AIAction[];
  /** API mode: proposals, the "Book a stay" button, chat events (EN/FR). */
  cards?: Card[];
  /** API mode: the tools Philo is using or used for this reply. */
  tools?: { name: string; state: 'running' | 'done' | 'error' }[];
  staffName?: string;
  streaming?: boolean;
  rating?: 'up' | 'down';
  /** An error code instead of a reply (offline, failed, too many messages). */
  error?: string;
}

/** API mode: the conversation on the server. */
export interface ChatState {
  id: string;
  status: ChatStatus;
  assignedName: string | null;
  proposals: Record<string, ProposalState>;
}

interface Ctx {
  copilotOpen: boolean;
  setCopilotOpen: (v: boolean) => void;
  paletteOpen: boolean;
  setPaletteOpen: (v: boolean) => void;
  bookingOpen: boolean;
  setBookingOpen: (v: boolean) => void;
  messages: ChatMsg[];
  thinking: boolean;
  ask: (q: string) => void;
  rate: (id: number, r: 'up' | 'down') => void;
  reset: () => void;
  /** API mode: the server conversation (null before the first message). */
  chat: ChatState | null;
  /** Hands the chat to the reception (API mode), or asks the scripted assistant for a person (demo). */
  askForPerson: () => void;
  /** Confirms a booking or cancellation Philo proposed. */
  confirm: (cardId: string) => Promise<void>;
}

const AICtx = createContext<Ctx | null>(null);
let mid = 1;

function fromServer(c: ConversationDto): ChatMsg[] {
  return c.messages.map((m) => {
    const id = mid++;
    if (m.author === 'event') {
      const e = m.cards.find((x) => x.kind === 'event');
      return { id, serverId: m.id, from: 'event', text: m.text, cards: e ? [e] : [] };
    }
    return {
      id,
      serverId: m.id,
      from: m.author === 'person' ? 'user' : m.author === 'staff' ? 'staff' : 'ai',
      text: m.text,
      cards: m.cards,
      staffName: m.staffName ?? undefined,
      rating: m.rating === 1 ? 'up' : m.rating === -1 ? 'down' : undefined,
    };
  });
}

const state = (c: ConversationDto): ChatState => ({ id: c.id, status: c.status, assignedName: c.assignedName, proposals: c.proposals });

export function AIProvider({ children }: { children: ReactNode }) {
  const { lang, t } = useLanguage();
  const { session } = useSession();
  const store = useStore();
  const [copilotOpen, setCopilotOpen] = useState(false);
  const [paletteOpen, setPaletteOpen] = useState(false);
  const [bookingOpen, setBookingOpen] = useState(false);
  const [messages, setMessages] = useState<ChatMsg[]>([]);
  const [thinking, setThinking] = useState(false);
  const [chat, setChat] = useState<ChatState | null>(null);
  const timers = useRef<number[]>([]);
  const chatRef = useRef<{ id: string; key: string | null } | null>(null);
  const sending = useRef(false);

  // keep latest store for async replies
  const ctxRef = useRef({ lang, role: session?.role ?? null, rooms: store.rooms, reservations: store.reservations, guests: store.guests, forecast: store.forecast });
  ctxRef.current = { lang, role: session?.role ?? null, rooms: store.rooms, reservations: store.reservations, guests: store.guests, forecast: store.forecast };

  useEffect(() => () => timers.current.forEach(clearTimeout), []);

  // Global shortcuts: ⌘K / Ctrl+K palette, ⌘J / Ctrl+J copilot
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === 'k') {
        e.preventDefault();
        setPaletteOpen((v) => !v);
      }
      if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === 'j') {
        e.preventDefault();
        setCopilotOpen((v) => !v);
      }
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, []);

  // ── API mode: the conversation lives on the server ──────────────────────

  const apply = useCallback((c: ConversationDto) => {
    if (sending.current) return; // a reply is streaming: the next refresh picks it up
    setChat(state(c));
    setMessages(fromServer(c));
  }, []);

  const refresh = useCallback(async () => {
    const ref = chatRef.current;
    if (!ref) return;
    try {
      apply(await getChat(ref.id, ref.key));
    } catch {
      /* gone (deleted after the retention period): start afresh next time */
    }
  }, [apply]);

  // Load the person's open conversation (signed in) or the one this browser started (visitor).
  useEffect(() => {
    if (!apiMode) return;
    chatRef.current = null;
    setChat(null);
    setMessages([]);
    let alive = true;
    (async () => {
      try {
        if (session) {
          const c = await currentChat();
          if (alive && c) {
            chatRef.current = { id: c.id, key: null };
            apply(c);
          }
        } else {
          const v = visitorChat();
          if (!v) return;
          const c = await getChat(v.id, v.key);
          if (alive) {
            chatRef.current = v;
            apply(c);
          }
        }
      } catch {
        if (!session) saveVisitorChat(null);
      }
    })();
    return () => {
      alive = false;
    };
  }, [session?.id]); // eslint-disable-line react-hooks/exhaustive-deps

  // A receptionist replied or took over: signed-in people hear it live; visitors check every 5 s while staff hold the chat.
  useEffect(() => {
    if (!apiMode) return;
    const onChat = (e: Event) => {
      if ((e as CustomEvent<{ conversationId: string }>).detail.conversationId === chatRef.current?.id) void refresh();
    };
    window.addEventListener(CHAT_EVENT, onChat);
    return () => window.removeEventListener(CHAT_EVENT, onChat);
  }, [refresh]);
  useEffect(() => {
    if (!apiMode || session || !chat || chat.status === 'ai' || chat.status === 'closed') return;
    const timer = window.setInterval(() => void refresh(), 5000);
    return () => window.clearInterval(timer);
  }, [session, chat, refresh]);

  const ensureChat = useCallback(async () => {
    if (chatRef.current) return chatRef.current;
    const started = await startChat(lang);
    chatRef.current = { id: started.id, key: started.key };
    if (!session && started.key) saveVisitorChat({ id: started.id, key: started.key });
    setChat({ id: started.id, status: 'ai', assignedName: null, proposals: {} });
    return chatRef.current;
  }, [lang, session]);

  const askApi = useCallback(async (q: string) => {
    if (sending.current) return;
    sending.current = true;
    const user: ChatMsg = { id: mid++, from: 'user', text: q };
    const id = mid++;
    setMessages((m) => [...m, user]);
    setThinking(true);
    const update = (fn: (x: ChatMsg) => ChatMsg) =>
      setMessages((m) => (m.some((x) => x.id === id) ? m.map((x) => (x.id === id ? fn(x) : x)) : [...m, fn({ id, from: 'ai', text: '', streaming: true })]));
    let status: ChatStatus | null = null;
    let failed = false;
    try {
      const ref = await ensureChat();
      await sendChat(ref.id, ref.key, q, lang, (e) => {
        switch (e.type) {
          case 'text':
            setThinking(false);
            update((x) => ({ ...x, text: x.text + e.text }));
            break;
          case 'reset':
            update((x) => ({ ...x, text: '' }));
            break;
          case 'tool':
            setThinking(false);
            update((x) => {
              const tools = (x.tools ?? []).filter((y) => !(y.name === e.name && y.state === 'running'));
              return { ...x, tools: [...tools, { name: e.name, state: e.state }] };
            });
            break;
          case 'card':
            update((x) => ({ ...x, cards: [...(x.cards ?? []), e.card] }));
            break;
          case 'escalate':
            status = 'waiting';
            break;
          case 'queued':
            status = e.status;
            break;
          case 'done':
            status = e.status;
            update((x) => ({ ...x, serverId: e.messageId, streaming: false }));
            break;
          case 'error':
            failed = true;
            if (e.code === 'assistant-offline' || e.code === 'assistant-failed') update((x) => ({ ...x, text: '', streaming: false, error: e.code }));
            else toast.error(t(codeText(e.code).en, codeText(e.code).fr));
            break;
        }
      });
    } catch (err) {
      failed = true;
      const m = errorText(err);
      update((x) => ({ ...x, text: t(m.en, m.fr), streaming: false, error: 'request', tools: undefined, cards: undefined }));
    } finally {
      setThinking(false);
      sending.current = false;
      setMessages((m) => m.map((x) => (x.id === id && x.streaming ? { ...x, streaming: false } : x)));
      if (status && status !== 'ai') setChat((c) => (c ? { ...c, status: status as ChatStatus } : c));
      // the stored transcript has the proposals' state and any event lines (a failed reply isn't stored: keep it shown)
      if (!failed) void refresh();
    }
  }, [ensureChat, lang, refresh, t]);

  // ── Demo mode: the scripted brain ───────────────────────────────────────

  const askDemo = useCallback((q: string) => {
    const user: ChatMsg = { id: mid++, from: 'user', text: q };
    setMessages((m) => [...m, user]);
    setThinking(true);
    const reply = think(q, ctxRef.current);
    const id = mid++;
    // Simulated latency + token streaming
    const t0 = window.setTimeout(() => {
      setThinking(false);
      setMessages((m) => [...m, { id, from: 'ai', text: '', streaming: true }]);
      const words = reply.text.split(/(\s+)/);
      let i = 0;
      const step = () => {
        i += 3;
        const done = i >= words.length;
        setMessages((m) =>
          m.map((x) => (x.id === id ? { ...x, text: words.slice(0, i).join(''), streaming: !done, actions: done ? reply.actions : undefined } : x)),
        );
        if (!done) timers.current.push(window.setTimeout(step, 28));
      };
      step();
    }, 650);
    timers.current.push(t0);
  }, []);

  const ask = useCallback((q: string) => {
    if (!q.trim()) return;
    setCopilotOpen(true);
    if (apiMode) void askApi(q.trim());
    else askDemo(q.trim());
  }, [askApi, askDemo]);

  const rate = (id: number, r: 'up' | 'down') => {
    const msg = messages.find((x) => x.id === id);
    const next = msg?.rating === r ? undefined : r;
    setMessages((m) => m.map((x) => (x.id === id ? { ...x, rating: next } : x)));
    if (apiMode && msg?.serverId) {
      rateMessage(msg.serverId, next === 'up' ? 1 : next === 'down' ? -1 : 0, chatRef.current?.key).catch(() => undefined);
    }
  };

  const reset = () => {
    setMessages([]);
    if (apiMode) {
      chatRef.current = null;
      setChat(null);
      if (!session) saveVisitorChat(null);
    }
  };

  const askForPerson = () => {
    if (!apiMode) {
      ask(t('Talk to a receptionist', 'Parler à un réceptionniste'));
      return;
    }
    setCopilotOpen(true);
    (async () => {
      try {
        const ref = await ensureChat();
        apply(await escalateChat(ref.id, ref.key));
      } catch (err) {
        const m = errorText(err);
        toast.error(t(m.en, m.fr));
      }
    })();
  };

  const confirm = async (cardId: string) => {
    try {
      const r = await confirmProposal(cardId);
      toast.success(r.status === 'cancelled' ? t(`Booking ${r.ref} cancelled`, `Réservation ${r.ref} annulée`) : t(`Booked — your reference is ${r.ref}`, `Réservé — votre référence est ${r.ref}`));
    } catch (err) {
      const m = errorText(err);
      toast.error(t(m.en, m.fr));
    }
    await refresh();
  };

  return (
    <AICtx.Provider
      value={{ copilotOpen, setCopilotOpen, paletteOpen, setPaletteOpen, bookingOpen, setBookingOpen, messages, thinking, ask, rate, reset, chat, askForPerson, confirm }}
    >
      {children}
    </AICtx.Provider>
  );
}

export function useAI() {
  const c = useContext(AICtx);
  if (!c) throw new Error('useAI must be used inside AIProvider');
  return c;
}
