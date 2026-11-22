import { describe, expect, it } from 'vitest';
import {
  classify,
  isFinalStatus,
  loadPending,
  MAX_AGE_MS,
  removePending,
  savePending,
  SETTLING_WINDOW_MS,
  type PendingRecord,
} from './pendingOperations';

const createdAt = Date.parse('2026-11-16T10:00:00Z');
const record: PendingRecord = { key: 'k-0123456789abcdef', operation: 'transfers.create', createdAt };

describe('classify (API §8.4, rule 5)', () => {
  it('COMPLETED: executed, record removed', () => {
    expect(classify(record, { kind: 'completed' }, createdAt + 1_000)).toEqual({ state: 'executed', remove: true });
  });

  it('IN_PROGRESS: processing, check again after Retry-After, no new operation', () => {
    expect(classify(record, { kind: 'inProgress', retryAfterMs: 1_000 }, createdAt + 5_000)).toEqual({
      state: 'processing',
      remove: false,
      recheckAfterMs: 1_000,
    });
  });

  it('404 before 60 seconds: still checking, until the settling window ends', () => {
    expect(classify(record, { kind: 'notFound' }, createdAt + 59_999)).toEqual({
      state: 'checking',
      remove: false,
      recheckAfterMs: 1,
    });
  });

  it('404 from 60 seconds on: not executed, record removed, the user may order again', () => {
    expect(classify(record, { kind: 'notFound' }, createdAt + SETTLING_WINDOW_MS)).toEqual({
      state: 'notExecuted',
      remove: true,
    });
  });

  it('network error, 5xx, 429 or 401: check unavailable, try again later', () => {
    expect(classify(record, { kind: 'unavailable' }, createdAt + 1_000)).toMatchObject({
      state: 'unavailable',
      remove: false,
    });
  });

  it('older than 23 hours: no longer verifiable, removed only after the user has seen it', () => {
    expect(classify(record, { kind: 'completed' }, createdAt + MAX_AGE_MS)).toEqual({ state: 'expired', remove: false });
  });
});

describe('isFinalStatus (rule 3)', () => {
  it('2xx and 4xx other than 401, 409 and 429 are final', () => {
    expect([201, 400, 404, 422].map(isFinalStatus)).toEqual([true, true, true, true]);
    expect([401, 409, 429, 500, 503].map(isFinalStatus)).toEqual([false, false, false, false, false]);
  });
});

describe('the record in storage', () => {
  it('holds only key, operation and createdAt', () => {
    const storage = memoryStorage();
    const leaky = { ...record, amount: '30.00', destination: 'FB97000000000001' } as PendingRecord;

    savePending(storage, 'user-1', leaky);

    expect(JSON.parse(storage.getItem('flowbank.pending.user-1') ?? '[]')).toEqual([record]);
    removePending(storage, 'user-1', record.key);
    expect(loadPending(storage, 'user-1')).toEqual([]);
  });
});

function memoryStorage(): Storage {
  const values = new Map<string, string>();
  return {
    get length() {
      return values.size;
    },
    clear: () => values.clear(),
    getItem: (key) => values.get(key) ?? null,
    key: (index) => [...values.keys()][index] ?? null,
    removeItem: (key) => void values.delete(key),
    setItem: (key, value) => void values.set(key, value),
  };
}
