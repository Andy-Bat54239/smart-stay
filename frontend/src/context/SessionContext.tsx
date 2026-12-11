import { createContext, useContext, useEffect, useState, type ReactNode } from 'react';
import { api, onSessionLost } from '@/api/client';
import { apiMode } from '@/api/mode';
import type { MeDto, MyGrantDto } from '@/api/types';
import { PERMISSIONS_EVENT } from '@/api/live';
import type { Module, Perm } from '@/data/seed2';

export type Role = 'guest' | 'receptionist' | 'housekeeping' | 'finance' | 'manager' | 'admin';

export interface Session {
  role: Role;
  name: string;
  email: string;
  guestId?: string;
  /** API mode: the signed-in account and its row of the permission matrix. */
  id?: string;
  phone?: string;
  permissions?: Partial<Record<Module, Perm>>;
  /** API mode: extra access approved for this person (already counted in `permissions`). */
  grants?: MyGrantDto[];
}

/** The API's signed-in user as a session. */
export const fromMe = (me: MeDto): Session => ({
  role: me.role,
  name: me.name,
  email: me.email,
  guestId: me.guestId ?? undefined,
  id: me.id,
  phone: me.phone ?? undefined,
  permissions: me.permissions,
  grants: me.grants ?? [],
});

export const ROLE_PROFILES: Record<Role, Session> = {
  guest: { role: 'guest', name: 'Jean Amvam', email: 'client@lephilo.ga', guestId: 'G001' },
  receptionist: { role: 'receptionist', name: 'Marc Obono', email: 'marc@lephilo.ga' },
  housekeeping: { role: 'housekeeping', name: 'Amina Mba', email: 'amina@lephilo.ga' },
  finance: { role: 'finance', name: 'Pierre Mvé', email: 'pierre@lephilo.ga' },
  manager: { role: 'manager', name: 'Sophie Nzamba', email: 'sophie@lephilo.ga' },
  admin: { role: 'admin', name: 'Admin Le Philo', email: 'admin@lephilo.ga' },
};

export const ROLE_LABEL: Record<Role, { en: string; fr: string }> = {
  guest: { en: 'Guest', fr: 'Client' },
  receptionist: { en: 'Receptionist', fr: 'Réceptionniste' },
  housekeeping: { en: 'Housekeeping', fr: 'Housekeeping' },
  finance: { en: 'Finance', fr: 'Finance' },
  manager: { en: 'Manager', fr: 'Manager' },
  admin: { en: 'Administrator', fr: 'Administrateur' },
};

interface Ctx {
  session: Session | null;
  /** False while API mode is still asking the server who is signed in. */
  ready: boolean;
  /** Mock mode only: become one of the demo profiles. */
  signIn: (role: Role) => void;
  signInAs: (s: Session) => void;
  signOut: () => void;
}

const SessionContext = createContext<Ctx | null>(null);

function read(): Session | null {
  if (apiMode) return null;
  try {
    const r = localStorage.getItem('smartstay_role') as Role | null;
    return r && ROLE_PROFILES[r] ? ROLE_PROFILES[r] : null;
  } catch {
    return null;
  }
}

export function SessionProvider({ children }: { children: ReactNode }) {
  const [session, setSession] = useState<Session | null>(read);
  const [ready, setReady] = useState(!apiMode);

  useEffect(() => {
    if (!apiMode) return;
    onSessionLost(() => setSession(null));
    api<MeDto>('/auth/me')
      .then((me) => setSession(fromMe(me)))
      .catch(() => setSession(null))
      .finally(() => setReady(true));
    // a grant was approved, revoked or ended: ask again who we are and what we may open
    const refresh = () => api<MeDto>('/auth/me').then((me) => setSession(fromMe(me))).catch(() => {});
    window.addEventListener(PERMISSIONS_EVENT, refresh);
    return () => {
      onSessionLost(null);
      window.removeEventListener(PERMISSIONS_EVENT, refresh);
    };
  }, []);

  const signIn = (role: Role) => {
    if (apiMode) return; // real accounts only
    try {
      localStorage.setItem('smartstay_role', role);
    } catch {}
    setSession(ROLE_PROFILES[role]);
  };
  const signInAs = (s: Session) => {
    if (!apiMode) {
      try {
        localStorage.setItem('smartstay_role', s.role);
      } catch {}
    }
    setSession(s);
  };
  const signOut = () => {
    if (apiMode) {
      setSession(null);
      api('/auth/logout', { method: 'POST' }).catch(() => {});
      return;
    }
    try {
      localStorage.removeItem('smartstay_role');
    } catch {}
    setSession(null);
  };
  return <SessionContext.Provider value={{ session, ready, signIn, signInAs, signOut }}>{children}</SessionContext.Provider>;
}

export function useSession() {
  const ctx = useContext(SessionContext);
  if (!ctx) throw new Error('useSession must be used inside SessionProvider');
  return ctx;
}
