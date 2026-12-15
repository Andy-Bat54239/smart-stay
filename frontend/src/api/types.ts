// JSON shapes of the SmartStay API (backend records). Field names and enum values already match the
// frontend's own types in data/seed.ts and data/seed2.ts; dates arrive as ISO strings.
import type { Role } from '@/context/SessionContext';
import type { Channel, PayMethod, ResStatus, RoomStatus, RoomType } from '@/data/seed';
import type { Audience, AuditCat, Broadcast, Charge, Module, Notice, Payment, Perm, StaffUser } from '@/data/seed2';
import type { ActivityItem } from '@/data/store';

export interface MeDto {
  id: string;
  role: Role;
  name: string;
  email: string;
  phone: string | null;
  guestId: string | null;
  lang: 'en' | 'fr';
  /** Effective access: the role's, raised by the person's active grants. */
  permissions: Partial<Record<Module, Perm>>;
  grants?: MyGrantDto[];
}

/** Extra access approved for the signed-in person, until the end of `until` (or until revoked). */
export type MyGrantDto = { module: Module; level: 'view' | 'edit'; until: string | null };

export type CodeSentDto = { challengeId: string; channel: 'sms' | 'email'; destination: string };
export type LoginDto = { status: 'signed-in'; user: MeDto } | { status: 'mfa'; challenge: CodeSentDto };

export interface RoomDto {
  id: string;
  number: string;
  type: RoomType;
  floor: number;
  price: number;
  capacity: number;
  status: RoomStatus;
  amenities: string[];
  view: { en: string; fr: string } | null;
  maintenanceNote: string | null;
}

export interface GuestDto {
  id: string;
  name: string;
  email: string | null;
  phone: string | null;
  nationality: string | null;
  loyalty: number;
  stays: number;
  vip: boolean;
  preferences: string[];
  address: string | null;
  idType: 'CNI' | 'Passport' | null;
  idNumber: string | null;
  notes: string | null;
  blacklisted: { reason: string; at: string } | null;
  marketing: boolean;
}

export interface ReservationDto {
  id: string;
  ref: string;
  guestId: string;
  guestName: string;
  roomId: string | null;
  roomNumber: string | null;
  roomType: RoomType;
  checkIn: string;
  checkOut: string;
  nights: number;
  adults: number;
  status: ResStatus;
  channel: Channel;
  addOns: string[];
  nightlyRate: number;
  total: number;
  paid: number;
  balance: number;
  note: string | null;
  createdAt: string;
  vatRate: number;
  serviceRate: number;
}

/** GET /billing/folios/{id}: one booking with its money, however old. */
export interface FolioRecordDto {
  reservation: ReservationDto;
  charges: ChargeDto[];
  payments: PaymentDto[];
}

export interface ChargeDto {
  id: string;
  resId: string;
  at: string;
  en: string;
  fr: string;
  amount: number;
  kind: Charge['kind'];
  promoCode: string | null;
}

export interface PaymentDto {
  id: string;
  resId: string;
  reservationRef: string;
  guestName: string;
  at: string;
  method: PayMethod;
  amount: number;
  ref: string;
  kind: Payment['kind'];
  payer: string | null;
  note: string | null;
  source: 'manual' | 'mobile-money';
}

export interface StaffDto {
  id: string;
  name: string;
  email: string;
  phone: string | null;
  role: StaffUser['role'];
  status: StaffUser['status'];
  mfa: boolean;
  lastLogin: string | null;
  shift: StaffUser['shift'] | null;
}

export interface AuditDto {
  id: string;
  at: string;
  actor: string;
  role: Role | 'system';
  cat: AuditCat;
  en: string;
  fr: string;
  ip: string | null;
  risk: 'low' | 'medium' | 'high' | null;
}

export type Page<T> = { items: T[]; total: number; page: number; size: number };

/** A guest with what their bookings add up to (GET /api/guests/page, /api/guests/{id}/row). */
export interface GuestRowDto {
  guest: GuestDto;
  spent: number;
  nights: number;
  inHouse: boolean;
  next: string | null;
  last: string | null;
}

/** GET /api/billing/reconciliation: payments between two hotel days. */
export interface ReconciliationDto {
  from: string;
  to: string;
  byMethod: { method: PayMethod; count: number; total: number }[];
  collected: number;
  refunds: number;
  deposits: number;
  net: number;
  outstanding: number;
  pendingMobileMoney: number;
}

/** GET /api/guests/summary */
export interface GuestSummaryDto {
  total: number;
  inHouse: number;
  repeat: number;
  loyalty: number;
}

export interface ActivityDto {
  id: string;
  at: string;
  en: string;
  fr: string;
  kind: ActivityItem['kind'];
}

export type IntentStatus = 'pending' | 'succeeded' | 'failed' | 'expired';

export interface IntentDto {
  id: string;
  resId: string;
  method: 'airtel' | 'moov';
  phoneHint: string;
  amount: number;
  kind: 'deposit' | 'payment';
  status: IntentStatus;
  failureReason: string | null;
  createdAt: string;
  expiresAt: string;
  settledAt: string | null;
}

export interface TypeAvailabilityDto {
  type: RoomType;
  available: number;
  price: number;
  capacity: number;
}

export interface NoticeDto {
  id: string;
  at: string;
  en: string;
  fr: string;
  kind: Notice['kind'];
  roles: Role[];
  read: boolean;
  priority: 'high' | null;
  link: string | null;
}

/** Live stream event `notice`: a new notice for this user; `mine` = this user caused it. */
export interface LiveNotice {
  notice: NoticeDto;
  mine: boolean;
}

/** Live stream event `change`: what to reload. */
export type LiveTopic = 'rooms' | 'reservations' | 'guests' | 'billing' | 'housekeeping' | 'stock' | 'lost' | 'messaging' | 'reports' | 'forecast' | 'assistant' | 'security';

export type ContactChannel = 'email' | 'sms' | 'whatsapp';
export type ContactPrefsDto = Record<'booking' | 'reminders' | 'promos', Record<ContactChannel, boolean>>;

export interface ChannelStatusDto {
  channel: ContactChannel;
  /** "log" = written to the server log: nothing leaves the server yet. */
  provider: string;
  live: boolean;
  sent30: number;
  failed30: number;
  lastError: string | null;
  lastErrorAt: string | null;
}

export interface MessagingStatusDto {
  channels: ChannelStatusDto[];
  liveConnections: number;
}

export interface MessageDto {
  id: string;
  at: string;
  channel: ContactChannel;
  recipient: string;
  template: string;
  lang: 'en' | 'fr';
  status: 'sent' | 'failed';
  provider: string;
  error: string | null;
  guestId: string | null;
  /** Kept in development only; never for sign-in codes. */
  body: string | null;
}

// ── Housekeeping ────────────────────────────────────────────────────────────

/** An open cleaning task (`GET /api/housekeeping/tasks`). */
export interface TaskDto {
  id: string;
  roomId: string;
  roomNumber: string;
  roomType: RoomType;
  roomStatus: RoomStatus;
  stage: 'todo' | 'in-progress' | 'inspection';
  assigneeId: string | null;
  assignee: string | null;
  priority: 'high' | 'medium' | null;
  createdAt: string;
  startedAt: string | null;
  cleanedAt: string | null;
}

export interface TeamMemberDto {
  id: string;
  name: string;
  shift: string | null;
}

/** Rooms inspected per cleaner per day (oldest first), average minutes from start to "cleaned". */
export interface PerformanceDto {
  days: string[];
  staff: { id: string; name: string; rooms: number[]; avgMin: number | null }[];
}

export interface StockDto {
  id: string;
  en: string;
  fr: string;
  qty: number;
  par: number;
  unit: string;
  usePerDay: number;
  daysLeft: number | null;
}

export interface LostDto {
  id: string;
  found: string;
  room: string;
  en: string;
  fr: string;
  by: string;
  status: 'stored' | 'claimed' | 'disposed';
}

/** GET /api/automations */
export interface RuleDto {
  id: string;
  en: string;
  fr: string;
  when: { en: string; fr: string };
  channels: ContactChannel[];
  on: boolean;
  sent30: number;
}

/** GET /api/broadcasts, POST /api/broadcasts */
export interface BroadcastDto {
  id: string;
  at: string;
  title: string;
  body: string;
  kind: Broadcast['kind'];
  audience: Audience;
  channels: ContactChannel[];
  status: Broadcast['status'];
  scheduledAt: string | null;
  sentAt: string | null;
  sent: number;
  delivered: number;
  failed: number;
  by: string;
}

// ── Reports (backend reports/) ───────────────────────────────────────────────

/** Amounts in FCFA before tax; occupancy in percent. */
export interface KpisDto {
  from: string;
  to: string;
  days: number;
  rooms: number;
  nightsSold: number;
  bookings: number;
  occupancy: number;
  roomRevenue: number;
  servicesRevenue: number;
  revenue: number;
  adr: number;
  revpar: number;
  goppar: number;
}

export interface KpiReportDto {
  current: KpisDto;
  previous: KpisDto;
  /** Operating costs as a share of revenue, for GOPPAR (config, to confirm). */
  costRatio: number;
}

export interface RevenuePointDto {
  start: string;
  rooms: number;
  services: number;
}

/** `share` in percent of bookings; `commission` a fraction (channels only). */
export interface ShareDto {
  key: string;
  bookings: number;
  share: number;
  revenue: number;
  commission: number | null;
}

export interface MixDto {
  channels: ShareDto[];
  nationalities: ShareDto[];
  lengthOfStay: ShareDto[];
  averageNights: number;
  bookings: number;
}

export interface BreakdownRowDto {
  key: string;
  revenue: number;
  nights: number;
  bookings: number;
  adr: number;
}

export interface ScheduleDto {
  id: string;
  name: string;
  report: 'performance' | 'revenue' | 'arrivals' | 'forecast';
  frequency: 'daily' | 'weekly' | 'monthly';
  time: string;
  format: 'pdf' | 'xlsx';
  active: boolean;
  recipients: { id: string; name: string; email: string; eligible: boolean }[];
  nextRunAt: string | null;
  lastRunAt: string | null;
  lastSent: number | null;
  lastFailed: number | null;
  createdBy: string;
}

export interface RecipientDto {
  id: string;
  name: string;
  email: string;
}

// ── Forecast (/api/forecast) ─────────────────────────────────────────────

export interface ForecastCellDto {
  expected: number;
  occupancy: number;
  low: number;
  high: number;
  onBooks: number;
  capacity: number;
}

export interface ForecastDto {
  today: string;
  asOf: string | null;
  stale: boolean;
  lastAttempt: string | null;
  lastAttemptFailed: boolean;
  method: string | null;
  historyDays: number | null;
  stays: number | null;
  mape: number | null;
  accuracy: number | null;
  weeks: { start: string; end: string; mape: number | null }[];
  recent: { date: string; predicted: number; actual: number }[];
  factors: { weekday: number[]; month: number[]; holidayPoints: number } | null;
  days: { date: string; total: ForecastCellDto; types: Partial<Record<RoomType, ForecastCellDto>>; holiday: { date: string; en: string; fr: string } | null; eventPoints: number }[];
  holidays: { date: string; en: string; fr: string }[];
  events: { id: string; name: string; start: string; end: string; points: number; createdAt: string; createdBy: string }[];
  recommendations: {
    date: string;
    roomType: RoomType;
    occupancy: number;
    change: number;
    price: number;
    suggested: number;
    decision: 'accepted' | 'dismissed' | null;
    decidedChange: number | null;
    decidedBy: string | null;
    decidedAt: string | null;
  }[];
  risks: { date: string; roomTypes: RoomType[]; overbooked: boolean }[];
  staffing: { date: string; rooms: number; housekeepers: number; frontDesk: number; kitchen: number }[];
  elasticity: number;
  prices: Partial<Record<RoomType, number>>;
}
