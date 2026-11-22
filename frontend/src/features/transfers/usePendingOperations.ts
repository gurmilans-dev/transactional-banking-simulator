import { useCallback, useEffect, useRef, useState } from 'react';
import { ApiError } from '../../shared/api/client';
import type { OperationCheck, Transfer } from '../../shared/api/types';
import {
  classify,
  loadPending,
  removePending,
  type CheckResult,
  type PendingRecord,
  type PendingState,
} from '../../shared/pending/pendingOperations';
import { useAuth } from '../auth/AuthContext';

export interface PendingView {
  record: PendingRecord;
  state: PendingState | 'unchecked';
  /** The saved response of an executed transfer (API §8.3): what was sent, read back from the bank. */
  transfer?: Transfer;
}

/**
 * The operations whose outcome is uncertain (API §8.4): checked through the backend, never repeated
 * automatically. A check that is not final schedules the next one.
 */
export function usePendingOperations() {
  const { client, user } = useAuth();
  const [views, setViews] = useState<PendingView[]>([]);
  const timers = useRef(new Map<string, ReturnType<typeof setTimeout>>());

  const check = useCallback(
    async (record: PendingRecord) => {
      if (!user) return;
      let result: CheckResult;
      let transfer: Transfer | undefined;
      try {
        const response = await client.request<OperationCheck>(`/api/v1/idempotency-keys/${record.key}`);
        const retryAfter = Number(response.headers.get('Retry-After') ?? '1');
        result = response.body.status === 'COMPLETED' ? { kind: 'completed' } : { kind: 'inProgress', retryAfterMs: retryAfter * 1000 };
        if (response.body.status === 'COMPLETED' && response.body.operation === 'transfers.create' && response.body.response?.status === 201) {
          transfer = response.body.response.body as Transfer;
        }
      } catch (error) {
        result =
          error instanceof ApiError && error.status === 404 && error.code === 'IDEMPOTENCY_KEY_NOT_FOUND'
            ? { kind: 'notFound' }
            : { kind: 'unavailable' };
      }
      const outcome = classify(record, result, Date.now());
      if (outcome.remove) {
        removePending(localStorage, user.id, record.key);
      }
      setViews((current) => [
        ...current.filter((view) => view.record.key !== record.key),
        { record, state: outcome.state, ...(transfer ? { transfer } : {}) },
      ]);
      if (outcome.recheckAfterMs !== undefined) {
        clearTimeout(timers.current.get(record.key));
        timers.current.set(record.key, setTimeout(() => void check(record), outcome.recheckAfterMs));
      }
    },
    [client, user],
  );

  const refresh = useCallback(() => {
    if (!user) return;
    const records = loadPending(localStorage, user.id);
    setViews((current) => [
      ...current.filter((view) => !records.some((record) => record.key === view.record.key) && view.state !== 'unchecked'),
      ...records.map((record) => ({ record, state: 'unchecked' as const })),
    ]);
    records.forEach((record) => void check(record));
  }, [check, user]);

  useEffect(() => {
    refresh();
    const current = timers.current;
    return () => current.forEach((timer) => clearTimeout(timer));
  }, [refresh]);

  const dismiss = useCallback(
    (key: string) => {
      if (user) removePending(localStorage, user.id, key);
      setViews((current) => current.filter((view) => view.record.key !== key));
    },
    [user],
  );

  const unresolved = views.filter((view) => !['executed', 'notExecuted'].includes(view.state));
  return { views, unresolved, refresh, dismiss };
}
