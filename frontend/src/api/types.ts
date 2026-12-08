// JSON shapes of the SmartStay API (backend records). Field names and enum values already match the
// frontend's own types in data/seed.ts and data/seed2.ts; dates arrive as ISO strings.
import type { Role } from '@/context/SessionContext';
import type { Channel, PayMethod, ResStatus, RoomStatus, RoomType } from '@/data/seed';
import type { AuditCat, Charge, Module, Payment, Perm, StaffUser } from '@/data/seed2';
import type { ActivityItem } from '@/data/store';

export interface MeDto {
  id: string;
  role: Role;
  name: string;
  email: string;
  phone: string | null;
  guestId: string | null;
  lang: 'en' | 'fr';
  permissions: Partial<Record<Module, Perm>>;
}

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
