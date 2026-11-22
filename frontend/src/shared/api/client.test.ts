import { describe, expect, it, vi } from 'vitest';
import { ApiClient, ApiError, type RenewalLocks } from './client';

function json(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });
}

describe('ApiClient', () => {
  it('renews the session only once for many simultaneous 401s, then retries each request', async () => {
    let renewals = 0;
    const fetchFn = vi.fn(async (path: string, init?: RequestInit) => {
      if (path === '/api/v1/auth/refresh') {
        renewals++;
        await new Promise((resolve) => setTimeout(resolve, 20));
        return json(200, { accessToken: 'fresh' });
      }
      const authorization = new Headers(init?.headers).get('Authorization');
      return authorization === 'Bearer fresh' ? json(200, { ok: true }) : json(401, { code: 'UNAUTHENTICATED' });
    });
    const client = new ApiClient(fetchFn);
    client.setAccessToken('expired');

    const results = await Promise.all([1, 2, 3, 4, 5].map(() => client.request<{ ok: boolean }>('/api/v1/accounts')));

    expect(renewals).toBe(1);
    expect(results.every((result) => result.body.ok)).toBe(true);
  });

  it('turns a problem+json body into an ApiError with the code and an Italian message', async () => {
    const client = new ApiClient(async () => json(422, { code: 'INSUFFICIENT_FUNDS', requestId: 'req-1' }));

    const error = await client.request('/api/v1/transfers', { method: 'POST' }).catch((e: unknown) => e);

    expect(error).toBeInstanceOf(ApiError);
    expect(error).toMatchObject({ status: 422, code: 'INSUFFICIENT_FUNDS', requestId: 'req-1' });
    expect((error as ApiError).message).toBe('Saldo insufficiente.');
  });

  it('gives up when the renewal fails, without looping', async () => {
    const fetchFn = vi.fn(async () => json(401, { code: 'REFRESH_TOKEN_INVALID' }));
    const client = new ApiClient(fetchFn, 10_000, { locks: null });

    await expect(client.request('/api/v1/accounts')).rejects.toMatchObject({ status: 401 });
    expect(fetchFn).toHaveBeenCalledTimes(2); // the request, then one renewal
  });

  it('retries the renewal once after REFRESH_TOKEN_ROTATED: another tab has just renewed', async () => {
    let renewals = 0;
    const fetchFn = vi.fn(async (path: string, init?: RequestInit) => {
      if (path === '/api/v1/auth/refresh') {
        renewals++;
        return renewals === 1 ? json(401, { code: 'REFRESH_TOKEN_ROTATED' }) : json(200, { accessToken: 'fresh' });
      }
      const authorization = new Headers(init?.headers).get('Authorization');
      return authorization === 'Bearer fresh' ? json(200, { ok: true }) : json(401, { code: 'UNAUTHENTICATED' });
    });
    const client = new ApiClient(fetchFn, 10_000, { rotatedRetryDelayMs: 1, locks: null });

    const result = await client.request<{ ok: boolean }>('/api/v1/accounts');

    expect(renewals).toBe(2);
    expect(result.body.ok).toBe(true);
  });

  it('a second REFRESH_TOKEN_ROTATED ends the session instead of looping', async () => {
    const fetchFn = vi.fn(async () => json(401, { code: 'REFRESH_TOKEN_ROTATED' }));
    const client = new ApiClient(fetchFn, 10_000, { rotatedRetryDelayMs: 1, locks: null });

    expect(await client.renew()).toBe(false);
    expect(fetchFn).toHaveBeenCalledTimes(2);
  });

  it('tells the application when the server refuses to renew the session', async () => {
    const fetchFn = vi.fn(async () => json(401, { code: 'REFRESH_TOKEN_INVALID' }));
    const client = new ApiClient(fetchFn, 10_000, { locks: null });
    const expired = vi.fn();
    client.onSessionExpired = expired;
    client.setAccessToken('expired');

    await expect(client.request('/api/v1/accounts')).rejects.toMatchObject({ status: 401 });

    expect(expired).toHaveBeenCalledTimes(1);
    expect(client.hasAccessToken()).toBe(false);
  });

  it('keeps the session when the renewal fails for the network, not for the server', async () => {
    const fetchFn = vi.fn(async (path: string) => {
      if (path === '/api/v1/auth/refresh') throw new TypeError('network down');
      return json(401, { code: 'UNAUTHENTICATED' });
    });
    const client = new ApiClient(fetchFn, 10_000, { locks: null });
    const expired = vi.fn();
    client.onSessionExpired = expired;
    client.setAccessToken('expired');

    await expect(client.request('/api/v1/accounts')).rejects.toMatchObject({ status: 401 });

    expect(expired).not.toHaveBeenCalled();
    expect(client.hasAccessToken()).toBe(true);
  });

  it('does not report an expired session to someone who was never signed in', async () => {
    const fetchFn = vi.fn(async () => json(401, { code: 'REFRESH_TOKEN_INVALID' }));
    const client = new ApiClient(fetchFn, 10_000, { locks: null });
    const expired = vi.fn();
    client.onSessionExpired = expired;

    await expect(client.request('/api/v1/me')).rejects.toMatchObject({ status: 401 });

    expect(expired).not.toHaveBeenCalled();
  });

  it('renews one tab at a time through the shared lock', async () => {
    // Two clients stand for two tabs; the fake lock manager is what navigator.locks is to them.
    let tail: Promise<unknown> = Promise.resolve();
    const locks: RenewalLocks = {
      request<T>(_name: string, callback: () => Promise<T>): Promise<T> {
        const run = tail.then(callback);
        tail = run.catch(() => undefined);
        return run;
      },
    };
    let inFlight = 0;
    let maxInFlight = 0;
    const fetchFn = vi.fn(async () => {
      inFlight++;
      maxInFlight = Math.max(maxInFlight, inFlight);
      await new Promise((resolve) => setTimeout(resolve, 10));
      inFlight--;
      return json(200, { accessToken: 'fresh' });
    });
    const tabs = [new ApiClient(fetchFn, 10_000, { locks }), new ApiClient(fetchFn, 10_000, { locks })];

    const renewed = await Promise.all(tabs.map((tab) => tab.renew()));

    expect(renewed).toEqual([true, true]);
    expect(fetchFn).toHaveBeenCalledTimes(2);
    expect(maxInFlight).toBe(1);
  });
});
