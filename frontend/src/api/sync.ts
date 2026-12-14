// API mode: load the store's core slices from the backend, and send store actions to it.
// The assistant has no backend yet and stays on the demo data; report figures are read by the
// Reports page itself (src/api/reports.ts).
import type { Role, Session } from '@/context/SessionContext';
import type { Guest } from '@/data/seed';
import { MODULES, type AuditEntry, type Module, type Perm } from '@/data/seed2';
import type { Action, StoreData } from '@/data/store';
import { api, ApiError } from './client';
import { isoDay, stubGuest, stubRoom, toActivity, toAudit, toBroadcast, toCharge, toForecast, toGuest, toLost, toNotice, toPayment, toReservation, toRoom, toRule, toSchedule, toStaff, toStock, toTask, toTeamMember } from './mappers';
import type { ActivityDto, AuditDto, BroadcastDto, ChargeDto, ForecastDto, GuestDto, LostDto, NoticeDto, Page, PaymentDto, ReservationDto, RoomDto, RuleDto, ScheduleDto, StaffDto, StockDto, TaskDto, TeamMemberDto } from './types';

const CURRENT = { scope: 'current' };

const ROLES: Role[] = ['guest', 'receptionist', 'housekeeping', 'finance', 'manager', 'admin'];

/** GET that answers undefined when the role may not read it, instead of failing the whole load. */
async function maybe<T>(allowed: boolean, path: string, query?: Record<string, string | number>): Promise<T | undefined> {
  if (!allowed) return undefined;
  try {
    return await api<T>(path, { query });
  } catch (err) {
    if (err instanceof ApiError && (err.status === 403 || err.status === 404)) return undefined;
    throw err;
  }
}

/** Everything the signed-in role can see, as store slices. */
export async function loadCore(session: Session): Promise<StoreData> {
  const can = (m: Module) => (session.permissions?.[m] ?? 'none') !== 'none';
  const staff = session.role !== 'guest';
  const hk = staff && can('housekeeping');
  // Automations and broadcasts are the manager's and the administrator's.
  const messaging = (session.role === 'manager' || session.role === 'admin') && can('notifications');
  const [rooms, guests, myGuest, reservations, charges, payments, users, matrix, audit, activity, notices, tasks, team, stock, lost, rules, broadcasts, schedules, forecast] = await Promise.all([
    maybe<RoomDto[]>(can('rooms'), '/rooms'),
    // Staff get the working set (scope=current: recent and live stays, what still owes, their guests); history
    // is paged by the pages themselves (src/api/paged.ts). A guest's own bookings are few: all of them.
    maybe<GuestDto[]>(staff && can('guests'), '/guests', CURRENT),
    maybe<GuestDto>(!staff, '/me/guest'),
    // Finance sees billing but not reservations: the folio list has the same bookings, without their notes.
    can('reservations') || !staff
      ? maybe<ReservationDto[]>(true, '/reservations', staff ? CURRENT : undefined)
      : maybe<ReservationDto[]>(can('billing'), '/billing/folios', CURRENT),
    maybe<ChargeDto[]>(staff && can('billing'), '/charges', CURRENT),
    maybe<PaymentDto[]>(staff && can('billing'), '/payments', CURRENT),
    maybe<StaffDto[]>(can('security'), '/staff'),
    maybe<Record<Role, Record<Module, Perm>>>(can('security'), '/permissions'),
    maybe<Page<AuditDto>>(can('security'), '/audit', { size: 300 }),
    maybe<ActivityDto[]>(staff && can('dashboard'), '/activity', { limit: 40 }),
    maybe<NoticeDto[]>(staff, '/notices'),
    maybe<TaskDto[]>(hk, '/housekeeping/tasks'),
    maybe<TeamMemberDto[]>(hk, '/housekeeping/team'),
    maybe<StockDto[]>(hk, '/stock'),
    maybe<LostDto[]>(hk, '/lost-found'),
    maybe<RuleDto[]>(messaging, '/automations'),
    maybe<BroadcastDto[]>(messaging, '/broadcasts'),
    maybe<ScheduleDto[]>(staff && can('reports'), '/report-schedules'),
    maybe<ForecastDto>(staff && can('forecasting'), '/forecast'),
  ]);

  const res = (reservations ?? []).map(toReservation);
  const guestList: Guest[] = (guests ?? (myGuest ? [myGuest] : [])).map(toGuest);
  // Name-only guests for bookings whose guest record this role can't read.
  const known = new Set(guestList.map((g) => g.id));
  for (const r of res) {
    if (!known.has(r.guestId)) {
      guestList.push(stubGuest(r.guestId, r.guestName ?? '—'));
      known.add(r.guestId);
    }
  }

  // Without the room list (guests), rooms known from our own bookings, so "room 202" still shows.
  const roomList = rooms
    ? rooms.map(toRoom)
    : [...new Map(res.filter((r) => r.roomId).map((r) => [r.roomId!, stubRoom(r)])).values()];

  return {
    rooms: roomList,
    guests: guestList,
    reservations: res,
    charges: (charges ?? []).map(toCharge),
    payments: (payments ?? []).map(toPayment),
    users: (users ?? []).map(toStaff),
    permissions: matrix ?? ownRow(session),
    audit: (audit?.items ?? []).map(toAudit),
    activity: (activity ?? []).map(toActivity),
    notices: (notices ?? []).map(toNotice),
    tasks: (tasks ?? []).map(toTask),
    team: (team ?? []).map(toTeamMember),
    stock: (stock ?? []).map(toStock),
    lost: (lost ?? []).map(toLost),
    rules: (rules ?? []).map(toRule),
    broadcasts: (broadcasts ?? []).map(toBroadcast),
    reportSchedules: (schedules ?? []).map(toSchedule),
    forecast: forecast ? toForecast(forecast) : null,
  };
}

/** Without the security module only our own row of the matrix is known; other roles see nothing. */
function ownRow(session: Session): Record<Role, Record<Module, Perm>> {
  const none = Object.fromEntries(MODULES.map((m) => [m.id, 'none'])) as Record<Module, Perm>;
  const out = Object.fromEntries(ROLES.map((r) => [r, { ...none }])) as Record<Role, Record<Module, Perm>>;
  out[session.role] = { ...none, ...session.permissions };
  return out;
}

/** Actions with a backend endpoint. The rest change the demo data in the browser only. */
const SENT = new Set<Action['type']>([
  'assign', 'status', 'room', 'create', 'charge', 'pay', 'guest', 'guest-add', 'user-add', 'user', 'perm', 'notice-read',
  'task-stage', 'task-assign', 'lost-add', 'lost', 'stock', 'rule', 'broadcast-cancel',
  'schedule-add', 'schedule-update', 'schedule-delete',
  'forecast-event-add', 'forecast-event-delete', 'price-decision', 'forecast-refresh',
]);
export const isSent = (a: Action) => SENT.has(a.type);

/** Sends one store action to the API; the caller reloads the store afterwards. */
export async function send(a: Action, data: StoreData): Promise<void> {
  switch (a.type) {
    case 'assign':
      return void (await api(`/reservations/${a.resId}/assign`, { method: 'POST', body: { roomId: a.roomId } }));
    case 'status':
      return void (await api(`/reservations/${a.resId}/status`, { method: 'POST', body: { status: a.status } }));
    case 'room':
      return void (await api(`/rooms/${a.roomId}/status`, { method: 'PATCH', body: { status: a.status, note: a.note } }));
    case 'create': {
      const g = a.guest;
      return void (await api('/reservations', {
        method: 'POST',
        body: {
          guestId: g ? undefined : a.res.guestId,
          guest: g ? { name: g.name, email: g.email || undefined, phone: g.phone || undefined, nationality: g.nationality || undefined } : undefined,
          roomType: a.res.roomType,
          roomId: a.res.roomId ?? undefined,
          checkIn: isoDay(a.res.checkIn),
          checkOut: isoDay(a.res.checkOut),
          adults: a.res.adults,
          channel: a.res.channel,
          addOns: a.res.addOns,
          note: a.res.note,
        },
      }));
    }
    case 'charge': {
      const c = a.charge;
      if (c.kind === 'discount') throw new ApiError(400, 'use-discount', 'Discounts go through the discount endpoint');
      return void (await api(`/reservations/${c.resId}/charges`, { method: 'POST', body: { kind: c.kind, en: c.en, fr: c.fr, amount: c.amount } }));
    }
    case 'pay': {
      const p = a.payment;
      if (p.amount < 0) {
        return void (await api(`/reservations/${p.resId}/refunds`, { method: 'POST', body: { method: p.method, amount: -p.amount, reason: p.payer } }));
      }
      return void (await api(`/reservations/${p.resId}/payments`, { method: 'POST', body: { method: p.method, amount: p.amount, kind: p.kind, payer: p.payer } }));
    }
    case 'guest': {
      const { blacklisted, ...rest } = a.patch;
      const before = data.guests.find((g) => g.id === a.id);
      if ('blacklisted' in a.patch) {
        if (blacklisted) await api(`/guests/${a.id}/blacklist`, { method: 'POST', body: { reason: blacklisted.reason } });
        else if (before?.blacklisted) await api(`/guests/${a.id}/blacklist`, { method: 'DELETE' });
      }
      const fields = pick(rest, ['name', 'email', 'phone', 'nationality', 'address', 'idType', 'idNumber', 'preferences', 'notes', 'vip', 'marketing']);
      if (Object.keys(fields).length) await api(`/guests/${a.id}`, { method: 'PATCH', body: fields });
      return;
    }
    case 'guest-add': {
      const g = a.guest;
      return void (await api('/guests', {
        method: 'POST',
        body: {
          name: g.name, email: g.email || undefined, phone: g.phone || undefined, nationality: g.nationality || undefined,
          address: g.address || undefined, idType: g.idType, idNumber: g.idNumber || undefined, preferences: g.preferences,
          notes: g.notes, vip: g.vip, marketing: g.marketing,
        },
      }));
    }
    case 'user-add': {
      const u = a.user;
      return void (await api('/staff', { method: 'POST', body: { name: u.name, email: u.email, role: u.role, shift: u.shift, mfa: u.mfa } }));
    }
    case 'user':
      return void (await api(`/staff/${a.id}`, { method: 'PATCH', body: pick(a.patch, ['role', 'status', 'shift', 'mfa']) }));
    case 'notice-read':
      return void (await api(a.id === 'all' ? '/notices/read-all' : `/notices/${a.id}/read`, { method: 'POST' }));
    case 'task-stage':
      return void (await api(`/housekeeping/tasks/${a.id}/stage`, { method: 'POST', body: { stage: a.stage } }));
    case 'task-assign':
      return void (await api(`/housekeeping/tasks/${a.id}/assign`, { method: 'POST', body: { assigneeId: a.assigneeId } }));
    case 'lost-add':
      return void (await api('/lost-found', { method: 'POST', body: { room: a.item.room, en: a.item.en, fr: a.item.fr !== a.item.en ? a.item.fr : undefined } }));
    case 'lost':
      return void (await api(`/lost-found/${a.id}`, { method: 'PATCH', body: { status: a.status } }));
    case 'stock':
      return void (await api(`/stock/${a.id}/movements`, { method: 'POST', body: { delta: a.delta, reason: a.delta > 0 ? 'restock' : 'use' } }));
    case 'rule':
      return void (await api(`/automations/${a.id}`, { method: 'PATCH', body: { on: a.on, channels: a.channels } }));
    case 'broadcast-cancel':
      return void (await api(`/broadcasts/${a.id}`, { method: 'DELETE' }));
    case 'schedule-add':
      return void (await api('/report-schedules', { method: 'POST', body: a.input }));
    case 'schedule-update':
      return void (await api(`/report-schedules/${a.id}`, { method: 'PATCH', body: a.patch }));
    case 'schedule-delete':
      return void (await api(`/report-schedules/${a.id}`, { method: 'DELETE' }));
    case 'forecast-event-add':
      return void (await api('/forecast/events', { method: 'POST', body: { name: a.name, start: isoDay(a.start), end: isoDay(a.end), points: a.points } }));
    case 'forecast-event-delete':
      return void (await api(`/forecast/events/${a.id}`, { method: 'DELETE' }));
    case 'price-decision':
      return void (await api('/forecast/recommendations', { method: 'POST', body: { date: isoDay(a.date), roomType: a.roomType, change: a.change, decision: a.decision } }));
    case 'forecast-refresh':
      return void (await api('/forecast/refresh', { method: 'POST' }));
    case 'perm':
      return void (await api(`/permissions/${a.role}/${a.module}`, { method: 'PUT', body: { perm: a.perm } }));
    default:
      return;
  }
}

function pick<T extends object>(o: T, keys: string[]): Partial<T> {
  return Object.fromEntries(Object.entries(o).filter(([k, v]) => keys.includes(k) && v !== undefined)) as Partial<T>;
}

/** Keeps audit entries written in the browser (actions with no backend yet) next to the server's. */
export function mergeAudit(local: AuditEntry[], server: AuditEntry[]): AuditEntry[] {
  return [...local, ...server].sort((x, y) => +y.at - +x.at);
}
