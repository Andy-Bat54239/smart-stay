// API JSON → the frontend's own types (data/seed.ts, data/seed2.ts). Mostly dates and nulls.
import type { Guest, Reservation, Room } from '@/data/seed';
import type { AuditEntry, AutoRule, Broadcast, Charge, HkTask, LostItem, Notice, Payment, ReportSchedule, StaffUser, StockItem, TeamMember } from '@/data/seed2';
import type { ActivityItem } from '@/data/store';
import type { Forecast, ForecastDay } from '@/data/forecast';
import type { ActivityDto, AuditDto, BroadcastDto, ChargeDto, ForecastDto, GuestDto, GuestRowDto, LostDto, NoticeDto, PaymentDto, ReservationDto, RoomDto, RuleDto, ScheduleDto, StaffDto, StockDto, TaskDto, TeamMemberDto } from './types';

/** "2026-12-08" → local midnight, like the demo data's dayOffset(). */
export function day(iso: string): Date {
  const [y, m, d] = iso.split('-').map(Number);
  return new Date(y, m - 1, d);
}

/** Date → "2026-12-08" in local time (for query parameters and request bodies). */
export function isoDay(d: Date): string {
  const p = (n: number) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`;
}

const opt = <T,>(v: T | null | undefined) => (v === null ? undefined : v);

export const toRoom = (r: RoomDto): Room => ({ ...r, view: opt(r.view), maintenanceNote: opt(r.maintenanceNote) });

export const toGuest = (g: GuestDto): Guest => ({
  id: g.id,
  name: g.name,
  email: g.email ?? '',
  phone: g.phone ?? '',
  nationality: g.nationality ?? '',
  loyalty: g.loyalty,
  stays: g.stays,
  vip: g.vip,
  preferences: g.preferences,
  address: opt(g.address),
  idType: opt(g.idType),
  idNumber: opt(g.idNumber),
  notes: opt(g.notes),
  blacklisted: g.blacklisted ? { reason: g.blacklisted.reason, at: new Date(g.blacklisted.at) } : undefined,
  marketing: g.marketing,
});

/** A guest and their stay figures (the Guests page). */
export interface GuestRow {
  guest: Guest;
  spent: number;
  nights: number;
  inHouse: boolean;
  next?: Date;
  last?: Date;
}

export const toGuestRow = (r: GuestRowDto): GuestRow => ({
  guest: toGuest(r.guest),
  spent: r.spent,
  nights: r.nights,
  inHouse: r.inHouse,
  next: r.next ? day(r.next) : undefined,
  last: r.last ? day(r.last) : undefined,
});

export const toReservation = (r: ReservationDto): Reservation => ({
  id: r.id,
  ref: r.ref,
  guestId: r.guestId,
  roomId: r.roomId,
  roomType: r.roomType,
  checkIn: day(r.checkIn),
  checkOut: day(r.checkOut),
  adults: r.adults,
  status: r.status,
  channel: r.channel,
  addOns: r.addOns,
  paid: r.paid,
  note: opt(r.note),
  nightlyRate: r.nightlyRate,
  total: r.total,
  balance: r.balance,
  guestName: r.guestName,
  roomNumber: opt(r.roomNumber),
  vatRate: r.vatRate,
  serviceRate: r.serviceRate,
});

export const toCharge = (c: ChargeDto): Charge => ({ id: c.id, resId: c.resId, at: new Date(c.at), en: c.en, fr: c.fr, amount: c.amount, kind: c.kind });

export const toPayment = (p: PaymentDto): Payment => ({
  id: p.id,
  resId: p.resId,
  at: new Date(p.at),
  method: p.method,
  amount: p.amount,
  ref: p.ref,
  kind: p.kind,
  payer: opt(p.payer),
  reservationRef: p.reservationRef,
  guestName: opt(p.guestName),
});

export const toStaff = (u: StaffDto): StaffUser => ({
  id: u.id,
  name: u.name,
  email: u.email,
  role: u.role,
  status: u.status,
  mfa: u.mfa,
  lastLogin: u.lastLogin ? new Date(u.lastLogin) : null,
  shift: opt(u.shift),
});

export const toAudit = (a: AuditDto): AuditEntry => ({ ...a, at: new Date(a.at), ip: opt(a.ip), risk: opt(a.risk) });

export const toActivity = (a: ActivityDto): ActivityItem => ({ ...a, at: new Date(a.at) });

export const toNotice = (n: NoticeDto): Notice => ({
  id: n.id,
  at: new Date(n.at),
  en: n.en,
  fr: n.fr,
  kind: n.kind,
  roles: n.roles,
  read: n.read,
  priority: n.priority ?? undefined,
});

export const toTask = (x: TaskDto): HkTask => ({
  id: x.id,
  roomId: x.roomId,
  stage: x.stage,
  assigneeId: opt(x.assigneeId),
  assignee: opt(x.assignee),
  priority: opt(x.priority),
  startedAt: x.startedAt ? new Date(x.startedAt) : undefined,
  cleanedAt: x.cleanedAt ? new Date(x.cleanedAt) : undefined,
});

export const toTeamMember = (m: TeamMemberDto): TeamMember => ({ id: m.id, name: m.name, shift: opt(m.shift) });

export const toStock = (x: StockDto): StockItem => ({ id: x.id, en: x.en, fr: x.fr, qty: x.qty, par: x.par, unit: x.unit, usePerDay: x.usePerDay });

export const toLost = (l: LostDto): LostItem => ({ ...l, found: new Date(l.found) });

/** A name-only guest for bookings whose guest record the role can't read (housekeeping, a guest's own view). */
export const stubGuest = (id: string, name: string): Guest => ({ id, name, email: '', phone: '', nationality: '', loyalty: 0, stays: 0, preferences: [] });

/**
 * A number-only room for a booking whose room this role can't read (a guest's own stay): enough for
 * pages that show "room 202", not for room status.
 */
export const stubRoom = (r: Reservation): Room => ({
  id: r.roomId!,
  number: r.roomNumber ?? '—',
  type: r.roomType,
  floor: Number(r.roomNumber?.[0]) || 0,
  price: r.nightlyRate ?? 0,
  capacity: r.adults,
  status: r.status === 'checked-in' ? 'occupied' : 'reserved',
  amenities: [],
});

export const toRule = (r: RuleDto): AutoRule => r;

export const toBroadcast = (b: BroadcastDto): Broadcast => ({
  ...b,
  at: new Date(b.at),
  scheduledAt: b.scheduledAt ? new Date(b.scheduledAt) : undefined,
});

export function toSchedule(d: ScheduleDto): ReportSchedule {
  return {
    id: d.id,
    name: d.name,
    report: d.report,
    frequency: d.frequency,
    time: d.time,
    format: d.format,
    active: d.active,
    recipients: d.recipients,
    nextRunAt: d.nextRunAt ? new Date(d.nextRunAt) : undefined,
    lastRunAt: d.lastRunAt ? new Date(d.lastRunAt) : undefined,
    lastSent: d.lastSent ?? undefined,
    lastFailed: d.lastFailed ?? undefined,
    createdBy: d.createdBy,
  };
}

export function toForecast(f: ForecastDto): Forecast {
  const at = (s: string | null) => (s ? new Date(s) : undefined);
  return {
    today: day(f.today),
    asOf: at(f.asOf),
    stale: f.stale,
    lastAttempt: at(f.lastAttempt),
    lastAttemptFailed: f.lastAttemptFailed,
    method: opt(f.method),
    historyDays: opt(f.historyDays),
    stays: opt(f.stays),
    mape: opt(f.mape),
    accuracy: opt(f.accuracy),
    weeks: f.weeks.map((w) => ({ start: day(w.start), end: day(w.end), mape: opt(w.mape) })),
    recent: f.recent.map((r) => ({ date: day(r.date), predicted: r.predicted, actual: r.actual })),
    factors: opt(f.factors),
    days: f.days.map((d): ForecastDay => ({ date: day(d.date), total: d.total, types: d.types, holiday: d.holiday ? { en: d.holiday.en, fr: d.holiday.fr } : undefined, eventPoints: d.eventPoints })),
    holidays: f.holidays.map((h) => ({ date: day(h.date), en: h.en, fr: h.fr })),
    events: f.events.map((e) => ({ id: e.id, name: e.name, start: day(e.start), end: day(e.end), points: e.points, createdBy: e.createdBy })),
    recommendations: f.recommendations.map((r) => ({
      date: day(r.date),
      roomType: r.roomType,
      occupancy: r.occupancy,
      change: r.change,
      price: r.price,
      suggested: r.suggested,
      decision: opt(r.decision),
      decidedBy: opt(r.decidedBy),
    })),
    risks: f.risks.map((r) => ({ date: day(r.date), roomTypes: r.roomTypes, overbooked: r.overbooked })),
    staffing: f.staffing.map((s) => ({ ...s, date: day(s.date) })),
    elasticity: f.elasticity,
    prices: f.prices,
  };
}
