import { useEffect, useState } from 'react';
import { Gift, LogOut, Sparkles, Wallet } from 'lucide-react';
import { useLanguage } from '@/context/LanguageContext';
import { cn, fmtDate } from '@/lib/utils';
import { api } from '@/api/client';

export type LoyaltyKind = 'welcome' | 'stay' | 'goodwill' | 'opening';

export interface LoyaltyEntry {
  id: string;
  points: number;
  kind: LoyaltyKind;
  ref: string | null;
  note: string | null;
  by: string | null;
  at: string;
}

export interface LoyaltyHistoryDto {
  balance: number;
  entries: LoyaltyEntry[];
}

const KIND: Record<LoyaltyKind, { en: string; fr: string; icon: typeof Gift }> = {
  welcome: { en: 'Welcome bonus', fr: 'Bonus de bienvenue', icon: Sparkles },
  stay: { en: 'Stay', fr: 'Séjour', icon: LogOut },
  goodwill: { en: 'Goodwill', fr: 'Geste commercial', icon: Gift },
  opening: { en: 'Earlier balance', fr: 'Solde antérieur', icon: Wallet },
};

/** A guest's points history (API mode): {@code path} is /guests/{id}/loyalty or /me/loyalty; refetched when {@code version} changes. */
export function useLoyalty(path: string | null, version: unknown) {
  const [data, setData] = useState<LoyaltyHistoryDto | null>(null);
  useEffect(() => {
    if (!path) return;
    let live = true;
    api<LoyaltyHistoryDto>(path).then((d) => live && setData(d)).catch(() => {});
    return () => {
      live = false;
    };
  }, [path, version]);
  return [data, setData] as const;
}

export function LoyaltyHistory({ entries, max = 8 }: { entries: LoyaltyEntry[]; max?: number }) {
  const { t, lang } = useLanguage();
  const [all, setAll] = useState(false);
  if (!entries.length) return <p className="text-[11px] text-muted">{t('No points yet.', 'Pas encore de points.')}</p>;
  const shown = all ? entries : entries.slice(0, max);
  return (
    <div>
      <ul className="divide-y text-xs">
        {shown.map((e) => {
          const k = KIND[e.kind];
          return (
            <li key={e.id} className="flex items-start gap-2 py-1.5">
              <k.icon className="mt-0.5 size-3.5 shrink-0 text-muted" />
              <div className="min-w-0 flex-1">
                <p className="text-foreground">
                  {t(k.en, k.fr)}
                  {e.ref && <span className="ml-1 font-mono text-[11px] text-muted">{e.ref}</span>}
                </p>
                <p className="truncate text-[11px] text-muted">
                  {fmtDate(new Date(e.at), lang)}
                  {e.note && e.kind !== 'opening' && ` · ${e.note}`}
                  {e.by && ` · ${e.by}`}
                </p>
              </div>
              <span className={cn('font-bold tabular', e.points > 0 ? 'text-ok' : 'text-bad')}>{e.points > 0 ? '+' : ''}{e.points}</span>
            </li>
          );
        })}
      </ul>
      {entries.length > max && (
        <button className="mt-1 text-[11px] font-semibold text-muted hover:text-foreground" onClick={() => setAll(!all)}>
          {all ? t('Show less', 'Voir moins') : t(`Show all ${entries.length}`, `Voir les ${entries.length}`)}
        </button>
      )}
    </div>
  );
}
