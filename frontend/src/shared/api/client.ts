import { messageFor } from './errors';

/** An HTTP error in the API format (RFC 9457, API §7). */
export class ApiError extends Error {
  constructor(
    readonly status: number,
    readonly code: string | undefined,
    readonly requestId: string | undefined,
    readonly retryAfterSeconds: number | undefined,
  ) {
    super(messageFor(code, status));
  }
}

/** The request never got an HTTP answer: network down, server unreachable, timeout. */
export class NetworkError extends Error {
  constructor() {
    super('Connessione non riuscita.');
  }
}

export interface ApiResponse<T> {
  status: number;
  body: T;
  headers: Headers;
}

type Fetch = (input: string, init?: RequestInit) => Promise<Response>;

/** The part of the Web Locks API the client uses: an exclusive lock held while the callback runs. */
export interface RenewalLocks {
  request<T>(name: string, callback: () => Promise<T>): Promise<T>;
}

export interface ApiClientOptions {
  /** The wait before retrying a renewal answered REFRESH_TOKEN_ROTATED (API §2.1, about 500 ms). */
  rotatedRetryDelayMs?: number;
  /** Web Locks shared by the tabs of this origin; null where the browser has none. */
  locks?: RenewalLocks | null;
}

const RENEWAL_LOCK = 'bankingsim-session-renewal';

type RenewalOutcome = 'renewed' | 'rotated' | 'failed';

function browserLocks(): RenewalLocks | null {
  const locks = globalThis.navigator?.locks;
  return locks ? { request: (name, callback) => locks.request(name, callback) } : null;
}

/**
 * The HTTP client (API §2.1). The access token lives only in memory; the refresh token is an
 * HttpOnly cookie the code never sees. On a 401 it renews the session once and retries; many 401s
 * arriving together share a single renewal.
 *
 * Between tabs (DI-18): renewals take a Web Lock, so the tabs of this origin renew one at a time.
 * Where that is not enough (no Web Locks, or a tab that lost the race anyway), the server answers
 * REFRESH_TOKEN_ROTATED without touching the cookie: the client waits and retries once, with the
 * cookie the winning tab has set.
 */
export class ApiClient {
  private accessToken: string | null = null;

  private renewal: Promise<boolean> | null = null;

  private readonly rotatedRetryDelayMs: number;

  private readonly locks: RenewalLocks | null;

  /**
   * Called when a request finds the session gone: the access token was refused and the renewal
   * failed too. The application signs the person out and says why, instead of leaving each screen
   * to show its own "session expired" error.
   */
  onSessionExpired: (() => void) | null = null;

  constructor(
    private readonly fetchFn: Fetch = (input, init) => fetch(input, init),
    private readonly timeoutMs = 10_000,
    options: ApiClientOptions = {},
  ) {
    this.rotatedRetryDelayMs = options.rotatedRetryDelayMs ?? 500;
    this.locks = options.locks === undefined ? browserLocks() : options.locks;
  }

  setAccessToken(token: string | null): void {
    this.accessToken = token;
  }

  hasAccessToken(): boolean {
    return this.accessToken !== null;
  }

  /** Renews the session with the cookie; concurrent callers share one request. */
  renew(): Promise<boolean> {
    this.renewal ??= this.withRenewalLock(() => this.doRenew()).finally(() => {
      this.renewal = null;
    });
    return this.renewal;
  }

  async request<T>(path: string, init: RequestInit = {}, retryOnUnauthorized = true): Promise<ApiResponse<T>> {
    const response = await this.send(path, init);
    if (response.status === 401 && retryOnUnauthorized && !path.startsWith('/api/v1/auth/')) {
      const hadSession = this.accessToken !== null;
      if (await this.renew()) {
        return this.request<T>(path, init, false);
      }
      // The token is cleared only when the server refused the renewal: a network failure keeps the
      // session, and the request simply fails.
      if (hadSession && this.accessToken === null) {
        this.onSessionExpired?.();
      }
    }
    if (!response.ok) {
      throw await toApiError(response);
    }
    const text = await response.text();
    return { status: response.status, headers: response.headers, body: (text ? JSON.parse(text) : undefined) as T };
  }

  private async withRenewalLock(work: () => Promise<boolean>): Promise<boolean> {
    if (!this.locks) {
      return work();
    }
    try {
      return await this.locks.request(RENEWAL_LOCK, work);
    } catch {
      return work(); // a lock manager that fails must not cost the session
    }
  }

  private async doRenew(): Promise<boolean> {
    const first = await this.refreshOnce();
    if (first !== 'rotated') {
      return first === 'renewed';
    }
    // Another tab renewed this session a moment ago, and its cookie is now the browser's: one retry.
    await new Promise((resolve) => setTimeout(resolve, this.rotatedRetryDelayMs));
    const second = await this.refreshOnce();
    if (second === 'rotated') {
      this.accessToken = null; // still rotated: this tab cannot recover the session
    }
    return second === 'renewed';
  }

  private async refreshOnce(): Promise<RenewalOutcome> {
    try {
      const response = await this.send('/api/v1/auth/refresh', { method: 'POST' });
      if (response.ok) {
        const body = (await response.json()) as { accessToken: string };
        this.accessToken = body.accessToken;
        return 'renewed';
      }
      if (response.status === 401 && (await problemCode(response)) === 'REFRESH_TOKEN_ROTATED') {
        return 'rotated';
      }
      this.accessToken = null;
      return 'failed';
    } catch {
      return 'failed';
    }
  }

  private async send(path: string, init: RequestInit): Promise<Response> {
    const headers = new Headers(init.headers);
    if (this.accessToken && !path.startsWith('/api/v1/auth/')) {
      headers.set('Authorization', `Bearer ${this.accessToken}`);
    }
    if (init.body && !headers.has('Content-Type')) {
      headers.set('Content-Type', 'application/json');
    }
    try {
      return await this.fetchFn(path, {
        ...init,
        headers,
        credentials: 'same-origin',
        signal: init.signal ?? AbortSignal.timeout(this.timeoutMs),
      });
    } catch {
      throw new NetworkError();
    }
  }
}

async function problemCode(response: Response): Promise<string | undefined> {
  try {
    return ((await response.json()) as { code?: string }).code;
  } catch {
    return undefined;
  }
}

async function toApiError(response: Response): Promise<ApiError> {
  let code: string | undefined;
  let requestId: string | undefined;
  try {
    const problem = (await response.json()) as { code?: string; requestId?: string };
    code = problem.code;
    requestId = problem.requestId;
  } catch {
    // not a problem+json body
  }
  const retryAfter = Number(response.headers.get('Retry-After'));
  return new ApiError(response.status, code, requestId ?? response.headers.get('X-Request-Id') ?? undefined,
    Number.isFinite(retryAfter) && retryAfter > 0 ? retryAfter : undefined);
}
