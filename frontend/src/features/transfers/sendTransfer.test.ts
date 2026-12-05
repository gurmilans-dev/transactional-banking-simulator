import { describe, expect, it, vi } from 'vitest';
import { ApiError, NetworkError, type ApiResponse } from '../../shared/api/client';
import type { CreateTransferRequest, Transfer } from '../../shared/api/types';
import { loadPending } from '../../shared/pending/pendingOperations';
import { memoryStorage } from '../../test/memoryStorage';
import { MAX_ATTEMPTS, sendTransfer, type SendContext } from './sendTransfer';

const KEY = '0193a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b';
const USER = 'user-1';
const request: CreateTransferRequest = {
  sourceAccountId: 'account-1',
  destinationAccountNumber: 'FB0000000000000000000000000',
  amount: { amount: '25.50', currency: 'EUR' },
};
const transfer = { id: 'transfer-1' } as Transfer;

type Answer = Transfer | Error;

/** A client that gives these answers in order, and records the key and body of each request. */
function clientAnswering(...answers: Answer[]) {
  const calls: { key: string | null; body: unknown }[] = [];
  const request = vi.fn((_path: string, init?: RequestInit) => {
    calls.push({ key: new Headers(init?.headers).get('Idempotency-Key'), body: JSON.parse(init?.body as string) as unknown });
    const answer = answers.shift();
    if (answer === undefined) throw new Error('unexpected request');
    return answer instanceof Error
      ? Promise.reject(answer)
      : Promise.resolve({ status: 201, body: answer, headers: new Headers() } as ApiResponse<Transfer>);
  });
  return { client: { request } as unknown as SendContext['client'], calls };
}

function context(client: SendContext['client'], storage = memoryStorage()) {
  const waits: number[] = [];
  const attempts: number[] = [];
  const ctx: SendContext = {
    client,
    storage,
    userId: USER,
    newKey: () => KEY,
    wait: (ms) => {
      waits.push(ms);
      return Promise.resolve();
    },
    onAttempt: (attempt) => attempts.push(attempt),
  };
  return { ctx, storage, waits, attempts };
}

const problem = (status: number, code?: string) => new ApiError(status, code, undefined, undefined);

describe('sendTransfer (API §8.4: the money moves at most once)', () => {
  it('executed at the first attempt: the record is removed', async () => {
    const { client, calls } = clientAnswering(transfer);
    const { ctx, storage } = context(client);

    expect(await sendTransfer(request, ctx)).toEqual({ kind: 'done', transfer });
    expect(calls).toEqual([{ key: KEY, body: request }]);
    expect(loadPending(storage, USER)).toEqual([]);
  });

  it('saves the record before the first attempt', async () => {
    const storage = memoryStorage();
    let savedBeforeSending = false;
    const client = {
      request: vi.fn(() => {
        savedBeforeSending = loadPending(storage, USER).some((record) => record.key === KEY);
        return Promise.resolve({ status: 201, body: transfer, headers: new Headers() });
      }),
    } as unknown as SendContext['client'];

    await sendTransfer(request, context(client, storage).ctx);

    expect(savedBeforeSending).toBe(true);
  });

  it('after no answer, sends again with the same key, after a growing pause', async () => {
    const { client, calls } = clientAnswering(new NetworkError(), problem(503, 'SERVICE_UNAVAILABLE'), transfer);
    const { ctx, storage, waits, attempts } = context(client);

    expect(await sendTransfer(request, ctx)).toEqual({ kind: 'done', transfer });
    expect(calls.map((call) => call.key)).toEqual([KEY, KEY, KEY]);
    expect(waits).toEqual([1000, 2000]);
    expect(attempts).toEqual([1, 2, 3]);
    expect(loadPending(storage, USER)).toEqual([]);
  });

  it('409, the same key still running, is waited out like a 503', async () => {
    const { client, calls } = clientAnswering(problem(409, 'IDEMPOTENCY_IN_PROGRESS'), transfer);

    expect(await sendTransfer(request, context(client).ctx)).toEqual({ kind: 'done', transfer });
    expect(calls).toHaveLength(2);
  });

  it('a final refusal ends the operation at once: no retry, record removed', async () => {
    const { client, calls } = clientAnswering(problem(422, 'INSUFFICIENT_FUNDS'));
    const { ctx, storage, waits } = context(client);

    expect(await sendTransfer(request, ctx)).toEqual({ kind: 'refused', message: 'Saldo insufficiente.' });
    expect(calls).toHaveLength(1);
    expect(waits).toEqual([]);
    expect(loadPending(storage, USER)).toEqual([]);
  });

  it(`without a final answer after ${MAX_ATTEMPTS} attempts: uncertain, and the record stays to be checked`, async () => {
    const { client, calls } = clientAnswering(new NetworkError(), new NetworkError(), new NetworkError());
    const { ctx, storage } = context(client);

    expect(await sendTransfer(request, ctx)).toEqual({ kind: 'uncertain', key: KEY });
    expect(calls).toHaveLength(MAX_ATTEMPTS);
    expect(loadPending(storage, USER).map((record) => record.key)).toEqual([KEY]);
  });

  it.each([
    ['500, an unexpected error', problem(500, 'INTERNAL_ERROR')],
    ['401, a session that could not be renewed', problem(401, 'UNAUTHENTICATED')],
    ['429, too many requests', problem(429, 'RATE_LIMITED')],
    ['an error that is not an answer of the API', new TypeError('bug')],
  ])('%s: not final, not retried: uncertain', async (_name, error) => {
    const { client, calls } = clientAnswering(error);
    const { ctx, storage } = context(client);

    expect(await sendTransfer(request, ctx)).toEqual({ kind: 'uncertain', key: KEY });
    expect(calls).toHaveLength(1);
    expect(loadPending(storage, USER).map((record) => record.key)).toEqual([KEY]);
  });
});
