// Turns one benchmark run into the tables of docs/PERFORMANCE_REPORT.md.
//
//   node infra/perf/analyse.mjs <run directory>
//
// The directory is written by infra/perf/run-scenario.sh: k6.csv.gz (every request, from k6), before.prom
// and after.prom (the backend's /actuator/prometheus around the run), cpu-db.txt (the database
// container's CPU time around the run) and wall.txt (start and end, in seconds).
//
// Two kinds of numbers, kept apart in the output:
//  - exact: counts from k6 and differences of the application's counters (Micrometer);
//  - estimates: percentiles from histogram buckets (the same interpolation as PromQL histogram_quantile).
import { readFileSync } from 'node:fs';
import { gunzipSync } from 'node:zlib';
import { join } from 'node:path';

const dir = process.argv[2];
if (!dir) {
  console.error('usage: node infra/perf/analyse.mjs <run directory>');
  process.exit(2);
}

// --- k6 requests -----------------------------------------------------------------------------------

/** One CSV line: k6 quotes a field that contains a comma, and doubles a quote inside it. */
function splitCsvLine(line) {
  const cols = [];
  let field = '';
  let quoted = false;
  for (let i = 0; i < line.length; i++) {
    const c = line[i];
    if (quoted) {
      if (c === '"' && line[i + 1] === '"') {
        field += '"';
        i++;
      } else if (c === '"') {
        quoted = false;
      } else {
        field += c;
      }
    } else if (c === '"') {
      quoted = true;
    } else if (c === ',') {
      cols.push(field);
      field = '';
    } else {
      field += c;
    }
  }
  cols.push(field);
  return cols;
}

function parseCsv(text) {
  const lines = text.split('\n').filter(Boolean);
  const header = splitCsvLine(lines.shift());
  const at = Object.fromEntries(header.map((h, i) => [h, i]));
  return lines.map((line) => {
    const cols = splitCsvLine(line);
    return {
      metric: cols[at.metric_name],
      ts: Number(cols[at.timestamp]),
      value: Number(cols[at.metric_value]),
      name: cols[at.name],
      scenario: cols[at.scenario],
      status: cols[at.status],
      extra: cols[at.extra_tags] ?? '',
    };
  });
}

const quantile = (sorted, q) => {
  if (sorted.length === 0) return NaN;
  const pos = (sorted.length - 1) * q;
  const lo = Math.floor(pos);
  const hi = Math.ceil(pos);
  return sorted[lo] + (sorted[hi] - sorted[lo]) * (pos - lo);
};
const ms = (v) => (Number.isFinite(v) ? (v >= 100 ? v.toFixed(0) : v.toFixed(1)) : '—');

const rows = parseCsv(gunzipSync(readFileSync(join(dir, 'k6.csv.gz'))).toString('utf8'));
const groups = new Map();
for (const r of rows) {
  if (r.metric !== 'http_req_duration' || r.name === 'setup' || !r.scenario) continue;
  const key = `${r.scenario}\u0000${r.name}`;
  const g = groups.get(key) ?? { scenario: r.scenario, name: r.name, values: [], first: r.ts, last: r.ts, statuses: {} };
  g.values.push(r.value);
  g.first = Math.min(g.first, r.ts);
  g.last = Math.max(g.last, r.ts);
  g.statuses[r.status] = (g.statuses[r.status] ?? 0) + 1;
  groups.set(key, g);
}

// Timestamps are whole seconds: the window of a phase is (last - first + 1) s.
console.log('### Richieste (k6, esatte; percentili sui valori misurati)\n');
console.log('| Fase | Richiesta | Richieste | Al secondo | p50 ms | p95 ms | p99 ms | max ms | Esiti HTTP |');
console.log('|---|---|---:|---:|---:|---:|---:|---:|---|');
for (const g of [...groups.values()].sort((a, b) => a.first - b.first || a.name.localeCompare(b.name))) {
  const sorted = g.values.sort((a, b) => a - b);
  const seconds = g.last - g.first + 1;
  const statuses = Object.entries(g.statuses).sort().map(([s, n]) => `${s}: ${n}`).join(', ');
  console.log(`| ${g.scenario} | ${g.name} | ${sorted.length} | ${(sorted.length / seconds).toFixed(1)} | ${ms(quantile(sorted, 0.5))} | ${ms(quantile(sorted, 0.95))} | ${ms(quantile(sorted, 0.99))} | ${ms(sorted.at(-1))} | ${statuses} |`);
}

const outcomes = new Map();
for (const r of rows) {
  if (r.metric !== 'bankingsim_outcomes') continue;
  const tags = Object.fromEntries(r.extra.split('&').filter(Boolean).map((kv) => kv.split('=')));
  const key = `${r.scenario}\u0000${tags.outcome ?? '?'}`;
  outcomes.set(key, (outcomes.get(key) ?? 0) + r.value);
}
console.log('\n### Esiti per significato (k6, esatti)\n');
console.log('| Fase | Esito | Numero |');
console.log('|---|---|---:|');
for (const [key, n] of [...outcomes.entries()].sort()) {
  const [scenario, outcome] = key.split('\u0000');
  console.log(`| ${scenario} | ${outcome} | ${n} |`);
}

// --- Application counters ---------------------------------------------------------------------------

function parseProm(text) {
  const series = [];
  for (const line of text.split('\n')) {
    if (!line || line.startsWith('#')) continue;
    const m = line.match(/^([a-zA-Z_:][\w:]*)(\{(.*)\})?\s+(\S+)/);
    if (!m) continue;
    const labels = {};
    for (const l of (m[3] ?? '').matchAll(/(\w+)="((?:[^"\\]|\\.)*)"/g)) labels[l[1]] = l[2];
    series.push({ name: m[1], labels, value: Number(m[4]) });
  }
  return series;
}
const before = parseProm(readFileSync(join(dir, 'before.prom'), 'utf8'));
const after = parseProm(readFileSync(join(dir, 'after.prom'), 'utf8'));
const id = (s) => `${s.name}${JSON.stringify(s.labels)}`;
const beforeById = new Map(before.map((s) => [id(s), s.value]));
const delta = (name, match = () => true) =>
  after.filter((s) => s.name === name && match(s.labels)).reduce((sum, s) => sum + s.value - (beforeById.get(id(s)) ?? 0), 0);
const last = (name, match = () => true) => after.filter((s) => s.name === name && match(s.labels)).map((s) => s.value);

/** Percentile from the difference of cumulative buckets, interpolated as histogram_quantile does. */
function bucketQuantile(name, q, match = () => true) {
  const buckets = new Map();
  for (const s of after) {
    if (s.name !== `${name}_bucket` || !match(s.labels)) continue;
    const le = s.labels.le === '+Inf' ? Infinity : Number(s.labels.le);
    buckets.set(le, (buckets.get(le) ?? 0) + s.value - (beforeById.get(id(s)) ?? 0));
  }
  const sorted = [...buckets.entries()].sort((a, b) => a[0] - b[0]);
  const total = sorted.at(-1)?.[1] ?? 0;
  if (total <= 0) return NaN;
  const rank = q * total;
  let prevLe = 0;
  let prevCount = 0;
  for (const [le, count] of sorted) {
    if (count >= rank) {
      // Beyond the last finite bucket the value is unknown: only its lower bound.
      if (le === Infinity) return -prevLe;
      return prevLe + (le - prevLe) * ((rank - prevCount) / Math.max(count - prevCount, 1e-9));
    }
    prevLe = le;
    prevCount = count;
  }
  return NaN;
}

const [start, end] = readFileSync(join(dir, 'wall.txt'), 'utf8').trim().split(/\s+/).map(Number);
const wall = end - start;
// A negative value from bucketQuantile is a lower bound: the percentile lies above the last bucket.
const secs = (v) => {
  if (!Number.isFinite(v)) return '—';
  const n = Math.abs(v) * 1000;
  return `${v < 0 ? '≥ ' : ''}${n.toFixed(n >= 100 ? 0 : 1)}`;
};

console.log(`\n### Contatori dell'applicazione (differenza esatta prima/dopo, ${wall} s)\n`);
console.log('| Misura | Valore |');
console.log('|---|---|');
const posted = delta('bankingsim_transfers_posted_total', (l) => l.type === 'TRANSFER');
console.log(`| Bonifici registrati (TRANSFER) | ${posted} |`);
const rejected = after.filter((s) => s.name === 'bankingsim_transfers_rejected_total')
  .map((s) => [s.labels.reason, s.value - (beforeById.get(id(s)) ?? 0)]).filter(([, n]) => n > 0);
const byReason = {};
for (const [reason, n] of rejected) byReason[reason] = (byReason[reason] ?? 0) + n;
console.log(`| Rifiuti del ledger per motivo | ${Object.entries(byReason).map(([r, n]) => `${r}: ${n}`).join(', ') || 'nessuno'} |`);
const td = (l) => l.outcome === 'posted';
console.log(`| Durata della registrazione lato server, media | ${secs(delta('bankingsim_transfer_duration_seconds_sum', td) / delta('bankingsim_transfer_duration_seconds_count', td))} ms |`);
console.log(`| Durata della registrazione, p95 / p99 (stima da bucket) | ${secs(bucketQuantile('bankingsim_transfer_duration_seconds', 0.95, td))} / ${secs(bucketQuantile('bankingsim_transfer_duration_seconds', 0.99, td))} ms |`);
const lockCount = delta('bankingsim_ledger_lock_wait_seconds_count');
console.log(`| Attese di lock misurate | ${lockCount} |`);
console.log(`| Attesa del lock, media | ${secs(delta('bankingsim_ledger_lock_wait_seconds_sum') / lockCount)} ms |`);
console.log(`| Attesa del lock, p95 / p99 (stima da bucket) | ${secs(bucketQuantile('bankingsim_ledger_lock_wait_seconds', 0.95))} / ${secs(bucketQuantile('bankingsim_ledger_lock_wait_seconds', 0.99))} ms |`);
const acquires = delta('hikaricp_connections_acquire_seconds_count');
console.log(`| Connessioni prese dal pool | ${acquires} |`);
console.log(`| Attesa di una connessione, media | ${secs(delta('hikaricp_connections_acquire_seconds_sum') / acquires)} ms |`);
console.log(`| Tempo di possesso di una connessione, media | ${secs(delta('hikaricp_connections_usage_seconds_sum') / delta('hikaricp_connections_usage_seconds_count'))} ms |`);
console.log(`| Timeout del pool (connessione non ottenuta in 2 s) | ${delta('hikaricp_connections_timeout_total')} |`);
console.log(`| Ritardo dell'outbox, p95 (stima da bucket) | ${secs(bucketQuantile('bankingsim_outbox_lag_seconds', 0.95))} ms |`);
const cpuNs = delta('process_cpu_time_ns_total');
console.log(`| CPU del backend (JVM), media | ${(cpuNs / 1e9 / wall).toFixed(2)} core |`);
const heap = last('jvm_memory_used_bytes', (l) => l.area === 'heap').reduce((a, b) => a + b, 0);
console.log(`| Heap usato alla fine | ${(heap / 2 ** 20).toFixed(0)} MiB |`);

try {
  const [cpuBefore, cpuAfter, memPeak] = readFileSync(join(dir, 'cpu-db.txt'), 'utf8').trim().split(/\s+/).map(Number);
  console.log(`| CPU di PostgreSQL (container), media | ${((cpuAfter - cpuBefore) / 1e6 / wall).toFixed(2)} core |`);
  if (memPeak) console.log(`| Memoria di PostgreSQL, picco del container | ${(memPeak / 2 ** 20).toFixed(0)} MiB |`);
} catch {
  // Without the container's figures the table simply has two rows less.
}
