import type { SpendingReport } from '../../shared/api/types';
import { categoryOf } from '../../shared/categories';
import { toMinor } from '../../shared/money/money';
import { Amount, cn } from '../../shared/ui';
import { shareLabel } from './format';

/**
 * Spending by category as a ranked list of bars: one series, so one colour, and every value written
 * next to its bar, so nothing depends on reading the length alone. The longest bar is the largest
 * category; lengths are proportional to it. A negative total (refunds larger than spending) has no bar.
 */
export function CategoryBars({ report, limit }: { report: SpendingReport; limit?: number }) {
  const rows = limit ? report.categories.slice(0, limit) : report.categories;
  const largest = Math.max(1, ...report.categories.map((row) => Number(toMinor(row.amount.amount))));
  return (
    <ul className="space-y-4" aria-label={`Spese per categoria, ${report.categories.length} categorie`}>
      {rows.map((row) => {
        const category = categoryOf(row.category);
        const Icon = category?.icon;
        const cents = Number(toMinor(row.amount.amount));
        const width = cents > 0 ? Math.max(2, (cents / largest) * 100) : 0;
        return (
          <li key={row.category} className="grid grid-cols-[2.25rem_minmax(0,1fr)_auto] items-center gap-x-3 gap-y-1.5">
            <span className="row-span-2 flex size-9 items-center justify-center rounded-full bg-accent-50 text-accent-600">
              {Icon && <Icon className="size-4" aria-hidden />}
            </span>
            <span className="truncate text-sm font-semibold text-ink-900">{category?.label ?? row.category}</span>
            <span className="text-right text-sm font-semibold text-ink-900">
              <Amount money={row.amount} />
            </span>
            <span className="flex items-center gap-3">
              <span className="h-2 flex-1 overflow-hidden rounded-full bg-mist" aria-hidden>
                <span className={cn('block h-full rounded-full bg-accent-500')} style={{ width: `${width}%` }} />
              </span>
            </span>
            <span className="text-right text-xs text-ink-500 tabular-nums">
              {shareLabel(row.share)} · {row.movementCount === 1 ? '1 pagamento' : `${row.movementCount} pagamenti`}
            </span>
          </li>
        );
      })}
    </ul>
  );
}
