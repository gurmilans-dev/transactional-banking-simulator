import { useInfiniteQuery, useQuery } from '@tanstack/react-query';
import type { Account, Movement, Page } from '../../shared/api/types';
import { useAuth } from '../auth/AuthContext';

// Every read of accounts and movements. The query keys start with 'accounts', so one invalidation
// after a transfer refreshes balances, statements and the dashboard together. Monthly totals come
// from the analytics reports (features/analytics), never summed here from pages of statements.

export function useAccounts() {
  const { client } = useAuth();
  return useQuery({
    queryKey: ['accounts'],
    queryFn: async () => (await client.request<{ items: Account[] }>('/api/v1/accounts')).body.items,
  });
}

export interface MovementFilters {
  direction?: 'DEBIT' | 'CREDIT';
  from?: string;
  to?: string;
}

function movementsPath(accountId: string, limit: number, cursor: string | null, filters: MovementFilters = {}): string {
  const query = new URLSearchParams({ limit: String(limit) });
  if (cursor) query.set('cursor', cursor);
  if (filters.direction) query.set('direction', filters.direction);
  if (filters.from) query.set('from', filters.from);
  if (filters.to) query.set('to', filters.to);
  return `/api/v1/accounts/${accountId}/movements?${query}`;
}

/** The statement of an account, newest first, by cursor (API §5): "load more" asks for what follows. */
export function useMovements(accountId: string | undefined, filters: MovementFilters) {
  const { client } = useAuth();
  return useInfiniteQuery({
    queryKey: ['accounts', accountId, 'movements', filters],
    enabled: Boolean(accountId),
    initialPageParam: null as string | null,
    queryFn: async ({ pageParam }) =>
      (await client.request<Page<Movement>>(movementsPath(accountId!, 20, pageParam, filters))).body,
    getNextPageParam: (last) => last.nextCursor,
  });
}

export interface AccountMovement extends Movement {
  account: Account;
}

/** The latest movements across all the accounts: the first page of each, merged by time. */
export function useRecentMovements(accounts: Account[] | undefined, count: number) {
  const { client } = useAuth();
  const ids = (accounts ?? []).map((account) => account.id);
  return useQuery({
    queryKey: ['accounts', 'recent', ids, count],
    enabled: accounts !== undefined,
    queryFn: async (): Promise<AccountMovement[]> => {
      const pages = await Promise.all(
        (accounts ?? []).map(async (account) => {
          const page = (await client.request<Page<Movement>>(movementsPath(account.id, count, null))).body;
          return page.items.map((movement) => ({ ...movement, account }));
        }),
      );
      return pages
        .flat()
        .sort((a, b) => b.postedAt.localeCompare(a.postedAt))
        .slice(0, count);
    },
  });
}
