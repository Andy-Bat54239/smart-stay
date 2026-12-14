import { ChevronLeft, ChevronRight } from 'lucide-react';
import { Button } from '@/components/ui/button';
import { useLanguage } from '@/context/LanguageContext';
import type { Paged } from '@/api/paged';

/** "26–50 of 924" with previous/next, under a paged table. Shown whenever there is a row, so the position is always visible. */
export function Pager({ paged }: { paged: Pick<Paged<unknown>, 'total' | 'page' | 'size' | 'setPage' | 'loading'> }) {
  const { t } = useLanguage();
  const { total, page, size, setPage, loading } = paged;
  if (total === 0) return null;
  const pages = Math.max(1, Math.ceil(total / size));
  const first = page * size + 1;
  const last = Math.min(total, first + size - 1);
  return (
    <div className="flex items-center justify-between gap-3 border-t px-4 py-2.5 text-xs text-muted">
      <span className="tabular" aria-live="polite">
        {t(`${first}–${last} of ${total}`, `${first}–${last} sur ${total}`)}
      </span>
      <div className="flex items-center gap-1">
        <Button variant="outline" size="icon" className="size-8" disabled={page === 0 || loading} onClick={() => setPage(page - 1)} aria-label={t('Previous page', 'Page précédente')}>
          <ChevronLeft />
        </Button>
        <span className="px-2 tabular">{t(`Page ${page + 1} of ${pages}`, `Page ${page + 1} sur ${pages}`)}</span>
        <Button variant="outline" size="icon" className="size-8" disabled={page >= pages - 1 || loading} onClick={() => setPage(page + 1)} aria-label={t('Next page', 'Page suivante')}>
          <ChevronRight />
        </Button>
      </div>
    </div>
  );
}
