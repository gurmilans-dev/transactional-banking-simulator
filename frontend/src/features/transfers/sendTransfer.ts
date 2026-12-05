import { ApiError, NetworkError, type ApiClient } from '../../shared/api/client';
import type { CreateTransferRequest, Transfer } from '../../shared/api/types';
import { isFinalStatus, removePending, savePending } from '../../shared/pending/pendingOperations';

export const MAX_ATTEMPTS = 3;

export type SendOutcome =
  /** The bank executed the transfer. */
  | { kind: 'done'; transfer: Transfer }
  /** The bank refused it for good: nothing moved. */
  | { kind: 'refused'; message: string }
  /** No final answer: the record stays, and the outcome must be checked with this key. */
  | { kind: 'uncertain'; key: string };

export interface SendContext {
  client: Pick<ApiClient, 'request'>;
  storage: Storage;
  userId: string;
  /** Called before each attempt, with its number from 1. */
  onAttempt?: (attempt: number) => void;
  newKey?: () => string;
  wait?: (ms: number) => Promise<void>;
}

/**
 * Sends a transfer so that the money moves at most once (API §8.4):
 * - one idempotency key for the operation, reused by every attempt;
 * - a minimal record of it saved before the first attempt, removed only on a final answer;
 * - another attempt, after a growing pause, only when no final answer came: no answer at all,
 *   409 (the same key still running) or 503. Never after a final status;
 * - without a final answer the outcome is uncertain: it is checked later, never assumed.
 */
export async function sendTransfer(request: CreateTransferRequest, context: SendContext): Promise<SendOutcome> {
  const { client, storage, userId } = context;
  const wait = context.wait ?? ((ms: number) => new Promise<void>((resolve) => setTimeout(resolve, ms)));
  const key = (context.newKey ?? (() => crypto.randomUUID()))();
  savePending(storage, userId, { key, operation: 'transfers.create', createdAt: Date.now() });

  for (let attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
    context.onAttempt?.(attempt);
    try {
      const response = await client.request<Transfer>('/api/v1/transfers', {
        method: 'POST',
        headers: { 'Idempotency-Key': key },
        body: JSON.stringify(request),
      });
      removePending(storage, userId, key);
      return { kind: 'done', transfer: response.body };
    } catch (error) {
      if (error instanceof ApiError && isFinalStatus(error.status)) {
        removePending(storage, userId, key);
        return { kind: 'refused', message: error.message };
      }
      const retryable = error instanceof NetworkError || (error instanceof ApiError && [409, 503].includes(error.status));
      if (!retryable || attempt === MAX_ATTEMPTS) break;
      await wait(1000 * attempt);
    }
  }
  return { kind: 'uncertain', key };
}
