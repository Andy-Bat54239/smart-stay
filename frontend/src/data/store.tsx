import { createContext, useCallback, useContext, useEffect, useMemo, useReducer, useRef, type ReactNode } from 'react';
import { apiMode } from '@/api/mode';
import { useApiError } from '@/api/errors';
import { useLiveEvents } from '@/api/live';
import type { LiveTopic } from '@/api/types';
import { useLanguage } from '@/context/LanguageContext';
import { toast } from 'sonner';
import { isSent, loadCore, mergeAudit, send } from '@/api/sync';
import { isSameDay } from 'date-fns';
import {
  ADD_ONS,
  seedGuests,
  seedReservations,
  seedRooms,
  DEMO_TAX,
  type TaxRates,
  type Guest,
  type Reservation,
  type ResStatus,
  type Room,
  type RoomStatus,
  type RoomType,
} from './seed';
import type { Forecast } from './forecast';
import { nights, today } from '@/lib/utils';
import { useSession, type Role } from '@/context/SessionContext';
import {
  seedAudit, seedBroadcasts, seedCharges, seedLost, seedNotices, seedPermissions, seedRules, seedStock, seedTeam, seedUsers,
  type AuditCat, type AuditEntry, type AutoRule, type Broadcast, type Channel, type Charge, type HkTask, type LostItem, type Module, type Notice,
  type Payment, type Perm, type ReportSchedule, type ScheduleInput, type StaffUser, type StockItem, type TaskStage, type TeamMember,
} from './seed2';

export interface ActivityItem {
  id: string;
  at: Date;
  en: string;
  fr: string;
  kind: 'checkin' | 'checkout' | 'booking' | 'room' | 'payment' | 'ai';
}

interface State {
  rooms: Room[];
  guests: Guest[];
  reservations: Reservation[];
  activity: ActivityItem[];
  charges: Charge[];
  payments: Payment[];
  users: StaffUser[];
  audit: AuditEntry[];
  notices: Notice[];
  permissions: Record<Role, Record<Module, Perm>>;
  broadcasts: Broadcast[];
  rules: AutoRule[];
  lost: LostItem[];
  stock: StockItem[];
  /** Open cleaning tasks (one per dirty room) and the housekeepers they can go to. */
  tasks: HkTask[];
  team: TeamMember[];
  /** API mode only (the demo Reports page keeps its own list). */
  reportSchedules: ReportSchedule[];
  /** API mode only: the latest occupancy forecast (null until loaded, or when the role can't read it). */
  forecast: Forecast | null;
}

/** The slices that come from the API in API mode. */
export type StoreData = Pick<
  State,
  'rooms' | 'guests' | 'reservations' | 'charges' | 'payments' | 'users' | 'permissions' | 'audit' | 'activity' | 'notices' | 'lost' | 'stock' | 'tasks' | 'team'
  | 'rules' | 'broadcasts' | 'reportSchedules' | 'forecast'
>;

const NO_PERMS = Object.fromEntries(
  (['guest', 'receptionist', 'housekeeping', 'finance', 'manager', 'admin'] as Role[]).map((r) => [r, Object.fromEntries(Object.keys(seedPermissions.admin).map((m) => [m, 'none']))]),
) as Record<Role, Record<Module, Perm>>;
const EMPTY: StoreData = {
  rooms: [], guests: [], reservations: [], charges: [], payments: [], users: [], permissions: NO_PERMS, audit: [], activity: [], notices: [],
  lost: [], stock: [], tasks: [], team: [], rules: [], broadcasts: [], reportSchedules: [], forecast: null,
};

export type Action =
  | { type: 'assign'; resId: string; roomId: string }
  | { type: 'status'; resId: string; status: ResStatus }
  | { type: 'room'; roomId: string; status: RoomStatus; note?: string }
  | { type: 'create'; res: Reservation; guest?: Guest }
  | { type: 'charge'; charge: Charge }
  | { type: 'pay'; payment: Payment }
  | { type: 'guest'; id: string; patch: Partial<Guest> }
  | { type: 'guest-add'; guest: Guest }
  | { type: 'user-add'; user: StaffUser }
  | { type: 'user'; id: string; patch: Partial<StaffUser> }
  | { type: 'notice-read'; id: string | 'all'; role: Role }
  | { type: 'notice-add'; notice: Notice }
  | { type: 'perm'; role: Role; module: Module; perm: Perm }
  | { type: 'broadcast'; b: Broadcast }
  /** Mock mode only: API mode posts broadcasts directly (the answer carries the recipient counts). */
  | { type: 'broadcast-cancel'; id: string }
  /** On/off and/or the channels, in the order they are tried. */
  | { type: 'rule'; id: string; on?: boolean; channels?: Channel[] }
  | { type: 'lost-add'; item: LostItem }
  | { type: 'lost'; id: string; status: LostItem['status'] }
  | { type: 'stock'; id: string; delta: number }
  /** 'done' = inspected: the task leaves the board and the room becomes available. */
  | { type: 'task-stage'; id: string; stage: TaskStage | 'done' }
  | { type: 'task-assign'; id: string; assigneeId: string | null }
  /** API mode only: scheduled reports (the server audits them). */
  | { type: 'schedule-add'; input: ScheduleInput }
  | { type: 'schedule-update'; id: string; patch: Partial<ScheduleInput> & { active?: boolean } }
  | { type: 'schedule-delete'; id: string }
  /** API mode only: forecast events, price decisions (prices don't change) and refreshing (the server audits them). */
  | { type: 'forecast-event-add'; name: string; start: Date; end: Date; points: number }
  | { type: 'forecast-event-delete'; id: string }
  | { type: 'price-decision'; date: Date; roomType: RoomType; change: number; decision: 'accepted' | 'dismissed' }
  | { type: 'forecast-refresh' }
  | { type: 'audit'; cat: AuditCat; en: string; fr: string; risk?: AuditEntry['risk'] }
  /** API mode: replace the core slices with the server's (null = signed out). */
  | { type: 'load'; data: StoreData | null };

type Actor = { actor: string; role: Role | 'system' };

const minutesAgo = (m: number) => new Date(Date.now() - m * 60_000);

const demo: State = {
  rooms: seedRooms,
  guests: seedGuests.map((g) =>
    g.id === 'G003' ? { ...g, idType: 'Passport', idNumber: 'CM9876543', address: 'Douala, Cameroun' } : { ...g, idType: 'CNI', idNumber: `GA${g.id.slice(1)}48${g.phone.slice(-2)}`, address: 'Port-Gentil', marketing: true },
  ),
  reservations: seedReservations,
  charges: seedCharges,
  payments: seedReservations
    .filter((r) => r.paid > 0)
    .map((r, i) => ({
      id: `P${i}`,
      resId: r.id,
      at: r.status === 'checked-in' ? new Date(Date.now() - (i + 1) * 18 * 60000) : new Date(r.checkIn.getTime() - 5 * 86400000),
      method: (['airtel', 'moov', 'card', 'cash', 'bank'] as const)[i % 5],
      amount: r.paid,
      ref: `TX${70412 + i * 37}`,
      kind: (r.status === 'checked-in' || r.status === 'checked-out') && r.paid > 0 ? 'payment' : 'deposit',
    })),
  users: seedUsers,
  audit: seedAudit,
  notices: seedNotices,
  permissions: seedPermissions,
  broadcasts: seedBroadcasts,
  rules: seedRules,
  lost: seedLost,
  stock: seedStock,
  tasks: seedRooms
    .filter((r) => r.status === 'dirty')
    .map((r) => ({ id: `T-${r.id}`, roomId: r.id, stage: 'todo' as const, ...(r.id === 'R102' ? { assigneeId: 'Amina Mba', assignee: 'Amina Mba' } : {}) })),
  team: seedTeam,
  reportSchedules: [],
  forecast: null,
  activity: [
    { id: 'a1', at: minutesAgo(6), en: 'Christelle Mba checked out of 102', fr: 'Christelle Mba a quitté la 102', kind: 'checkout' },
    { id: 'a2', at: minutesAgo(18), en: 'Airtel Money payment 38 499 FCFA · LP-4811', fr: 'Paiement Airtel Money 38 499 FCFA · LP-4811', kind: 'payment' },
    { id: 'a3', at: minutesAgo(42), en: 'AI flagged overbooking risk on Saturday', fr: "L'IA signale un risque de surréservation samedi", kind: 'ai' },
    { id: 'a4', at: minutesAgo(75), en: 'New OTA booking from Kofi Mensah', fr: 'Nouvelle réservation OTA de Kofi Mensah', kind: 'booking' },
    { id: 'a5', at: minutesAgo(130), en: 'Room 103 set to maintenance (A/C)', fr: 'Chambre 103 en maintenance (clim)', kind: 'room' },
  ],
};

// API mode starts with no core data; it arrives after sign-in (the other slices stay on demo data).
const initial: State = apiMode ? { ...demo, ...EMPTY } : demo;

let actId = 100;
const log = (en: string, fr: string, kind: ActivityItem['kind']): ActivityItem => ({
  id: `a${actId++}`,
  at: new Date(),
  en,
  fr,
  kind,
});

let auditId = 1000;
function withAudit(s: State, who: Actor, cat: AuditCat, en: string, fr: string, risk?: AuditEntry['risk']): State {
  const ip = { admin: '41.158.12.4', manager: '41.158.12.3', receptionist: '41.158.12.9', housekeeping: '41.158.12.11', finance: '41.158.12.5', guest: 'web', system: undefined }[who.role];
  return { ...s, audit: [{ id: `L${auditId++}`, at: new Date(), actor: who.actor, role: who.role, cat, en, fr, ip, risk }, ...s.audit] };
}

function reducer(state: State, act: Action & Actor): State {
  const s = apiMode ? core(state, act) : followRooms(core(state, act));
  const g = (id: string) => state.guests.find((x) => x.id === id)?.name ?? '—';
  const res = 'resId' in act ? state.reservations.find((r) => r.id === act.resId) : undefined;
  switch (act.type) {
    case 'assign':
      return withAudit(s, act, 'room', `Assigned ${res?.ref} to room ${state.rooms.find((r) => r.id === act.roomId)?.number}`, `${res?.ref} attribuée à la chambre ${state.rooms.find((r) => r.id === act.roomId)?.number}`);
    case 'status':
      return withAudit(s, act, 'reservation', `${res?.ref} (${g(res!.guestId)}) → ${act.status}`, `${res?.ref} (${g(res!.guestId)}) → ${act.status}`);
    case 'create':
      return withAudit(s, act, 'reservation', `Created booking ${act.res.ref}`, `Réservation ${act.res.ref} créée`);
    case 'room':
      return withAudit(s, act, 'room', `Room ${state.rooms.find((r) => r.id === act.roomId)?.number} → ${act.status}`, `Chambre ${state.rooms.find((r) => r.id === act.roomId)?.number} → ${act.status}`);
    case 'task-stage':
    case 'task-assign': {
      const task = state.tasks.find((x) => x.id === act.id);
      const n = state.rooms.find((r) => r.id === task?.roomId)?.number;
      const who = act.type === 'task-assign' ? state.team.find((m) => m.id === act.assigneeId)?.name : undefined;
      return act.type === 'task-stage'
        ? withAudit(s, act, 'room', `Room ${n} cleaning: ${task?.stage} → ${act.stage}`, `Ménage chambre ${n} : ${task?.stage} → ${act.stage}`)
        : withAudit(s, act, 'room', who ? `Room ${n} cleaning assigned to ${who}` : `Room ${n} cleaning unassigned`, who ? `Ménage chambre ${n} attribué à ${who}` : `Ménage chambre ${n} non attribué`);
    }
    case 'charge':
      return withAudit(s, act, 'billing', `${act.charge.amount < 0 ? 'Discount' : 'Charge'} ${act.charge.amount} FCFA on ${res?.ref}: ${act.charge.en}`, `${act.charge.amount < 0 ? 'Remise' : 'Débit'} ${act.charge.amount} FCFA sur ${res?.ref} : ${act.charge.fr}`, act.charge.amount < 0 ? 'medium' : undefined);
    case 'pay':
      return withAudit(s, act, 'billing', `${act.payment.kind} ${act.payment.amount} FCFA via ${act.payment.method} on ${res?.ref}`, `${act.payment.kind} ${act.payment.amount} FCFA via ${act.payment.method} sur ${res?.ref}`, act.payment.amount < 0 ? 'medium' : undefined);
    case 'guest':
      return withAudit(s, act, 'guest-data', `Updated guest ${g(act.id)}${act.patch.blacklisted ? ' (blacklisted)' : ''}`, `Client ${g(act.id)} modifié${act.patch.blacklisted ? ' (liste noire)' : ''}`, act.patch.blacklisted ? 'medium' : undefined);
    case 'guest-add':
      return withAudit(s, act, 'guest-data', `Registered guest ${act.guest.name}`, `Client ${act.guest.name} enregistré`);
    case 'user-add':
      return withAudit(s, act, 'user', `Created staff account ${act.user.email} (${act.user.role})`, `Compte ${act.user.email} créé (${act.user.role})`);
    case 'user': {
      const u = state.users.find((x) => x.id === act.id);
      return withAudit(s, act, 'user', `Updated ${u?.email}: ${Object.entries(act.patch).map(([k, v]) => `${k}=${String(v)}`).join(', ')}`, `${u?.email} modifié : ${Object.entries(act.patch).map(([k, v]) => `${k}=${String(v)}`).join(', ')}`, act.patch.status === 'suspended' || act.patch.role ? 'medium' : undefined);
    }
    case 'perm':
      return withAudit(s, act, 'settings', `Permission ${act.role}/${act.module} → ${act.perm}`, `Permission ${act.role}/${act.module} → ${act.perm}`, 'medium');
    case 'broadcast':
      return withAudit(s, act, 'settings',
        act.b.status === 'scheduled' ? `Broadcast scheduled: ${act.b.title}` : `Broadcast sent: ${act.b.title}`,
        act.b.status === 'scheduled' ? `Diffusion programmée : ${act.b.title}` : `Diffusion envoyée : ${act.b.title}`);
    case 'broadcast-cancel': {
      const b = state.broadcasts.find((x) => x.id === act.id);
      return withAudit(s, act, 'settings', `Scheduled broadcast cancelled: ${b?.title ?? act.id}`, `Diffusion programmée annulée : ${b?.title ?? act.id}`);
    }
    case 'rule': {
      const r = state.rules.find((x) => x.id === act.id);
      const what = act.on !== undefined ? (act.on ? ['switched on', 'activée'] : ['paused', 'suspendue']) : [`channels ${act.channels?.join(' → ')}`, `canaux ${act.channels?.join(' → ')}`];
      return withAudit(s, act, 'settings', `Automation “${r?.en ?? act.id}”: ${what[0]}`, `Automatisation « ${r?.fr ?? act.id} » : ${what[1]}`);
    }
    case 'audit':
      return withAudit(s, act, act.cat, act.en, act.fr, act.risk);
    default:
      return s;
  }
}

/** Demo mode, like the server: every dirty room has a task; it goes once the room is no longer dirty or in maintenance. */
function followRooms(s: State): State {
  const byRoom = new Map(s.tasks.map((x) => [x.roomId, x]));
  const kept = s.tasks.filter((x) => ['dirty', 'maintenance'].includes(s.rooms.find((r) => r.id === x.roomId)?.status ?? ''));
  const added = s.rooms.filter((r) => r.status === 'dirty' && !byRoom.has(r.id)).map((r): HkTask => ({ id: `T-${r.id}-${Date.now()}`, roomId: r.id, stage: 'todo' }));
  return kept.length === s.tasks.length && !added.length ? s : { ...s, tasks: [...kept, ...added] };
}

function core(s: State, a: Action & Partial<Actor>): State {
  const guestName = (id: string) => s.guests.find((g) => g.id === id)?.name ?? '—';
  switch (a.type) {
    case 'assign': {
      const room = s.rooms.find((r) => r.id === a.roomId)!;
      const res = s.reservations.find((r) => r.id === a.resId)!;
      const startsToday = isSameDay(res.checkIn, today());
      return {
        ...s,
        reservations: s.reservations.map((r) =>
          r.id === a.resId
            ? { ...r, roomId: a.roomId, roomType: room.type, status: r.status === 'pending' ? 'confirmed' : r.status }
            : r,
        ),
        rooms: startsToday
          ? s.rooms.map((r) => (r.id === a.roomId && r.status === 'available' ? { ...r, status: 'reserved' } : r))
          : s.rooms,
        activity: [
          log(`${guestName(res.guestId)} assigned to room ${room.number}`, `${guestName(res.guestId)} assigné(e) à la chambre ${room.number}`, 'room'),
          ...s.activity,
        ],
      };
    }
    case 'status': {
      const res = s.reservations.find((r) => r.id === a.resId)!;
      let rooms = s.rooms;
      let entry: ActivityItem | null = null;
      if (a.status === 'checked-in' && res.roomId) {
        rooms = rooms.map((r) => (r.id === res.roomId ? { ...r, status: 'occupied' } : r));
        entry = log(`${guestName(res.guestId)} checked in`, `${guestName(res.guestId)} est arrivé(e)`, 'checkin');
      }
      if (a.status === 'checked-out' && res.roomId) {
        rooms = rooms.map((r) => (r.id === res.roomId ? { ...r, status: 'dirty' } : r));
        entry = log(`${guestName(res.guestId)} checked out`, `${guestName(res.guestId)} est parti(e)`, 'checkout');
      }
      if (a.status === 'cancelled') {
        entry = log(`Booking ${res.ref} cancelled`, `Réservation ${res.ref} annulée`, 'booking');
        if (res.roomId && isSameDay(res.checkIn, today()))
          rooms = rooms.map((r) => (r.id === res.roomId && r.status === 'reserved' ? { ...r, status: 'available' } : r));
      }
      if (a.status === 'confirmed') entry = log(`Booking ${res.ref} confirmed`, `Réservation ${res.ref} confirmée`, 'booking');
      return {
        ...s,
        rooms,
        reservations: s.reservations.map((r) => (r.id === a.resId ? { ...r, status: a.status } : r)),
        activity: entry ? [entry, ...s.activity] : s.activity,
      };
    }
    case 'room': {
      const room = s.rooms.find((r) => r.id === a.roomId)!;
      return {
        ...s,
        rooms: s.rooms.map((r) => (r.id === a.roomId ? { ...r, status: a.status, maintenanceNote: a.status === 'maintenance' ? a.note ?? r.maintenanceNote : undefined } : r)),
        activity: [log(`Room ${room.number} → ${a.status}`, `Chambre ${room.number} → ${a.status}`, 'room'), ...s.activity],
      };
    }
    case 'create': {
      const guests = a.guest ? [a.guest, ...s.guests] : s.guests;
      const name = guests.find((g) => g.id === a.res.guestId)?.name ?? '—';
      return {
        ...s,
        guests,
        reservations: [a.res, ...s.reservations],
        activity: [log(`New booking ${a.res.ref} for ${name}`, `Nouvelle réservation ${a.res.ref} pour ${name}`, 'booking'), ...s.activity],
      };
    }
    case 'charge':
      return { ...s, charges: [...s.charges, a.charge] };
    case 'pay':
      return {
        ...s,
        payments: [...s.payments, a.payment],
        reservations: s.reservations.map((r) => (r.id === a.payment.resId ? { ...r, paid: r.paid + a.payment.amount } : r)),
        activity: [log(`${a.payment.amount < 0 ? 'Refund' : 'Payment'} ${Math.abs(a.payment.amount)} FCFA · ${a.payment.method}`, `${a.payment.amount < 0 ? 'Remboursement' : 'Paiement'} ${Math.abs(a.payment.amount)} FCFA · ${a.payment.method}`, 'payment'), ...s.activity],
      };
    case 'guest':
      return { ...s, guests: s.guests.map((g) => (g.id === a.id ? { ...g, ...a.patch } : g)) };
    case 'guest-add':
      return { ...s, guests: [a.guest, ...s.guests] };
    case 'user-add':
      return { ...s, users: [...s.users, a.user] };
    case 'user':
      return { ...s, users: s.users.map((u) => (u.id === a.id ? { ...u, ...a.patch } : u)) };
    case 'notice-read':
      return { ...s, notices: s.notices.map((n) => (a.id === 'all' ? (n.roles.includes(a.role) ? { ...n, read: true } : n) : n.id === a.id ? { ...n, read: true } : n)) };
    case 'notice-add':
      return { ...s, notices: [a.notice, ...s.notices] };
    case 'perm':
      return { ...s, permissions: { ...s.permissions, [a.role]: { ...s.permissions[a.role], [a.module]: a.perm } } };
    case 'broadcast':
      return { ...s, broadcasts: [a.b, ...s.broadcasts] };
    case 'broadcast-cancel':
      return { ...s, broadcasts: s.broadcasts.map((b) => (b.id === a.id && b.status === 'scheduled' ? { ...b, status: 'cancelled' } : b)) };
    case 'rule':
      return { ...s, rules: s.rules.map((r) => (r.id === a.id ? { ...r, on: a.on ?? r.on, channels: a.channels ?? r.channels } : r)) };
    case 'lost-add':
      return { ...s, lost: [a.item, ...s.lost] };
    case 'lost':
      return { ...s, lost: s.lost.map((l) => (l.id === a.id ? { ...l, status: a.status } : l)) };
    case 'stock':
      return { ...s, stock: s.stock.map((x) => (x.id === a.id ? { ...x, qty: Math.max(0, x.qty + a.delta) } : x)) };
    case 'task-stage': {
      const task = s.tasks.find((x) => x.id === a.id);
      if (!task) return s;
      if (a.stage === 'done') {
        const room = s.rooms.find((r) => r.id === task.roomId)!;
        return {
          ...s,
          tasks: s.tasks.filter((x) => x.id !== a.id),
          rooms: s.rooms.map((r) => (r.id === task.roomId ? { ...r, status: 'available' } : r)),
          activity: [log(`Room ${room.number} → available`, `Chambre ${room.number} → available`, 'room'), ...s.activity],
        };
      }
      // Starting a task gives it to the housekeeper who starts it, as on the server.
      const me = a.role === 'housekeeping' && !task.assigneeId && a.stage !== 'todo' ? { assigneeId: a.actor, assignee: a.actor } : {};
      const now = new Date();
      const times =
        a.stage === 'todo' ? { startedAt: undefined, cleanedAt: undefined }
        : a.stage === 'in-progress' ? { startedAt: task.startedAt ?? now, cleanedAt: undefined }
        : { startedAt: task.startedAt ?? now, cleanedAt: now };
      return { ...s, tasks: s.tasks.map((x) => (x.id === a.id ? { ...x, ...me, ...times, stage: a.stage as TaskStage } : x)) };
    }
    case 'task-assign': {
      const who = s.team.find((m) => m.id === a.assigneeId);
      return { ...s, tasks: s.tasks.map((x) => (x.id === a.id ? { ...x, assigneeId: who?.id, assignee: who?.name } : x)) };
    }
    case 'audit':
      return s;
    case 'schedule-add':
    case 'schedule-update':
    case 'schedule-delete':
    case 'forecast-event-add':
    case 'forecast-event-delete':
    case 'price-decision':
    case 'forecast-refresh':
      return s; // sent to the API, which answers with the new list on reload
    case 'load':
      if (!a.data) return { ...s, ...EMPTY };
      // keep entries logged in the browser (ids L…) for actions that have no backend yet
      return { ...s, ...a.data, audit: mergeAudit(s.audit.filter((e) => e.id.startsWith('L')), a.data.audit) };
  }
}

interface Ctx extends State {
  /** Resolves false if the API refused the change (the error is already shown). Mock mode always succeeds. */
  dispatch: (a: Action) => Promise<boolean>;
  /** API mode: fetch the core slices again (after a change made outside dispatch). */
  reload: () => Promise<void>;
  guest: (id: string) => Guest | undefined;
  room: (id: string | null) => Room | undefined;
}

const StoreContext = createContext<Ctx | null>(null);

export function StoreProvider({ children }: { children: ReactNode }) {
  const [state, raw] = useReducer(reducer, initial);
  const { session } = useSession();
  const fail = useApiError();
  const latest = useRef(state);
  latest.current = state;

  // API mode: one load at a time; a reload asked for meanwhile runs once more right after, with the
  // session as it is then (access may have changed while the first load ran).
  const inFlight = useRef<Promise<void> | null>(null);
  const again = useRef(false);
  const current = useRef(session);
  current.current = session;
  const reload = useCallback(async () => {
    if (!apiMode || !session) return;
    if (inFlight.current) {
      again.current = true;
      return inFlight.current;
    }
    const run = async () => {
      do {
        again.current = false;
        const who = current.current;
        if (!who) return;
        try {
          raw({ type: 'load', data: await loadCore(who), actor: 'system', role: 'system' });
        } catch (err) {
          fail(err);
        }
      } while (again.current);
    };
    inFlight.current = run().finally(() => {
      inFlight.current = null;
    });
    return inFlight.current;
  }, [session, fail]);

  // API mode: reload shortly after the server says data changed (several events in a row → one reload),
  // and pop up new notices addressed to us (not the ones we caused ourselves).
  const { t } = useLanguage();
  const soonTimer = useRef<ReturnType<typeof setTimeout>>(undefined);
  const reloadSoon = useCallback(() => {
    clearTimeout(soonTimer.current);
    soonTimer.current = setTimeout(() => void reload(), 250);
  }, [reload]);
  // the assistant's conversations and the security page's requests, devices and alerts aren't in the store:
  // those pages follow them themselves
  const onChange = useCallback((topics: LiveTopic[]) => {
    if (topics.length && topics.every((x) => x === 'assistant' || x === 'security')) return;
    reloadSoon();
  }, [reloadSoon]);
  useLiveEvents(session?.id, onChange, ({ notice, mine }) => {
    reloadSoon();
    if (mine) return;
    const text = t(notice.en, notice.fr);
    if (notice.priority === 'high') toast.warning(text);
    else toast(text);
  });

  useEffect(() => {
    if (!apiMode) return;
    if (session) reload();
    else raw({ type: 'load', data: null, actor: 'system', role: 'system' });
  }, [session?.id, JSON.stringify(session?.permissions)]); // eslint-disable-line

  // API mode: until the store has loaded, use our own row of the matrix from the session, so
  // routes and the sidebar are right from the first render (a page reload no longer bounces).
  const permissions = useMemo(
    () => (apiMode && session?.permissions && state.permissions === NO_PERMS ? { ...state.permissions, [session.role]: { ...state.permissions[session.role], ...session.permissions } } : state.permissions),
    [state.permissions, session],
  );

  const value = useMemo<Ctx>(
    () => ({
      ...state,
      permissions,
      dispatch: async (a: Action) => {
        const who = { actor: session ? session.name : 'Guest (web)', role: session?.role ?? ('guest' as Role) };
        if (!apiMode || !isSent(a)) {
          raw({ ...a, ...who });
          return true;
        }
        try {
          await send(a, latest.current);
          await reload();
          return true;
        } catch (err) {
          fail(err);
          return false;
        }
      },
      reload,
      guest: (id) => state.guests.find((g) => g.id === id),
      room: (id) => (id ? state.rooms.find((r) => r.id === id) : undefined),
    }),
    [state, permissions, session, reload, fail],
  );
  return <StoreContext.Provider value={value}>{children}</StoreContext.Provider>;
}

export function useStore() {
  const ctx = useContext(StoreContext);
  if (!ctx) throw new Error('useStore must be used inside StoreProvider');
  return ctx;
}

// ── Pricing ──────────────────────────────────────────────────────────────────
export interface TaxAmount {
  code: 'VAT' | 'SERVICE';
  en: string;
  fr: string;
  rate: number;
  amount: number;
}

/** Each line is round(subtotal × rate), as on the server (rates kept in basis points there). */
export function taxLines(subtotal: number, rates: TaxRates): TaxAmount[] {
  const line = (rate: number) => Math.round((subtotal * Math.round(rate * 10000)) / 10000);
  const out: TaxAmount[] = [];
  if (rates.vat > 0) out.push({ code: 'VAT', en: 'VAT', fr: 'TVA', rate: rates.vat, amount: line(rates.vat) });
  if (rates.service > 0) out.push({ code: 'SERVICE', en: 'Service charge', fr: 'Frais de service', rate: rates.service, amount: line(rates.service) });
  return out;
}

/** A booking's rates: the ones it was made with (API), or the demo's. */
export const ratesOf = (r: Reservation): TaxRates => (r.vatRate !== undefined ? { vat: r.vatRate, service: r.serviceRate ?? 0 } : DEMO_TAX);

/** "10 %" / "10%" */
export const pctLabel = (rate: number, lang: 'en' | 'fr') => {
  const p = Math.round(rate * 10000) / 100;
  return lang === 'fr' ? `${String(p).replace('.', ',')} %` : `${p}%`;
};

export function quote(nightly: number, n: number, adults: number, addOnIds: string[], discountPct = 0, rates: TaxRates = DEMO_TAX) {
  const room = nightly * n;
  const extras = addOnIds.reduce((sum, id) => {
    const a = ADD_ONS.find((x) => x.id === id);
    if (!a) return sum;
    return sum + a.price * (a.per === 'person' ? adults : a.per === 'night' ? n : 1);
  }, 0);
  const discount = Math.round((room + extras) * (discountPct / 100));
  const subtotal = room + extras - discount;
  const taxes = taxLines(subtotal, rates);
  const tax = taxes.reduce((t, x) => t + x.amount, 0);
  return { room, extras, discount, subtotal, taxes, tax, total: subtotal + tax };
}

export function resTotal(r: Reservation, rooms: Room[]) {
  if (r.total !== undefined) return r.total; // API: the server's folio total
  const nightly = rooms.find((x) => x.id === r.roomId)?.price ?? rooms.find((x) => x.type === r.roomType)!.price;
  return quote(nightly, nights(r.checkIn, r.checkOut), r.adults, r.addOns, 0, ratesOf(r)).total;
}

/** Rooms free for the whole [from, to) range. */
export function availableRooms(rooms: Room[], reservations: Reservation[], from: Date, to: Date, ignoreResId?: string) {
  return rooms.filter((room) => {
    if (room.status === 'maintenance') return false;
    return !reservations.some(
      (r) =>
        r.id !== ignoreResId &&
        r.roomId === room.id &&
        r.status !== 'cancelled' &&
        r.status !== 'checked-out' &&
        r.checkIn < to &&
        r.checkOut > from,
    );
  });
}

/** AI-style room suggestion: scores free rooms by fit with guest preferences and party size. */
export function suggestRooms(rooms: Room[], reservations: Reservation[], res: Reservation, guest?: Guest) {
  const free = availableRooms(rooms, reservations, res.checkIn, res.checkOut, res.id);
  const prefs = (guest?.preferences ?? []).join(' ').toLowerCase();
  return free
    .map((room) => {
      let score = 50;
      const reasons: { en: string; fr: string }[] = [];
      if (room.type === res.roomType) {
        score += 25;
        reasons.push({ en: `Matches booked ${room.type} type`, fr: `Correspond au type ${room.type} réservé` });
      }
      if (room.capacity >= res.adults) score += 8;
      else score -= 40;
      if (prefs.includes('sea') && room.view?.en === 'Sea') {
        score += 12;
        reasons.push({ en: 'Guest prefers sea view', fr: 'Le client préfère la vue mer' });
      }
      if (prefs.includes('high floor') && room.floor >= 3) {
        score += 10;
        reasons.push({ en: 'Guest prefers a high floor', fr: 'Le client préfère un étage élevé' });
      }
      if (prefs.includes('ground floor') && room.floor === 1) {
        score += 10;
        reasons.push({ en: 'Guest prefers ground floor', fr: 'Le client préfère le rez-de-chaussée' });
      }
      if (prefs.includes('quiet') && room.floor >= 2) {
        score += 6;
        reasons.push({ en: 'Quieter upper floor', fr: 'Étage plus calme' });
      }
      if (room.status === 'available') {
        score += 5;
        reasons.push({ en: 'Clean and ready now', fr: 'Propre et prête' });
      }
      if (room.status === 'dirty') score -= 8;
      return { room, score: Math.min(99, score), reasons };
    })
    .sort((a, b) => b.score - a.score);
}

// ── Folio (guest bill) ───────────────────────────────────────────────────────
export function folio(r: Reservation, s: { rooms: Room[]; charges: Charge[]; payments: Payment[] }) {
  const room = s.rooms.find((x) => x.id === r.roomId) ?? s.rooms.find((x) => x.type === r.roomType);
  const rate = r.nightlyRate ?? room?.price ?? 0; // API bookings keep the rate they were booked at
  const number = r.roomNumber ?? room?.number;
  const n = nights(r.checkIn, r.checkOut);
  const lines: { en: string; fr: string; qty: number; unit: number; amount: number; kind: string; at?: Date }[] = [
    { en: r.roomId ? `${r.roomType} room ${number}` : `${r.roomType} room (to be assigned)`, fr: r.roomId ? `Chambre ${r.roomType} ${number}` : `Chambre ${r.roomType} (à attribuer)`, qty: n, unit: rate, amount: rate * n, kind: 'room' },
  ];
  r.addOns.forEach((id) => {
    const a = ADD_ONS.find((x) => x.id === id);
    if (!a) return;
    const qty = a.per === 'person' ? r.adults : a.per === 'night' ? n : 1;
    lines.push({ en: a.en, fr: a.fr, qty, unit: a.price, amount: a.price * qty, kind: 'addon' });
  });
  s.charges.filter((c) => c.resId === r.id).forEach((c) => lines.push({ en: c.en, fr: c.fr, qty: 1, unit: c.amount, amount: c.amount, kind: c.kind, at: c.at }));
  const subtotal = lines.reduce((t, l) => t + l.amount, 0);
  const taxes = taxLines(subtotal, ratesOf(r));
  const tax = taxes.reduce((t, x) => t + x.amount, 0);
  const total = subtotal + tax;
  const pays = s.payments.filter((p) => p.resId === r.id);
  const paid = pays.reduce((t, p) => t + p.amount, 0);
  return { lines, subtotal, taxes, tax, total, payments: pays, paid, balance: total - paid };
}
