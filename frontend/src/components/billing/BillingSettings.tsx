import { useEffect, useState } from 'react';
import { Percent, Plus, ReceiptText } from 'lucide-react';
import { toast } from 'sonner';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Card, CardHeader } from '@/components/ui/card';
import { Field, Input } from '@/components/ui/form';
import { useLanguage } from '@/context/LanguageContext';
import { useSession } from '@/context/SessionContext';
import { cn, fmtDate } from '@/lib/utils';
import { api } from '@/api/client';
import { useApiError } from '@/api/errors';

interface TaxLineDto {
  code: 'VAT' | 'SERVICE';
  en: string;
  fr: string;
  rate: number;
  active: boolean;
  updatedBy: string | null;
  updatedAt: string | null;
}

export interface PromoDto {
  code: string;
  pct: number;
  en: string;
  fr: string;
  active: boolean;
}

function Switch({ on, label, onClick, disabled }: { on: boolean; label: string; onClick: () => void; disabled?: boolean }) {
  return (
    <button role="switch" aria-checked={on} aria-label={label} disabled={disabled} onClick={onClick} className={cn('h-5 w-9 shrink-0 rounded-full p-0.5 disabled:opacity-50', on ? 'bg-gold-500' : 'bg-line-strong')}>
      <span className={cn('block size-4 rounded-full bg-white transition-transform', on && 'translate-x-4')} />
    </button>
  );
}

/** Tax lines and promo codes on the API: finance, managers and admins change them; others read. */
export function BillingSettings({ onPromosChanged }: { onPromosChanged: () => void }) {
  const { t, lang } = useLanguage();
  const { session } = useSession();
  const fail = useApiError();
  const canEdit = session?.role === 'finance' || session?.role === 'manager' || session?.role === 'admin';
  const [lines, setLines] = useState<TaxLineDto[]>([]);
  const [draft, setDraft] = useState<Record<string, { pct: string; active: boolean }>>({});
  const [promos, setPromos] = useState<PromoDto[]>([]);
  const [add, setAdd] = useState({ code: '', pct: '', en: '', fr: '' });
  const [busy, setBusy] = useState(false);

  const loadTaxes = () =>
    api<TaxLineDto[]>('/tax-lines')
      .then((l) => {
        setLines(l);
        setDraft(Object.fromEntries(l.map((x) => [x.code, { pct: String(Math.round(x.rate * 10000) / 100), active: x.active }])));
      })
      .catch(fail);
  const loadPromos = () => api<PromoDto[]>('/promo-codes').then(setPromos).catch(fail);
  useEffect(() => {
    loadTaxes();
    loadPromos();
  }, []); // eslint-disable-line

  const changed = lines.filter((l) => draft[l.code] && (Math.abs(+draft[l.code].pct / 100 - l.rate) > 1e-9 || draft[l.code].active !== l.active));

  const saveTaxes = async () => {
    setBusy(true);
    try {
      for (const l of changed) await api(`/tax-lines/${l.code}`, { method: 'PUT', body: { rate: +draft[l.code].pct / 100, active: draft[l.code].active } });
      toast.success(t('Tax settings saved — they apply to bookings made from now on', 'Taxes enregistrées — elles s’appliquent aux réservations faites à partir de maintenant'));
      await loadTaxes();
    } catch (err) {
      fail(err);
    } finally {
      setBusy(false);
    }
  };

  const patchPromo = async (p: PromoDto, change: Partial<PromoDto>) => {
    try {
      await api(`/promo-codes/${p.code}`, { method: 'PATCH', body: { pct: p.pct, en: p.en, fr: p.fr, active: p.active, ...change } });
      await loadPromos();
      onPromosChanged();
    } catch (err) {
      fail(err);
    }
  };

  const addPromo = async () => {
    try {
      await api('/promo-codes', { method: 'POST', body: { code: add.code.trim(), pct: +add.pct, en: add.en.trim(), fr: add.fr.trim() || undefined } });
      toast.success(t(`Promo code ${add.code.toUpperCase()} added`, `Code promo ${add.code.toUpperCase()} ajouté`));
      setAdd({ code: '', pct: '', en: '', fr: '' });
      await loadPromos();
      onPromosChanged();
    } catch (err) {
      fail(err);
    }
  };

  return (
    <div className="grid gap-5 lg:grid-cols-2">
      <Card>
        <CardHeader icon={<Percent />} title={t('Tax configuration', 'Configuration des taxes')} subtitle={t('Changes apply to bookings made from now on; existing invoices keep their rates', 'S’applique aux réservations faites désormais ; les factures existantes gardent leurs taux')} />
        <div className="space-y-3 p-5">
          {lines.map((l) => {
            const d = draft[l.code] ?? { pct: '0', active: false };
            return (
              <div key={l.code} className="flex items-center gap-3 rounded-xl border p-3">
                <div className="flex-1">
                  <p className="text-sm font-semibold text-foreground">{t(l.en, l.fr)}</p>
                  <p className="text-[11px] text-muted">
                    {l.code === 'VAT' ? t('On rooms, extras and charges', 'Sur chambres, options et débits') : t('Same base as VAT, not taxed itself', 'Même base que la TVA, non taxés')}
                    {l.updatedBy && ` · ${l.updatedBy}, ${fmtDate(new Date(l.updatedAt!), lang)}`}
                  </p>
                </div>
                <Input type="number" step={0.5} min={0} max={30} value={d.pct} onChange={(e) => setDraft({ ...draft, [l.code]: { ...d, pct: e.target.value } })} className="h-9 w-20 text-right" disabled={!canEdit || !d.active} aria-label={t(`${l.en} rate`, `Taux ${l.fr}`)} />
                <span className="text-xs text-muted">%</span>
                <Switch on={d.active} label={l.en} disabled={!canEdit} onClick={() => setDraft({ ...draft, [l.code]: { ...d, active: !d.active } })} />
              </div>
            );
          })}
          {canEdit ? (
            <Button size="sm" disabled={busy || !changed.length} onClick={saveTaxes}>{t('Save', 'Enregistrer')}</Button>
          ) : (
            <p className="text-[11px] text-muted">{t('Finance, managers and admins change the tax lines.', 'La comptabilité, les responsables et les administrateurs modifient les taxes.')}</p>
          )}
        </div>
      </Card>
      <Card>
        <CardHeader icon={<ReceiptText />} title={t('Promotions', 'Promotions')} subtitle={t('Codes guests and staff can apply; turned-off codes can no longer be used', 'Codes applicables par les clients et le personnel ; un code désactivé ne s’applique plus')} />
        <div className="space-y-2 p-5">
          {promos.map((p) => (
            <div key={p.code} className={cn('flex items-center gap-3 rounded-xl border px-3 py-2.5 text-sm', !p.active && 'opacity-60')}>
              <span className="w-24 font-mono font-bold text-foreground">{p.code}</span>
              <span className="flex-1 truncate text-muted">{t(p.en, p.fr)}</span>
              {canEdit ? (
                <Input type="number" min={1} max={50} defaultValue={p.pct} onBlur={(e) => +e.target.value !== p.pct && patchPromo(p, { pct: +e.target.value })} className="h-8 w-16 text-right" aria-label={t(`${p.code} percentage`, `Pourcentage ${p.code}`)} />
              ) : (
                <Badge tone="ok">−{p.pct}%</Badge>
              )}
              {canEdit && <Switch on={p.active} label={p.code} onClick={() => patchPromo(p, { active: !p.active })} />}
            </div>
          ))}
          {!promos.length && <p className="text-xs text-muted">{t('No promo codes yet.', 'Aucun code promo.')}</p>}
          {canEdit && (
            <div className="mt-3 grid gap-2 rounded-xl border border-dashed p-3 sm:grid-cols-[110px_70px_1fr_1fr_auto] sm:items-end">
              <Field label={t('Code', 'Code')}><Input value={add.code} onChange={(e) => setAdd({ ...add, code: e.target.value.toUpperCase().replace(/[^A-Z0-9]/g, '') })} maxLength={20} /></Field>
              <Field label="%"><Input type="number" min={1} max={50} value={add.pct} onChange={(e) => setAdd({ ...add, pct: e.target.value })} /></Field>
              <Field label={t('Label (EN)', 'Libellé (EN)')}><Input value={add.en} onChange={(e) => setAdd({ ...add, en: e.target.value })} maxLength={60} /></Field>
              <Field label={t('Label (FR)', 'Libellé (FR)')}><Input value={add.fr} onChange={(e) => setAdd({ ...add, fr: e.target.value })} maxLength={60} placeholder={add.en} /></Field>
              <Button size="sm" disabled={add.code.length < 3 || !+add.pct || +add.pct > 50 || !add.en.trim()} onClick={addPromo}><Plus /> {t('Add', 'Ajouter')}</Button>
            </div>
          )}
        </div>
      </Card>
    </div>
  );
}
