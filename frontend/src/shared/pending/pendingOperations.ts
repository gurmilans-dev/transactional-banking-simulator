// Operations with an uncertain outcome (API §8.4). Before sending, the client stores only
// { key, operation, createdAt }: no amount, account, payee or description. The details, if the
// operation happened, come from the backend through the check.

export interface PendingRecord {
  key: string;
  operation: string;
  createdAt: number;
}

export type CheckResult =
  | { kind: 'completed' }
  | { kind: 'inProgress'; retryAfterMs: number }
  | { kind: 'notFound' }
  | { kind: 'unavailable' };

export type PendingState = 'executed' | 'processing' | 'checking' | 'notExecuted' | 'unavailable' | 'expired';

export interface Classification {
  state: PendingState;
  /** Remove the record now: the outcome is final. */
  remove: boolean;
  /** Check again after this many milliseconds; absent when no automatic check is due. */
  recheckAfterMs?: number;
}

export const SETTLING_WINDOW_MS = 60_000;
export const MAX_AGE_MS = 23 * 60 * 60 * 1000;
const UNAVAILABLE_RETRY_MS = 10_000;

/** The table of API §8.4, rule 5: from a check result and the age of the record to what to show. */
export function classify(record: PendingRecord, result: CheckResult, now: number): Classification {
  const age = now - record.createdAt;
  if (age >= MAX_AGE_MS) {
    // "Non più verificabile": removed only after the user has seen it.
    return { state: 'expired', remove: false };
  }
  switch (result.kind) {
    case 'completed':
      return { state: 'executed', remove: true };
    case 'inProgress':
      return { state: 'processing', remove: false, recheckAfterMs: result.retryAfterMs };
    case 'notFound':
      // A request still travelling could be executed shortly: "not found" is final only after 60 s.
      return age < SETTLING_WINDOW_MS
        ? { state: 'checking', remove: false, recheckAfterMs: SETTLING_WINDOW_MS - age }
        : { state: 'notExecuted', remove: true };
    case 'unavailable':
      return { state: 'unavailable', remove: false, recheckAfterMs: UNAVAILABLE_RETRY_MS };
  }
}

/** Rule 3: only a final answer removes the record; 401, 409 and 429 leave the outcome open. */
export function isFinalStatus(status: number): boolean {
  return (status >= 200 && status < 300) || (status >= 400 && status < 500 && ![401, 409, 429].includes(status));
}

const storageKey = (userId: string) => `bankingsim.pending.${userId}`;

export function loadPending(storage: Storage, userId: string): PendingRecord[] {
  try {
    const parsed = JSON.parse(storage.getItem(storageKey(userId)) ?? '[]') as PendingRecord[];
    return parsed.map(({ key, operation, createdAt }) => ({ key, operation, createdAt }));
  } catch {
    return [];
  }
}

export function savePending(storage: Storage, userId: string, record: PendingRecord): void {
  const records = loadPending(storage, userId).filter((existing) => existing.key !== record.key);
  // Exactly the three allowed fields, whatever the caller passed.
  records.push({ key: record.key, operation: record.operation, createdAt: record.createdAt });
  storage.setItem(storageKey(userId), JSON.stringify(records));
}

export function removePending(storage: Storage, userId: string, key: string): void {
  const records = loadPending(storage, userId).filter((record) => record.key !== key);
  storage.setItem(storageKey(userId), JSON.stringify(records));
}
