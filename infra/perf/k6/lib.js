// Shared by the k6 scenarios of M10: sessions of the load-test users, a transfer, and what a response
// means for the test. Every scenario runs against the perf backend only (infra/perf/run-perf-backend.sh).
import http from 'k6/http';
import { fail } from 'k6';
import { Counter, Rate } from 'k6/metrics';

export const BASE = __ENV.BANKINGSIM_PERF_URL || 'http://127.0.0.1:8083';
// The password of the synthetic users created by the perf seed (PerfSeed), never a real one.
const PASSWORD = __ENV.BANKINGSIM_PERF_PASSWORD || 'perf-password-only';
// The tag of this run, written in the description of every transfer: the invariants count per run.
export const RUN = __ENV.BANKINGSIM_PERF_RUN || 'manual';

if (!/^http:\/\/(127\.0\.0\.1|localhost):\d+$/.test(BASE)) {
  // The load tests write thousands of transfers: only ever against a backend on this machine.
  throw new Error(`BANKINGSIM_PERF_URL must be a local address, not ${BASE}`);
}

/** Every response, by meaning (tag "outcome"): success, a correct refusal, a protective refusal, a defect. */
export const outcomes = new Counter('bankingsim_outcomes');
/** Share of responses the scenario does not expect: above 1% the run stops (thresholds). */
export const unexpected = new Rate('bankingsim_unexpected');

export const user = (n) => `perf-${String(n).padStart(3, '0')}@bankingsim.test`;
export const hotUser = (n) => `perf-hot-${n}@bankingsim.test`;
export const range = (from, to) => Array.from({ length: to - from + 1 }, (_, i) => from + i);

const JSON_TYPE = { 'Content-Type': 'application/json' };

/**
 * Signs in and reads the user's account. setup() calls it one user at a time: the server computes at
 * most 4 password hashes at once (ADR-0008) and answers 503 beyond, by design. Only correct passwords:
 * the lockout counts failed sign-ins only, so it can never be triggered.
 */
export function session(email) {
  const login = http.post(`${BASE}/api/v1/auth/login`, JSON.stringify({ email, password: PASSWORD }), {
    headers: JSON_TYPE,
    tags: { name: 'setup' },
  });
  if (login.status !== 200) fail(`sign-in of ${email}: ${login.status} ${login.body}`);
  const token = login.json('accessToken');
  const accounts = http.get(`${BASE}/api/v1/accounts`, { headers: { Authorization: `Bearer ${token}` }, tags: { name: 'setup' } });
  if (accounts.status !== 200) fail(`accounts of ${email}: ${accounts.status}`);
  const account = accounts.json('items.0');
  return { email, token, accountId: account.id, accountNumber: account.accountNumber };
}

export function auth(s, extra = {}) {
  return { Authorization: `Bearer ${s.token}`, ...extra };
}

export function newKey() {
  return crypto.randomUUID();
}

/** POST /transfers; the key is new unless given. Never retried here: what happened is what is measured. */
export function transfer(from, toNumber, cents, description, { key = newKey(), name = 'POST /transfers', expected = [201] } = {}) {
  return http.post(`${BASE}/api/v1/transfers`, transferBody(from, toNumber, cents, description), {
    headers: auth(from, { ...JSON_TYPE, 'Idempotency-Key': key }),
    tags: { name },
    responseCallback: http.expectedStatuses(...expected),
  });
}

export function transferBody(from, toNumber, cents, description) {
  return JSON.stringify({
    sourceAccountId: from.accountId,
    destinationAccountNumber: toNumber,
    amount: { amount: (cents / 100).toFixed(2), currency: 'EUR' },
    description,
    category: 'OTHER',
  });
}

export function errorCode(res) {
  try {
    return res.json('code') || 'none';
  } catch {
    return 'none';
  }
}

/** What a response means for the test. Status 0 is a network error or a client timeout. */
export function classify(res) {
  if (res.status === 200 || res.status === 201) {
    return res.headers['Idempotent-Replayed'] === 'true' ? 'replayed' : 'ok';
  }
  const code = errorCode(res);
  if (res.status === 422 && code === 'INSUFFICIENT_FUNDS') return 'refused_insufficient_funds';
  if (res.status === 503 && code === 'ACCOUNT_BUSY') return 'refused_account_busy';
  if (res.status === 409 && code === 'IDEMPOTENCY_IN_PROGRESS') return 'idempotency_in_progress';
  if (res.status === 422 && code === 'IDEMPOTENCY_KEY_REUSED') return 'idempotency_key_reused';
  if (res.status === 503) return 'unavailable';
  return `error_${res.status}_${code}`;
}

/** Records the outcome of a response and whether the scenario expected it. Returns the outcome. */
export function record(res, expectedOutcomes, tags = {}) {
  const outcome = classify(res);
  outcomes.add(1, { outcome, ...tags });
  unexpected.add(!expectedOutcomes.includes(outcome), tags);
  return outcome;
}

/** The current month as the analytics API expects it (YYYY-MM, Italian calendar close enough at night). */
export function currentMonth() {
  const now = new Date();
  return `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}`;
}

/** Stops the run when more than 1% of the responses are unexpected (after 10 s, to have a sample). */
export const STOP_ON_UNEXPECTED = {
  bankingsim_unexpected: [{ threshold: 'rate<0.01', abortOnFail: true, delayAbortEval: '10s' }],
};

export const SUMMARY_STATS = ['avg', 'med', 'p(95)', 'p(99)', 'max', 'count'];
