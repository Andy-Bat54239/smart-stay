// API mode: the Security module's own data (access requests, personal grants, signed-in devices, alerts,
// settings and protection status). It isn't in the store: the page loads it and follows the `security` live topic.
import { useCallback, useEffect, useState } from 'react';
import { api } from './client';
import { CHANGE_EVENT } from './live';
import { useApiError } from './errors';
import type { Role } from '@/context/SessionContext';
import type { Module, Perm } from '@/data/seed2';

export interface AccessRequestDto {
  id: string;
  userId: string;
  name: string;
  role: Role;
  module: Module;
  level: 'view' | 'edit';
  /** What the person's role gives today. */
  roleLevel: Perm;
  reason: string;
  until: string | null;
  status: 'pending' | 'approved' | 'denied' | 'withdrawn';
  createdAt: string;
  decidedBy: string | null;
  decidedAt: string | null;
  note: string | null;
}

export interface AccessGrantDto {
  id: string;
  userId: string;
  name: string;
  role: Role;
  module: Module;
  level: 'view' | 'edit';
  until: string | null;
  grantedBy: string;
  createdAt: string;
}

export interface DeviceSessionDto {
  id: string;
  userId: string;
  name: string;
  role: string;
  device: string;
  ip: string | null;
  signedInAt: string;
  lastActive: string;
  current: boolean;
}

export interface SecurityAlertDto {
  id: string;
  kind: 'mfa-codes' | 'locked' | 'night-sign-in' | 'new-device' | 'guest-export' | 'id-reveals' | 'discounts' | 'refunds';
  userId: string | null;
  userName: string | null;
  en: string;
  fr: string;
  at: string;
  status: 'open' | 'expected';
  handledBy: string | null;
  handledAt: string | null;
  note: string | null;
}

export interface SecuritySettingsDto {
  sessionTimeoutMin: number;
  lockAfter: number;
  guestRetentionMonths: number;
  anonymiseGuests: boolean;
  chatRetentionMonths: number;
  newDeviceAlerts: boolean;
  updatedBy: string | null;
  updatedAt: string | null;
}

export interface SecurityStatusDto {
  passwords: string;
  bcryptCost: number;
  idNumbers: string;
  devKey: boolean;
  plainIdNumbers: number;
  cardData: string;
  httpsCookie: boolean;
  /** ok, stale, failed or none */
  backups: string;
  backupsRunning: boolean;
  lastBackupAt: string | null;
  staffWithoutMfa: number;
}

export interface BackupsDto {
  state: 'ok' | 'stale' | 'failed' | 'none';
  running: boolean;
  busy: boolean;
  requested: boolean;
  schedule: string | null;
  timezone: string | null;
  nextRun: string | null;
  keepDaily: number;
  keepWeekly: number;
  lastAttempt: { at: string; ok: boolean; error: string | null; manual: boolean } | null;
  lastSuccess: { file: string; at: string; bytes: number } | null;
  copy: { enabled: boolean; dir: string | null; ok: boolean | null; error: string | null };
  files: { name: string; at: string; bytes: number; kind: 'nightly' | 'manual' | 'before-restore'; weekly: boolean }[];
  heartbeat: string | null;
}

/** Reloads `load` now and whenever the server says security data changed. */
function useFollow<T>(load: () => Promise<T>, enabled: boolean) {
  const fail = useApiError();
  const [data, setData] = useState<T | null>(null);
  const reload = useCallback(() => {
    if (!enabled) return Promise.resolve();
    return load().then(setData).catch(fail);
  }, [enabled]); // eslint-disable-line
  useEffect(() => {
    void reload();
    const on = (e: Event) => {
      const topics = (e as CustomEvent<string[]>).detail;
      if (!topics.length || topics.includes('security')) void reload();
    };
    window.addEventListener(CHANGE_EVENT, on);
    return () => window.removeEventListener(CHANGE_EVENT, on);
  }, [reload]);
  return { data, reload };
}

/** Pending requests and active grants (admins). */
export const useAccessAdmin = (enabled: boolean) =>
  useFollow(
    () => Promise.all([api<AccessRequestDto[]>('/access-requests?status=pending'), api<AccessGrantDto[]>('/access-grants')]).then(([requests, grants]) => ({ requests, grants })),
    enabled,
  );

/** The signed-in person's own requests. */
export const useMyRequests = (enabled: boolean) => useFollow(() => api<AccessRequestDto[]>('/access-requests/mine'), enabled);

/** Devices, alerts, settings and status for the settings tab. */
export const useSecurityOverview = (enabled: boolean) =>
  useFollow(
    () =>
      Promise.all([
        api<DeviceSessionDto[]>('/security/sessions'),
        api<SecurityAlertDto[]>('/security/alerts'),
        api<{ settings: SecuritySettingsDto; anonymiseDue: number }>('/security/settings'),
        api<SecurityStatusDto>('/security/status'),
      ]).then(([sessions, alerts, s, status]) => ({ sessions, alerts, settings: s.settings, anonymiseDue: s.anonymiseDue, status })),
    enabled,
  );

/** Open alerts, for the page's counter. */
export const useOpenAlerts = (enabled: boolean) => useFollow(() => api<SecurityAlertDto[]>('/security/alerts?status=open'), enabled);

/** The database backups (Security → settings). */
export const useBackups = (enabled: boolean) => useFollow(() => api<BackupsDto>('/security/backups'), enabled);
