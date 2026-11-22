// Scenario C: transfers that compete for the same accounts, all at once.
//  - c_drain: 600 transfers of 1,00 € from perf-hot-1, which holds 100,00 €: exactly 100 must pass and
//    500 must be refused with INSUFFICIENT_FUNDS. More than 100 would be double spending.
//  - c_hot_destination: perf-001…050 all pay perf-hot-2: every credit waits for the same row lock.
//  - c_crossfire: perf-091 and perf-092 pay each other: opposite lock orders, the classic deadlock,
//    which the ordered locking (ADR-0005) must avoid.
//  - c_bystanders_*: transfers between other accounts (perf-061…070 pay perf-071…080) and a read,
//    first beside the contention, then beside a saturating burst on the hot account (DI-23): does a
//    local problem become a general one?
// Expected refusals: INSUFFICIENT_FUNDS (drain), ACCOUNT_BUSY (a lock not obtained in 3 s), and 503
// for a connection not obtained in 2 s during the burst. Anything else stops the run.
import exec from 'k6/execution';
import http from 'k6/http';
import { BASE, RUN, STOP_ON_UNEXPECTED, SUMMARY_STATS, auth, hotUser, range, record, session, transfer, user } from './lib.js';

const rate = (fn, rate, duration, startTime, maxVUs = 200) => ({
  executor: 'constant-arrival-rate', rate, timeUnit: '1s', duration, startTime,
  preAllocatedVUs: Math.min(maxVUs, rate * 2), maxVUs, exec: fn,
});

export const options = {
  setupTimeout: '120s',
  scenarios: {
    c_drain: rate('drain', 40, '15s', '10s'),
    c_hot_destination: rate('hotDestination', 50, '90s', '0s'),
    c_crossfire: rate('crossfire', 20, '90s', '0s'),
    c_bystanders_normal: rate('bystander', 10, '90s', '0s'),
    // DI-23: the hot account under a burst four times as heavy, with the bystanders still running.
    c_hot_burst: rate('hotDestination', 200, '30s', '90s', 800),
    c_bystanders_saturated: rate('bystander', 10, '30s', '90s'),
  },
  thresholds: STOP_ON_UNEXPECTED,
  summaryTrendStats: SUMMARY_STATS,
};

export function setup() {
  const sessions = {};
  for (const n of [...range(1, 50), ...range(61, 80), 91, 92]) sessions[n] = session(user(n));
  return { sessions, hot1: session(hotUser(1)), hot2: session(hotUser(2)) };
}

const i = () => exec.scenario.iterationInTest;

export function drain({ sessions, hot1 }) {
  const to = sessions[(i() % 50) + 1];
  const res = transfer(hot1, to.accountNumber, 100, `k6 C-drain ${RUN}`, { name: 'POST /transfers (drain)', expected: [201, 422] });
  record(res, ['ok', 'refused_insufficient_funds', 'refused_account_busy'], { kind: 'drain' });
}

export function hotDestination({ sessions, hot2 }) {
  const from = sessions[(i() % 50) + 1];
  const res = transfer(from, hot2.accountNumber, 100, `k6 C-hot ${RUN}`, { name: 'POST /transfers (hot destination)', expected: [201, 503] });
  record(res, ['ok', 'refused_account_busy', 'unavailable'], { kind: 'hot' });
}

export function crossfire({ sessions }) {
  const [from, to] = i() % 2 === 0 ? [sessions[91], sessions[92]] : [sessions[92], sessions[91]];
  const res = transfer(from, to.accountNumber, 100, `k6 C-cross ${RUN}`, { name: 'POST /transfers (crossfire)', expected: [201, 503] });
  record(res, ['ok', 'refused_account_busy', 'unavailable'], { kind: 'crossfire' });
}

export function bystander({ sessions }) {
  const k = i() % 10;
  const from = sessions[61 + k];
  const res = transfer(from, sessions[71 + k].accountNumber, 100, `k6 C-bystander ${RUN}`, { name: 'POST /transfers (bystander)', expected: [201, 503] });
  record(res, ['ok', 'unavailable'], { kind: 'bystander' });
  const read = http.get(`${BASE}/api/v1/accounts`, { headers: auth(from), tags: { name: 'GET /accounts (bystander)' }, responseCallback: http.expectedStatuses(200, 503) });
  record(read, ['ok', 'unavailable'], { kind: 'bystander' });
}
