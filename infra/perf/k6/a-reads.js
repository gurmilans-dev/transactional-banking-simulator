// Scenario A: reads, as a signed-in person does them. One iteration = the accounts, the first page of
// the statement, the second page (cursor), the spending of the month and the cash flow of six months:
// five requests. Run after scenario B, so every account has a statement worth paging.
// Beside the reads, sign-ins at a steady rate below the hash limit (4 at once, ADR-0008), then a short
// burst above it, which the server must refuse with 503 rather than queue.
import exec from 'k6/execution';
import http from 'k6/http';
import { BASE, STOP_ON_UNEXPECTED, SUMMARY_STATS, auth, currentMonth, range, record, session, user } from './lib.js';

const USERS = 100;
const PASSWORD = __ENV.BANKINGSIM_PERF_PASSWORD || 'perf-password-only';

const reads = (rate, duration, startTime, maxVUs = 200) => ({
  executor: 'constant-arrival-rate', rate, timeUnit: '1s', duration, startTime,
  preAllocatedVUs: Math.min(maxVUs, rate * 2), maxVUs, exec: 'readStatement',
});

export const options = {
  setupTimeout: '120s',
  scenarios: {
    a1_warmup: reads(10, '30s', '0s'),
    a2_light: reads(40, '60s', '30s'),
    a3_moderate: reads(120, '60s', '90s', 300),
    a4_stress: reads(300, '30s', '150s', 600),
    // Sign-ins: one every 250 ms from 30 s to 150 s, alongside the light and moderate reads.
    a_login: {
      executor: 'constant-arrival-rate', rate: 4, timeUnit: '1s', duration: '120s', startTime: '30s',
      preAllocatedVUs: 4, maxVUs: 20, exec: 'login',
    },
    // A burst of sign-ins above the hash limit, after the reads: refusals (503) are expected here.
    a_login_burst: {
      executor: 'constant-arrival-rate', rate: 60, timeUnit: '1s', duration: '10s', startTime: '185s',
      preAllocatedVUs: 60, maxVUs: 120, exec: 'loginBurst',
    },
  },
  thresholds: STOP_ON_UNEXPECTED,
  summaryTrendStats: SUMMARY_STATS,
};

export function setup() {
  return { sessions: range(1, USERS).map((n) => session(user(n))), month: currentMonth() };
}

const get = (s, path, name) => http.get(`${BASE}${path}`, { headers: auth(s), tags: { name } });

export function readStatement({ sessions, month }) {
  const s = sessions[exec.scenario.iterationInTest % USERS];
  record(get(s, '/api/v1/accounts', 'GET /accounts'), ['ok']);
  const first = get(s, `/api/v1/accounts/${s.accountId}/movements?limit=20`, 'GET /movements (1st page)');
  record(first, ['ok']);
  const cursor = first.status === 200 ? first.json('nextCursor') : null;
  if (cursor) {
    record(get(s, `/api/v1/accounts/${s.accountId}/movements?limit=20&cursor=${encodeURIComponent(cursor)}`,
      'GET /movements (2nd page)'), ['ok']);
  }
  record(get(s, `/api/v1/analytics/spending?month=${month}`, 'GET /analytics/spending'), ['ok']);
  record(get(s, '/api/v1/analytics/cashflow?months=6', 'GET /analytics/cashflow'), ['ok']);
}

function signIn(name, expectedStatuses) {
  const email = user((exec.scenario.iterationInTest % USERS) + 1);
  return http.post(`${BASE}/api/v1/auth/login`, JSON.stringify({ email, password: PASSWORD }), {
    headers: { 'Content-Type': 'application/json' },
    tags: { name },
    responseCallback: http.expectedStatuses(...expectedStatuses),
  });
}

export function login() {
  record(signIn('POST /auth/login', [200]), ['ok']);
}

// 503 here is the hash limit doing its job (ADR-0008, DI-15), not a failure.
export function loginBurst() {
  record(signIn('POST /auth/login (burst)', [200, 503]), ['ok', 'unavailable']);
}
