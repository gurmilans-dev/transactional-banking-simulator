// Scenario D: idempotency under concurrency (ADR-0006, API specification §8).
//  - d_same_key: 8 identical requests with the same key, sent at the same moment, then one more after
//    they have all answered. Exactly one execution per key; every other answer is a replay (201, same
//    bytes, Idempotent-Replayed: true) or 409 IDEMPOTENCY_IN_PROGRESS while the first one runs.
//  - d_same_key_burst: the same, five times as often.
//  - d_distinct_keys: two requests with the same content and different keys: two transfers.
//  - d_reused_key: the same key with a different amount: 422 IDEMPOTENCY_KEY_REUSED, and the first
//    transfer stays the only one.
// The description of each same-key transfer carries the key, so sql/invariants.sql can count the
// transfers per key in the database, independently of what the responses said.
import exec from 'k6/execution';
import http from 'k6/http';
import { check } from 'k6';
import { Counter } from 'k6/metrics';
import { BASE, RUN, STOP_ON_UNEXPECTED, SUMMARY_STATS, auth, newKey, range, record, session, transfer, transferBody, user } from './lib.js';

const executionsPerKey = new Counter('bankingsim_executions_per_key');
const identicalReplays = new Counter('bankingsim_replays_identical');
const differentReplays = new Counter('bankingsim_replays_different');

const rate = (fn, rate, duration, startTime, maxVUs = 100) => ({
  executor: 'constant-arrival-rate', rate, timeUnit: '1s', duration, startTime,
  preAllocatedVUs: Math.min(maxVUs, rate * 2), maxVUs, exec: fn,
});

export const options = {
  setupTimeout: '120s',
  batchPerHost: 8,
  scenarios: {
    d_same_key: rate('sameKey', 5, '60s', '0s'),
    d_distinct_keys: rate('distinctKeys', 5, '60s', '0s'),
    d_reused_key: rate('reusedKey', 2, '60s', '0s'),
    d_same_key_burst: rate('sameKey', 25, '30s', '60s', 200),
  },
  thresholds: {
    ...STOP_ON_UNEXPECTED,
    // A key executed twice, or a replay that differs from the first answer, fails the run.
    bankingsim_replays_different: ['count==0'],
    checks: ['rate==1'],
  },
  summaryTrendStats: SUMMARY_STATS,
};

export function setup() {
  const sessions = {};
  for (const n of range(81, 100)) sessions[n] = session(user(n));
  return { sessions };
}

const pair = (sessions) => {
  const k = exec.scenario.iterationInTest % 10;
  return [sessions[81 + k], sessions[91 + k]];
};

export function sameKey({ sessions }) {
  const [from, to] = pair(sessions);
  const key = newKey();
  const description = `k6 D-same ${RUN}-${key}`;
  const request = {
    method: 'POST',
    url: `${BASE}/api/v1/transfers`,
    body: transferBody(from, to.accountNumber, 100, description),
    params: {
      headers: auth(from, { 'Content-Type': 'application/json', 'Idempotency-Key': key }),
      tags: { name: 'POST /transfers (same key, concurrent)' },
      responseCallback: http.expectedStatuses(201, 409),
    },
  };
  const responses = http.batch(Array.from({ length: 8 }, () => request));
  const retry = http.post(request.url, request.body, { ...request.params, tags: { name: 'POST /transfers (same key, after)' } });

  const expected = ['ok', 'replayed', 'idempotency_in_progress'];
  const outcomes = [...responses, retry].map((res) => record(res, expected, { kind: 'same-key' }));
  const executions = outcomes.filter((o) => o === 'ok').length;
  executionsPerKey.add(executions);

  const bodies = [...responses, retry].filter((r) => r.status === 201).map((r) => r.body);
  for (const body of bodies.slice(1)) (body === bodies[0] ? identicalReplays : differentReplays).add(1);

  check(null, {
    'one execution per key': () => executions === 1,
    'the answer after the burst is a replay': () => outcomes.at(-1) === 'replayed',
  });
}

export function distinctKeys({ sessions }) {
  const [from, to] = pair(sessions);
  for (let n = 0; n < 2; n++) {
    const res = transfer(from, to.accountNumber, 100, `k6 D-distinct ${RUN}`, { name: 'POST /transfers (distinct keys)' });
    record(res, ['ok'], { kind: 'distinct' });
  }
}

export function reusedKey({ sessions }) {
  const [from, to] = pair(sessions);
  const key = newKey();
  const description = `k6 D-reused ${RUN}-${key}`;
  const first = transfer(from, to.accountNumber, 100, description, { key, name: 'POST /transfers (reused key, first)' });
  record(first, ['ok'], { kind: 'reused' });
  const second = transfer(from, to.accountNumber, 200, description, { key, name: 'POST /transfers (reused key, other amount)', expected: [422] });
  const outcome = record(second, ['idempotency_key_reused'], { kind: 'reused' });
  check(null, { 'a key reused with another amount is refused': () => outcome === 'idempotency_key_reused' });
}
