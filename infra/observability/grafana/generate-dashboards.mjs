// Generates the two Grafana dashboards of the application into ./dashboards, which Grafana loads at startup.
// Change the panels here, run `node infra/observability/grafana/generate-dashboards.mjs`, and commit
// both this file and the JSON. Grafana rereads the files within 30 seconds.
import { writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const OUT = process.argv[2] ?? join(dirname(fileURLToPath(import.meta.url)), 'dashboards');
const DS = { type: 'prometheus', uid: 'bankingsim-prometheus' };
const S = 'job="bankingsim",stack=~"$stack"';
const HTTP = `${S},uri!~"/actuator.*"`;

let id = 0;
let y = 0;
let x = 0;
let rowHeight = 0;

function place(w, h) {
  if (x + w > 24) {
    x = 0;
    y += rowHeight;
    rowHeight = 0;
  }
  const pos = { x, y, w, h };
  x += w;
  rowHeight = Math.max(rowHeight, h);
  return pos;
}

function newRow(title) {
  if (x > 0) {
    y += rowHeight;
  }
  x = 0;
  rowHeight = 0;
  const panel = { id: ++id, type: 'row', title, collapsed: false, panels: [], gridPos: { x: 0, y, w: 24, h: 1 } };
  y += 1;
  return panel;
}

const target = (expr, legend, refId = 'A', extra = {}) => ({ datasource: DS, expr, legendFormat: legend ?? '__auto', refId, ...extra });

function stat(title, targets, { unit = 'short', w = 6, h = 4, description, decimals, thresholds, mappings = [], noValue, colorMode = 'value', textMode = 'auto', instant = true } = {}) {
  return {
    id: ++id, type: 'stat', title, description, datasource: DS, gridPos: place(w, h),
    targets: targets.map((t) => ({ ...t, instant, range: !instant })),
    fieldConfig: {
      defaults: {
        unit, decimals, mappings, noValue,
        color: { mode: 'thresholds' },
        thresholds: { mode: 'absolute', steps: thresholds ?? [{ color: 'text', value: null }] },
      },
      overrides: [],
    },
    options: {
      reduceOptions: { calcs: ['lastNotNull'], fields: '', values: false },
      colorMode, graphMode: 'none', justifyMode: 'auto', orientation: 'auto', textMode, wideLayout: true,
      showPercentChange: false,
    },
  };
}

function series(title, targets, { unit = 'short', w = 12, h = 8, description, overrides = [], noValue, stack = false, bars = false, decimals, min } = {}) {
  return {
    id: ++id, type: 'timeseries', title, description, datasource: DS, gridPos: place(w, h),
    targets,
    fieldConfig: {
      defaults: {
        unit, noValue, decimals, min: min ?? (bars ? 0 : undefined),
        color: { mode: 'palette-classic' },
        custom: {
          drawStyle: bars ? 'bars' : 'line', lineWidth: 2, fillOpacity: bars ? 80 : 0, gradientMode: 'none',
          showPoints: 'never', spanNulls: false, axisBorderShow: false, axisPlacement: 'auto',
          stacking: { mode: stack && bars ? 'normal' : 'none', group: 'A' },
        },
      },
      overrides,
    },
    options: {
      legend: { displayMode: 'list', placement: 'bottom', showLegend: true },
      tooltip: { mode: 'multi', sort: 'desc' },
    },
  };
}

function text(title, content, { w = 24, h = 6 } = {}) {
  return { id: ++id, type: 'text', title, gridPos: place(w, h), options: { mode: 'markdown', content } };
}

const color = (name, fixed) => ({ matcher: { id: 'byName', options: name }, properties: [{ id: 'color', value: { mode: 'fixed', fixedColor: fixed } }] });

const NEVER_RUN = [{ type: 'special', options: { match: 'nan', result: { text: 'Mai eseguita', color: 'text' } } }];

const stackVariable = {
  name: 'stack', label: 'Stack', type: 'query', datasource: DS,
  query: { query: 'label_values(up{job="bankingsim"}, stack)', refId: 'StackVariable' },
  definition: 'label_values(up{job="bankingsim"}, stack)',
  includeAll: true, multi: true, allValue: '.*', refresh: 2, sort: 1,
  current: { selected: true, text: ['All'], value: ['$__all'] },
};

function dashboard(uid, title, description, panels, tags) {
  return {
    uid, title, description, tags, editable: false, graphTooltip: 1, schemaVersion: 39, version: 1,
    timezone: 'browser', refresh: '30s', time: { from: 'now-1h', to: 'now' },
    templating: { list: [stackVariable] },
    annotations: { list: [] },
    links: [{ type: 'dashboards', tags: ['bankingsim'], asDropdown: false, title: 'Banking Simulator', includeVars: true, keepTime: true }],
    panels,
  };
}

// ---------------------------------------------------------------------------------------------
// Technical dashboard
// ---------------------------------------------------------------------------------------------
id = 0; y = 0; x = 0; rowHeight = 0;
const technical = [];
technical.push(newRow('Servizio'));
technical.push(stat('Istanze raggiungibili', [target(`up{${S}}`, '{{stack}}')], {
  description: 'Per ogni stack: UP se Prometheus legge /actuator/prometheus sulla porta di management.',
  mappings: [{ type: 'value', options: { 0: { text: 'DOWN', color: 'red' }, 1: { text: 'UP', color: 'green' } } }],
  thresholds: [{ color: 'red', value: null }, { color: 'green', value: 1 }], colorMode: 'background', textMode: 'value_and_name',
  noValue: 'Nessun target configurato',
}));
technical.push(stat('Richieste al secondo', [target(`sum(rate(http_server_requests_seconds_count{${HTTP}}[5m]))`)], {
  unit: 'reqps', decimals: 2, description: 'Media sugli ultimi 5 minuti, endpoint actuator esclusi.', noValue: '0',
}));
// "or vector(0)": with no 5xx at all the numerator has no series, and the quotient would be empty
// ("no traffic") instead of 0 %. The denominator stays as it is: no requests really is no value.
technical.push(stat('Errori 5xx', [target(`100 * (sum(rate(http_server_requests_seconds_count{${HTTP},status=~"5.."}[5m])) or vector(0)) / sum(rate(http_server_requests_seconds_count{${HTTP}}[5m]))`)], {
  unit: 'percent', decimals: 2, description: 'Quota delle risposte 5xx negli ultimi 5 minuti.',
  thresholds: [{ color: 'green', value: null }, { color: 'orange', value: 1 }, { color: 'red', value: 5 }],
  noValue: 'Nessun traffico',
}));
technical.push(stat('Latenza p95', [target(`histogram_quantile(0.95, sum by (le) (rate(http_server_requests_seconds_bucket{${HTTP}}[5m])))`)], {
  unit: 's', decimals: 3, description: 'Su tutte le richieste API degli ultimi 5 minuti.',
  thresholds: [{ color: 'green', value: null }, { color: 'orange', value: 0.5 }, { color: 'red', value: 1 }],
  noValue: 'Nessun traffico',
}));

technical.push(newRow('HTTP'));
technical.push(series('Richieste al secondo per esito', [target(`sum by (outcome) (rate(http_server_requests_seconds_count{${HTTP}}[$__rate_interval]))`, '{{outcome}}')], {
  unit: 'reqps', stack: true, noValue: 'Nessuna richiesta',
  overrides: [color('SUCCESS', 'green'), color('CLIENT_ERROR', 'orange'), color('SERVER_ERROR', 'red'), color('REDIRECTION', 'blue')],
}));
technical.push(series('Latenza delle richieste', [
  target(`histogram_quantile(0.50, sum by (le) (rate(http_server_requests_seconds_bucket{${HTTP}}[$__rate_interval])))`, 'p50', 'A'),
  target(`histogram_quantile(0.95, sum by (le) (rate(http_server_requests_seconds_bucket{${HTTP}}[$__rate_interval])))`, 'p95', 'B'),
  target(`histogram_quantile(0.99, sum by (le) (rate(http_server_requests_seconds_bucket{${HTTP}}[$__rate_interval])))`, 'p99', 'C'),
], { unit: 's', noValue: 'Nessuna richiesta' }));
technical.push(series('Risposte di errore per stato', [target(`sum by (status) (rate(http_server_requests_seconds_count{${HTTP},status=~"4..|5.."}[$__rate_interval]))`, '{{status}}')], {
  unit: 'reqps', stack: true, noValue: 'Nessun errore',
  description: '401, 404 e 409 fanno parte del contratto dell\'API: conta la tendenza, non il singolo valore.',
}));
technical.push(series('Latenza p95 per endpoint', [target(`histogram_quantile(0.95, sum by (le, method, uri) (rate(http_server_requests_seconds_bucket{${HTTP}}[$__rate_interval])))`, '{{method}} {{uri}}')], {
  unit: 's', noValue: 'Nessuna richiesta',
  description: 'L\'etichetta uri è il template della rotta ({accountId}), mai il percorso reale.',
}));

technical.push(newRow('Database: pool HikariCP'));
technical.push(series('Connessioni del pool', [
  target(`sum by (stack) (hikaricp_connections_active{${S}})`, 'attive {{stack}}', 'A'),
  target(`sum by (stack) (hikaricp_connections_idle{${S}})`, 'libere {{stack}}', 'B'),
  target(`sum by (stack) (hikaricp_connections_pending{${S}})`, 'in attesa {{stack}}', 'C'),
  target(`max by (stack) (hikaricp_connections_max{${S}})`, 'massimo {{stack}}', 'D'),
], { unit: 'short', decimals: 0, min: 0, description: 'In attesa > 0 per più di qualche secondo: il pool è il collo di bottiglia (ADR-0009).' }));
technical.push(series('Attesa di una connessione', [
  target(`max by (stack) (hikaricp_connections_acquire_seconds_max{${S}})`, 'attesa massima {{stack}}', 'A'),
  target(`sum by (stack) (increase(hikaricp_connections_timeout_total{${S}}[$__rate_interval]))`, 'timeout {{stack}}', 'B'),
], {
  unit: 's', description: 'Oltre 2 s la richiesta fallisce con un timeout (architettura §10.3).',
  overrides: [{ matcher: { id: 'byRegexp', options: '^timeout.*' }, properties: [{ id: 'unit', value: 'short' }, { id: 'custom.axisPlacement', value: 'right' }, { id: 'custom.drawStyle', value: 'bars' }, { id: 'color', value: { mode: 'fixed', fixedColor: 'red' } }] }],
}));

technical.push(newRow('Bonifici e lock'));
technical.push(series('Durata di una registrazione (p95) per esito', [target(`histogram_quantile(0.95, sum by (le, outcome) (rate(bankingsim_transfer_duration_seconds_bucket{${S}}[$__rate_interval])))`, '{{outcome}}')], {
  unit: 's', w: 8, noValue: 'Nessuna registrazione', description: 'Lock, controlli e scritture inclusi, retry dopo deadlock compreso.',
  overrides: [color('posted', 'green'), color('rejected', 'orange'), color('failed', 'red')],
}));
technical.push(series('Attesa dei lock sui conti', [
  target(`histogram_quantile(0.95, sum by (le) (rate(bankingsim_ledger_lock_wait_seconds_bucket{${S}}[$__rate_interval])))`, 'p95', 'A'),
  target(`histogram_quantile(0.99, sum by (le) (rate(bankingsim_ledger_lock_wait_seconds_bucket{${S}}[$__rate_interval])))`, 'p99', 'B'),
  target(`max(bankingsim_ledger_lock_wait_seconds_max{${S}})`, 'massimo', 'C'),
], { unit: 's', w: 8, noValue: 'Nessuna registrazione', description: 'Tempo per acquisire i lock di riga dei due conti, nell\'ordine di AccountLockOrder (ADR-0005).' }));
technical.push(series('Conti occupati (lock timeout)', [target(`sum(increase(bankingsim_transfers_rejected_total{${S},reason="ACCOUNT_BUSY"}[$__rate_interval]))`, 'ACCOUNT_BUSY')], {
  unit: 'short', w: 8, bars: true, noValue: 'Nessuna contesa oltre il lock timeout',
  description: 'Registrazioni rifiutate perché un lock non è arrivato entro il lock_timeout: la contesa visibile al cliente.',
  overrides: [color('ACCOUNT_BUSY', 'orange')],
}));

technical.push(newRow('JVM'));
technical.push(series('Thread', [target(`sum by (stack) (jvm_threads_live_threads{${S}})`, 'vivi {{stack}}')], { unit: 'short', w: 8, decimals: 0 }));
technical.push(series('Memoria heap usata', [target(`sum by (stack) (jvm_memory_used_bytes{${S},area="heap"})`, 'heap {{stack}}')], { unit: 'bytes', w: 8 }));
technical.push(series('CPU del processo', [target(`max by (stack) (process_cpu_usage{${S}})`, 'cpu {{stack}}')], { unit: 'percentunit', w: 8 }));

// ---------------------------------------------------------------------------------------------
// Business dashboard
// ---------------------------------------------------------------------------------------------
const technicalPanels = technical;
id = 0; y = 0; x = 0; rowHeight = 0;
const business = [];
business.push(text('Come leggere questa dashboard', [
  'Operazioni **simulate** di Transactional Banking Simulator. I contatori sono in memoria in ogni istanza e ripartono da zero al riavvio:',
  'i totali coprono l\'intervallo selezionato, da quando le istanze sono in esecuzione. I movimenti storici generati',
  'dalla simulazione all\'avvio compaiono con canale `SIMULATOR`. Code e riconciliazione sono lette dal database,',
  'condiviso dagli stack: per queste si mostra il massimo tra le istanze, mai la somma.',
  'I totali vengono da `increase()`, che estrapola ai bordi dell\'intervallo: sono stime per l\'esercizio,',
  'non conteggi contabili. Il conteggio esatto è nel ledger.',
].join(' '), { h: 4 }));

business.push(newRow('Volumi nell\'intervallo selezionato'));
business.push(stat('Bonifici registrati', [target(`sum(increase(bankingsim_transfers_posted_total{${S}}[$__range]))`)], {
  decimals: 0, noValue: '0', description: 'Bonifici, depositi e prelievi con commit avvenuto (mai quelli annullati da un rollback).',
}));
business.push(stat('Importo movimentato', [target(`sum(increase(bankingsim_transfers_amount_cents_total{${S},currency="EUR"}[$__range])) / 100`)], {
  unit: 'currencyEUR', decimals: 2, noValue: '0', description: 'Somma degli importi registrati, in euro.',
}));
business.push(stat('Registrazioni rifiutate', [target(`sum(increase(bankingsim_transfers_rejected_total{${S}}[$__range]))`)], {
  decimals: 0, noValue: '0', description: 'Rifiutate da una regola del ledger (fondi, stato del conto, valuta, lock).',
}));
business.push(stat('Richieste riproposte', [target(`sum(increase(bankingsim_idempotency_replays_total{${S}}[$__range]))`)], {
  decimals: 0, noValue: '0', description: 'Risposte restituite da una chiave di idempotenza già usata: retry dei client.',
}));

business.push(newRow('Andamento'));
business.push(series('Registrazioni al minuto per tipo', [target(`sum by (type) (rate(bankingsim_transfers_posted_total{${S}}[$__rate_interval])) * 60`, '{{type}}')], {
  unit: 'short', w: 8, stack: true, noValue: 'Nessuna registrazione',
}));
business.push(series('Importi per canale', [target(`sum by (channel) (increase(bankingsim_transfers_amount_cents_total{${S},currency="EUR"}[$__rate_interval])) / 100 > 0`, '{{channel}}')], {
  unit: 'currencyEUR', w: 8, bars: true, stack: true, noValue: 'Nessuna registrazione',
}));
business.push(series('Rifiuti per motivo', [target(`sum by (reason) (increase(bankingsim_transfers_rejected_total{${S}}[$__rate_interval])) > 0`, '{{reason}}')], {
  unit: 'short', w: 8, bars: true, stack: true, noValue: 'Nessun rifiuto',
}));

business.push(newRow('Elaborazione degli eventi (outbox)'));
business.push(stat('Consegne in attesa', [target(`max by (handler) (bankingsim_outbox_pending{${S}})`, '{{handler}}')], {
  decimals: 0, textMode: 'value_and_name', description: 'Per consumatore. Letto dalla tabella outbox_delivery.',
  thresholds: [{ color: 'green', value: null }, { color: 'orange', value: 100 }],
  mappings: [{ type: 'special', options: { match: 'nan', result: { text: 'Database non leggibile', color: 'red' } } }],
}));
business.push(stat('Consegne abbandonate (DEAD)', [target(`max by (handler) (bankingsim_outbox_dead{${S}})`, '{{handler}}')], {
  decimals: 0, textMode: 'value_and_name', colorMode: 'background',
  description: 'Fallite 10 volte: servono l\'analisi e l\'intervento di un operatore.',
  thresholds: [{ color: 'green', value: null }, { color: 'red', value: 1 }],
  mappings: [{ type: 'special', options: { match: 'nan', result: { text: 'Database non leggibile', color: 'red' } } }],
}));
business.push(series('Ritardo dell\'evento più vecchio in attesa', [target(`max by (handler) (bankingsim_outbox_oldest_pending_age_seconds{${S}})`, '{{handler}}')], {
  unit: 's', w: 12, min: 0, description: '0 con la coda vuota. Cresce se il worker è fermo o un consumatore fallisce.',
}));
business.push(series('Ritardo di consegna (p95)', [target(`histogram_quantile(0.95, sum by (le, handler) (rate(bankingsim_outbox_lag_seconds_bucket{${S}}[$__rate_interval])))`, '{{handler}}')], {
  unit: 's', w: 12, noValue: 'Nessuna consegna', description: 'Dal fatto alla sua elaborazione da parte del consumatore (NFR-P4).',
}));
business.push(series('Consegne per esito', [target(`sum by (handler, outcome) (increase(bankingsim_outbox_deliveries_total{${S}}[$__rate_interval])) > 0`, '{{handler}} {{outcome}}')], {
  unit: 'short', w: 24, h: 7, bars: true, stack: true, noValue: 'Nessuna consegna',
  overrides: [
    { matcher: { id: 'byRegexp', options: '.* done$' }, properties: [{ id: 'color', value: { mode: 'fixed', fixedColor: 'green' } }] },
    { matcher: { id: 'byRegexp', options: '.* retry$' }, properties: [{ id: 'color', value: { mode: 'fixed', fixedColor: 'orange' } }] },
    { matcher: { id: 'byRegexp', options: '.* dead$' }, properties: [{ id: 'color', value: { mode: 'fixed', fixedColor: 'red' } }] },
  ],
}));

business.push(newRow('Riconciliazione'));
business.push(stat('Discrepanze nell\'ultima esecuzione', [target(`max(bankingsim_reconciliation_mismatches{${S}})`)], {
  decimals: 0, colorMode: 'background', mappings: NEVER_RUN, w: 8,
  description: 'Dall\'ultima riga di ledger.reconciliation_run. Qualunque valore sopra zero va indagato: la riconciliazione non corregge nulla.',
  thresholds: [{ color: 'green', value: null }, { color: 'red', value: 1 }],
}));
business.push(stat('Ultima esecuzione', [target(`min(bankingsim_reconciliation_last_run_age_seconds{${S}})`)], {
  unit: 'dtdurations', mappings: NEVER_RUN, w: 8, description: 'Tempo trascorso dalla fine dell\'ultima esecuzione.',
}));
business.push(stat('Esecuzioni nell\'intervallo', [target(`sum by (status) (increase(bankingsim_reconciliation_runs_total{${S}}[$__range]))`, '{{status}}')], {
  decimals: 0, w: 8, textMode: 'value_and_name', noValue: 'Nessuna esecuzione',
  description: 'Contate in memoria da queste istanze. Oggi la riconciliazione gira solo all\'avvio, prima del primo scrape: increase() non la vede, mentre i due riquadri accanto la mostrano perché leggono la tabella. Endpoint operatore e job pianificato sono di M7.',
}));

business.push(newRow('Accessi'));
business.push(series('Accessi per esito', [target(`sum by (outcome) (increase(bankingsim_auth_logins_total{${S}}[$__rate_interval])) > 0`, '{{outcome}}')], {
  unit: 'short', w: 16, bars: true, stack: true, noValue: 'Nessun accesso',
  description: 'Un aumento di INVALID_CREDENTIALS e LOCKED indica tentativi di indovinare le password; BUSY un pool di hashing troppo piccolo.',
  overrides: [color('SUCCEEDED', 'green'), color('INVALID_CREDENTIALS', 'orange'), color('LOCKED', 'red'), color('BUSY', 'purple')],
}));
business.push(stat('Riuso di refresh token', [target(`sum(increase(bankingsim_auth_refreshes_total{${S},outcome="REUSE_DETECTED"}[$__range]))`)], {
  decimals: 0, w: 8, h: 8, colorMode: 'background', noValue: '0',
  description: 'Un refresh token presentato da due parti: la sessione viene revocata (ADR-0008).',
  thresholds: [{ color: 'green', value: null }, { color: 'red', value: 1 }],
}));

business.push(newRow('Dati non disponibili'));
business.push(text('Cosa questa dashboard non mostra, e perché', [
  '| Dato | Stato | Dipendenza |',
  '|---|---|---|',
  '| Notifiche inviate e fallite | Non disponibile | Modulo notifiche (M6) non implementato: nessuna sorgente. |',
  '| Richieste respinte dal rate limit | Non disponibile | Reverse proxy nginx (M5) non ancora presente. |',
  '| Budget superati e avvisi | Non disponibile | Budget (M8, livello 2) non implementati. |',
  '| Riconciliazione periodica | Parziale | Gira all\'avvio della demo; job pianificato ed endpoint operatore sono di M7. |',
  '| Spese per categoria e per cliente | Fuori dalle metriche | Dato per utente: è nella pagina Analisi dell\'app. Utenti, conti ed email non sono mai etichette Prometheus. |',
].join('\n'), { h: 7 }));

const out = [
  ['bankingsim-technical.json', dashboard('bankingsim-technical', 'Banking Simulator — Tecnico',
    'Traffico HTTP, pool di connessioni, durata delle registrazioni e contesa sui lock.', technicalPanels, ['bankingsim'])],
  ['bankingsim-business.json', dashboard('bankingsim-business', 'Banking Simulator — Operazioni',
    'Bonifici simulati, importi, elaborazione degli eventi, riconciliazione e accessi.', business, ['bankingsim'])],
];
for (const [name, json] of out) {
  writeFileSync(join(OUT, name), JSON.stringify(json, null, 2) + '\n');
  console.log(name, json.panels.length, 'panels');
}
