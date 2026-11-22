import { useQuery } from '@tanstack/react-query';
import type { CashflowReport, SpendingReport } from '../../shared/api/types';
import { romeMonthKey } from '../../shared/time/rome';
import { useAuth } from '../auth/AuthContext';

// The reports of API §11.7. They read a projection updated by events: a movement just posted shows
// up within a few seconds, so the queries refresh on focus and every half minute while open.

const FRESHNESS = { refetchOnWindowFocus: true, refetchInterval: 30_000 } as const;

export function currentMonth(): string {
  return romeMonthKey(new Date());
}

/** "2026-11" → "2026-10": the previous calendar month. */
export function shiftMonth(month: string, by: number): string {
  const [year = 0, number = 1] = month.split('-').map(Number);
  const index = year * 12 + (number - 1) + by;
  return `${Math.floor(index / 12)}-${String((index % 12) + 1).padStart(2, '0')}`;
}

/**
 * The payments of the month: the outgoing movements the report counted. Today they are all payments,
 * because no reversal exists yet; when reversals arrive (M7) the report counts them as negative rows
 * of the same category (DI-28), and this figure must then leave them out.
 */
export function paymentCount(report: SpendingReport): number {
  return report.categories.reduce((sum, row) => sum + row.movementCount, 0);
}

export type EmptyMonth = 'NO_MOVEMENTS' | 'ONLY_INCOME' | 'NO_SPENDING';

/**
 * Why a month has no spending, when it has none: no movement at all, or only money in. The cash flow
 * of the last months tells which; for a month outside it nothing more than "no spending" is known.
 * `null` when the month does have spending.
 */
export function emptyMonthKind(report: SpendingReport, cashflow: CashflowReport | undefined): EmptyMonth | null {
  if (report.categories.length > 0) return null;
  const flows = cashflow?.months.find((row) => row.month === report.month);
  if (!flows) return 'NO_SPENDING';
  const none = (amount: string) => Number(amount) === 0;
  return none(flows.inflow.amount) && none(flows.outflow.amount) ? 'NO_MOVEMENTS' : 'ONLY_INCOME';
}

export function useSpending(month: string) {
  const { client } = useAuth();
  return useQuery({
    queryKey: ['analytics', 'spending', month],
    queryFn: async () => (await client.request<SpendingReport>(`/api/v1/analytics/spending?month=${month}`)).body,
    ...FRESHNESS,
  });
}

export function useCashflow(months: number) {
  const { client } = useAuth();
  return useQuery({
    queryKey: ['analytics', 'cashflow', months],
    queryFn: async () => (await client.request<CashflowReport>(`/api/v1/analytics/cashflow?months=${months}`)).body,
    ...FRESHNESS,
  });
}
