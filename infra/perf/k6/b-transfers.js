// Scenario B: independent transfers. 50 disjoint pairs of accounts (perf-001…050 pay perf-051…100),
// 1,00 € each, assigned round-robin: two transfers running together use different accounts, so this
// measures the cost of a transfer without contention. Phases: warm-up, light, moderate (open model:
// fixed arrival rate, so a slow server does not slow the generator down, no coordinated omission),
// then NFR-P3: 50 virtual users in a closed loop, no pause, the saturating case.
import exec from 'k6/execution';
import { RUN, STOP_ON_UNEXPECTED, SUMMARY_STATS, range, record, session, transfer, user } from './lib.js';

const PAIRS = 50;

const rate = (rate, duration, startTime, maxVUs = 100) => ({
  executor: 'constant-arrival-rate', rate, timeUnit: '1s', duration, startTime,
  preAllocatedVUs: Math.min(maxVUs, rate * 2), maxVUs,
});

export const options = {
  setupTimeout: '120s',
  scenarios: {
    b1_warmup: rate(5, '30s', '0s'),
    b2_light: rate(25, '60s', '30s'),
    b3_moderate: rate(100, '60s', '90s', 200),
    b4_nfr_p3_50vu: { executor: 'constant-vus', vus: 50, duration: '60s', startTime: '150s' },
  },
  thresholds: STOP_ON_UNEXPECTED,
  summaryTrendStats: SUMMARY_STATS,
};

export function setup() {
  return { sessions: range(1, 2 * PAIRS).map((n) => session(user(n))) };
}

export default function ({ sessions }) {
  const pair = exec.scenario.iterationInTest % PAIRS;
  const res = transfer(sessions[pair], sessions[PAIRS + pair].accountNumber, 100, `k6 B ${RUN}`);
  record(res, ['ok']);
}
