# Transactional Banking Simulator — Rapporto di misura (M10)

Misure di novembre 2026, su un portatile. Ogni numero è stato misurato, con l'ambiente indicato.
Nessun numero vale per un server di produzione: confrontare solo righe con la stessa configurazione.

**Stato di M10: parziale.** Cosa manca è nella [sezione 10](#10-che-cosa-manca-per-chiudere-m10).

## 1. Sintesi

- **Correttezza sotto carico: nessuna violazione.** Dopo ogni scenario le 12 verifiche contabili danno 0 e la riconciliazione dell'applicazione dà `PASSED`, anche su 5,08 milioni di registrazioni. Esempi:
  - un conto con 100,00 € colpito da 600 prelievi concorrenti da 1,00 € ne accetta **esattamente 100**;
  - 1.045 chiavi di idempotenza, ognuna inviata 9 volte (8 in parallelo), producono **1.045 bonifici**;
  - nessun deadlock tra bonifici incrociati.
- **NFR-P3 rispettato in questo ambiente:** p95 di `POST /transfers` con 50 utenti virtuali = **264 ms**, sotto la soglia provvisoria di 300 ms, a 271 bonifici al secondo. p99: 351 ms.
- **Il problema principale misurato è DI-23.** Un conto caldo occupa il pool di connessioni e degrada le richieste su conti indipendenti:
  - p95 di 1,6 s già a 50 bonifici al secondo sul conto caldo;
  - durante la raffica, `503` sul 38 % delle richieste dei passanti.
  - Un pool più grande (20) **peggiora** il quadro. Serve il limite di concorrenza sulle scritture previsto da DI-23, non ancora implementato.
- **Un difetto trovato e corretto:** quando non otteneva una connessione dal pool, l'API rispondeva `500` invece del `503` con `Retry-After` previsto dall'architettura (§10.3).
- **L'estratto senza filtri non dipende dalla profondità** (NFR-P1): circa 0,6–0,9 ms a qualsiasi pagina di 2 milioni di movimenti. I filtri rari e i periodi remoti costano invece 0,45–0,63 s (DI-30). L'indice candidato li porta a 0,6 ms, ma il suo costo in scrittura non è misurato: è una proposta, non una modifica.
- **Avvio con volume:** il backfill della proiezione rilegge tutto il ledger a ogni avvio. A 5 milioni di registrazioni sono circa 71 minuti di avvio, durante i quali l'applicazione non risulta pronta. Era un limite già annotato nel codice; la watermark resta da fare.

## 2. Ambiente

| Componente | Valore |
|---|---|
| Macchina | Portatile, AMD Ryzen AI 7 350 (8 core, 16 thread), 31 GB RAM, NVMe Micron 512 GB, alimentato da rete, piano energetico "Bilanciato" |
| Sistema | Windows 11 Home 10.0.26300 |
| Docker | Docker Desktop, engine 29.5.3, VM WSL2 (kernel 6.18) con 16 CPU e 15,2 GiB, nessun limite per container |
| PostgreSQL | 18.7 in container, configurazione predefinita dell'immagine (`shared_buffers` 128 MB, `max_connections` 100), più `pg_stat_statements` e `track_io_timing` |
| Backend | Temurin 21.0.11, Spring Boot 4.1.2, virtual threads, avviato con `spring-boot:run` e `optimizedLaunch=false` (compilatore C2 attivo), heap predefinito, HikariCP 10 connessioni con attesa massima 2 s, Java Flight Recorder (`profile`) |
| Generatore di carico | k6 v2.3.0 (binario ufficiale, checksum verificato), sulla stessa macchina |
| Metriche | Micrometer, Prometheus v3.5.0 (lettura ogni 15 s), Grafana 12.1.1 |

**Limiti dell'ambiente, da tenere presenti in ogni numero:**

- k6, JVM e PostgreSQL condividono la stessa CPU. La JVM ha usato in media 0,6–1,6 core, PostgreSQL 0,4–1,3: nessuno dei due era saturo.
- Ogni istruzione SQL attraversa il confine tra Windows e la VM WSL2. Una lettura tiene la connessione circa 3 ms per 3–4 istruzioni, mentre PostgreSQL le esegue in 0,03–0,2 ms ciascuna: il resto è il viaggio di andata e ritorno.
- Un commit nella VM costa circa 3,9 ms per un client singolo (pgbench nel container, sincronizzazione su disco virtuale).
- Su un server con la rete locale questi costi sono minori, quindi i tempi assoluti qui sono **pessimisti**, mentre i rapporti tra le configurazioni sono significativi.
- **Una prima esecuzione di B è stata scartata.** È avvenuta prima di un riavvio del portatile e misurava tempi 2–5 volte peggiori a parità di configurazione, per esempio p95 217 ms contro 45 ms a 100 bonifici al secondo, con anche l'outbox più lento. La causa non è stata attribuita. Tutte le misure di questo rapporto sono successive al riavvio.
- Una sola esecuzione per configurazione: le varianze tra esecuzioni non sono stimate (vedi [§5.5](#55-esperimento-dimensione-del-pool)).

## 3. Ambiente isolato e dati

- **Database separato:** progetto Compose `bankingsim-perf` ([`infra/perf/compose.yaml`](../infra/perf/compose.yaml)), porta 127.0.0.1:5442, volume proprio. Il database di sviluppo e gli utenti della demo non sono mai stati toccati.
- **Marcatura (DI-31):** `ALTER DATABASE bankingsim SET bankingsim.environment = 'perf'`, scritta alla creazione del container. Dove si controlla:
  - il seed di carico (`PerfSeed`) e il caricatore di volume rifiutano un database senza marcatura (`PerfDatabaseGuardIT`);
  - il runner degli scenari si ferma se la marcatura manca;
  - l'applicazione, che non è proprietaria del database, non può scriverla.
- **Utenti dedicati:** `perf-001…100@bankingsim.test`, con 100.000,00 € ciascuno, e due conti caldi `perf-hot-1` e `perf-hot-2`, con 100,00 € ciascuno. Le password sono sintetiche, mai reali. Creati dal percorso ordinario (registrazione, apertura del conto, deposito), in modo deterministico e idempotente.
- **Riproducibilità:** `docker compose -f infra/perf/compose.yaml down -v` cancella solo il database di carico; il riavvio del backend lo ricrea identico. Gli esperimenti di confronto sono partiti da un database azzerato.
- **Volume:** [`sql/volume-load.sql`](../infra/perf/sql/volume-load.sql), SQL a insiemi su un percorso diverso da quello dell'applicazione, come previsto dal piano. Contenuto:
  - **5.076.262 registrazioni** e 2.538.131 bonifici su 1.001 conti più i 102 di prima;
  - il conto `vol-whale` ha 1.999.985 accrediti e 20 addebiti, la distribuzione sbilanciata di DI-30;
  - è deterministico, e rifiuta di partire senza marcatura o con un backend collegato.

## 4. Metodo

- **Modello aperto** (`constant-arrival-rate`): le richieste partono a ritmo fisso anche se il server rallenta, quindi le latenze non soffrono di *coordinated omission*. Lo scenario NFR-P3 usa invece il modello chiuso richiesto dal requisito: 50 utenti virtuali senza pause.
- **Fasi:** riscaldamento, carico leggero, moderato, poi una fase breve di stress. Ogni esecuzione si ferma da sola se più dell'1 % delle risposte è inattesa.
- **Ogni risposta è classificata per significato:**
  - successo o replay;
  - rifiuto corretto (`INSUFFICIENT_FUNDS`, `IDEMPOTENCY_KEY_REUSED`);
  - rifiuto protettivo (`503` per pool o limite degli hash, `ACCOUNT_BUSY`);
  - difetto, cioè qualsiasi altra risposta.
- **Numeri esatti e stime, tenuti distinti:**
  - conteggi di k6 e differenze dei contatori Micrometer prima e dopo: esatti;
  - percentili lato server dai bucket degli istogrammi, interpolati come `histogram_quantile`: stime;
  - connessioni in uso e in attesa, campionate da Prometheus ogni 15 s: un picco più breve può sfuggire.
- **Dopo ogni scenario:**
  - [`sql/invariants.sql`](../infra/perf/sql/invariants.sql): 12 verifiche in uno snapshot `REPEATABLE READ`, le cinque della riconciliazione più saldo minimo, totali DEBIT/CREDIT, chiavi di idempotenza, duplicati per chiave, outbox e proiezione;
  - i conteggi di k6 confrontati con i bonifici nel database, per scenario;
  - la riconciliazione dell'applicazione al riavvio del backend;
  - le istruzioni più costose da `pg_stat_statements`.

## 5. Risultati

### 5.1 Tabella riassuntiva

Pool 10. Richieste al secondo ottenute; latenze dal client (k6), in ms. "Inattesi" sono le risposte che indicano un difetto. Tutti i `503` contati come protettivi sono attesi dal contratto (§10.3, ADR-0008).

| Scenario | Fase e carico offerto | Richieste/s | p50 | p95 | p99 | Inattesi | Rifiuti corretti o protettivi |
|---|---|---:|---:|---:|---:|---:|---|
| B bonifici indipendenti | riscaldamento, 5/s | 4,9 | 28 | 46 | 58 | 0 | — |
| | leggero, 25/s | 24,6 | 23 | 36 | 48 | 0 | — |
| | moderato, 100/s | 98,4 | 23 | 45 | 99 | 0 | — |
| | **NFR-P3: 50 VU, ciclo chiuso** | **270,6** | 169 | **264** | 351 | 0 | — |
| A letture (5 richieste per iterazione) | riscaldamento, 10 it/s | 48 | 6,3 | 10 | 22 | 0 | — |
| | leggero, 40 it/s | 197 | 5,2 | 9 | 12 | 0 | — |
| | moderato, 120 it/s | 589 | 5,0 | 164 | 643 | 0 | — |
| | stress, 300 it/s | 1.203 | 167 | 1.018 | 1.759 | 53 (`500`, ora `503`, §8) | — |
| A accessi | costante, 4/s | 4 | 62 | 192 | 972 | 0 | — |
| | raffica, 60/s | 55 | 75 | 193 | 348 | 0 | 118 `503` (limite degli hash) |
| C contesa | conto caldo in entrata, 50/s | 50 | 70 | 1.766 | 2.208 | 0 | — |
| | svuotamento di un conto da 100 €, 40/s | 33 | 141 | 2.161 | 2.683 | 0 | 501 `INSUFFICIENT_FUNDS` |
| | bonifici incrociati tra due conti, 20/s | 20 | 39 | 1.595 | 1.969 | 0 | — |
| | passanti, bonifici, 10/s | 9,9 | 38 | 1.563 | 1.979 | 0 | — |
| | passanti, letture, 10/s | 9,9 | 5,7 | 831 | 983 | 0 | — |
| | raffica sul conto caldo, 200/s | 162 | 3.912 | 4.220 | 4.553 | 0 | 3.277 `503` (pool) |
| | passanti durante la raffica, bonifici | 7,6 | 3.853 | 4.017 | 4.026 | 0 | 169 `503` su 266 |
| | passanti durante la raffica, letture | 7,6 | 1.967 | 2.011 | 2.018 | 0 | 32 `503` su 266 |
| D idempotenza | stessa chiave, 8 in parallelo, 5 chiavi/s | 39 | 46 | 141 | 225 | 0 | — (2.400 replay) |
| | stessa chiave, raffica, 25 chiavi/s | 186 | 73 | 1.287 | 1.594 | 0 | 1 `503` (pool) |
| | chiavi diverse, stesso contenuto | 9,9 | 35 | 108 | 188 | 0 | — |
| | chiave riusata con altro importo | 2,0 | 11 | 40 | 64 | 0 | 120 `IDEMPOTENCY_KEY_REUSED` |

Stato del database: B parte da un database azzerato, A segue un'esecuzione di B, C segue A, D segue C. C e D sono stati eseguiti con il backend già corretto per il `503` (§8).

### 5.2 Scenario B — bonifici indipendenti

50 coppie di conti disgiunte, 1,00 € per bonifico, assegnate a rotazione. Lato server, contatori esatti:

| Misura | Valore |
|---|---|
| Bonifici registrati / risposte `201` di k6 / bonifici nel database | 24.157 / 24.157 / 24.157 |
| Durata della registrazione, media (p95 stimato) | 19,0 ms (30,7 ms) |
| Attesa del lock del conto, media (p95 stimato) | 2,9 ms (4,9 ms) |
| Attesa di una connessione dal pool, media | 43,0 ms |
| Possesso di una connessione, media | 14,5 ms |
| Timeout del pool | 0 |
| CPU media: JVM / PostgreSQL | 1,01 / 0,67 core |

A 50 utenti virtuali il collo di bottiglia è **il pool**: fino a 41 richieste in attesa nei campioni. La registrazione dura 19 ms, la risposta al client 169 ms.

Le istruzioni più costose sono tutte inserimenti e aggiornamenti da 0,06–0,19 ms di media (`pg_stat_statements`): nessuna query lenta, nessun N+1.

**Proiezione asincrona (NFR-P4).** Coda dell'outbox per fase, campionata da Prometheus:

| Fase | Massimo in coda | Evento più vecchio in attesa |
|---|---:|---:|
| 5–25 bonifici/s | 20 | ≤ 1 s |
| 100 bonifici/s | 539 | 5 s |
| 270 bonifici/s (pool saturo) | 10.473 | 39 s |

A fine carico la coda (16.189 consegne) si è svuotata in 134 s, a circa 120 consegne al secondo. Il worker è uno solo e sequenziale, e quando il pool è saturo aspetta la connessione come ogni richiesta (DI-23). NFR-P4 è rispettato fino a 100 bonifici al secondo, non a pool saturo.

### 5.3 Scenario A — letture e accessi

- **Letture:**
  - fino a circa 200 richieste al secondo, p95 sotto i 12 ms;
  - a 589 richieste al secondo il p50 resta 5 ms, ma il p95 sale a 164 ms: è il tempo di attesa del pool, 70 ms in media, a fronte di un possesso di 3 ms;
  - PostgreSQL esegue le query in 0,2–1,3 ms di media: le più costose sono il flusso di cassa (1,32 ms) e le spese per categoria (1,01 ms).
- **Accessi:**
  - 4 al secondo: p95 192 ms, che è il costo di Argon2id (19 MiB, 2 iterazioni);
  - raffica a 55 al secondo: 118 richieste rifiutate subito con `503`, come previsto dal limite di 4 hash simultanei;
  - nessun blocco per tentativi falliti: le password sono sempre corrette e il contatore conta solo i fallimenti.
- **Difetto trovato:** nella fase di stress, 53 richieste senza connessione entro 2 s hanno ricevuto `500 INTERNAL_ERROR` invece di `503` (§8).

### 5.4 Scenario C — contesa

- **Correttezza:**
  - svuotamento: **100** bonifici riusciti, 501 rifiutati per fondi insufficienti, saldo finale 0,00, nessun saldo negativo;
  - 1.800 bonifici incrociati tra due conti, **nessun deadlock**, grazie all'ordine fisso dei lock (ADR-0005);
  - i conteggi di k6 coincidono con il database per ogni sotto-scenario: 6.886 al conto caldo, 991 dei passanti, 1.800 incrociati, 100 di svuotamento.
- **Lock:**
  - attesa media 60 ms, p95 stimato 369 ms, p99 685 ms;
  - nessun `ACCOUNT_BUSY`: il timeout del pool (2 s) scatta prima del timeout del lock (3 s), quindi le richieste si accodano sul pool, non sul lock.
- **DI-23, il risultato principale:**
  - ogni bonifico verso il conto caldo tiene una connessione mentre aspetta il lock della riga;
  - a 50 al secondo il conto è già al limite (serializzato, circa 20 ms di possesso ciascuno) e i bonifici dei passanti arrivano a p95 1,6 s;
  - con la raffica il pool si esaurisce (3.481 timeout) e i passanti ricevono `503`: il 64 % dei bonifici e il 12 % delle letture.
  - **Un problema locale diventa generale**, come DI-23 temeva.
- **Ripresa:** finita la raffica, la coda dell'outbox (5.110) si è svuotata in 44 s.

Schermate dello stack `perf` su questo intervallo: [tecnico](performance/c-contention-tecnico.png), [operazioni](performance/c-contention-operazioni.png). Scenario B: [tecnico](performance/b-transfers-tecnico.png).

### 5.5 Esperimento: dimensione del pool

Stesso scenario, stesso stato iniziale (database azzerato), cambia solo `maximum-pool-size`:

| Misura | Pool 10 | Pool 20 |
|---|---:|---:|
| B, 50 VU: bonifici al secondo | 270,6 | 332,9 (+23 %) |
| B, 50 VU: p95 / p99 | 264 / 351 ms | 271 / 477 ms |
| B, 50 VU: CPU di PostgreSQL | 0,67 core | 1,27 core |
| C, passanti in fase normale: p95 bonifici / letture | 1.563 / 831 ms | 3.574 / 1.818 ms |
| C, passanti in fase normale: `503` | 0 | 36 |
| C, attesa del lock p95 (stima) | 369 ms | 1.059 ms |
| C, timeout del pool | 3.481 | 4.056 |
| C, svuotamento | 100 riusciti | 100 riusciti |

- **Conclusione:** un pool più grande dà più throughput quando i conti sono indipendenti, ma peggiora la coda di latenza (p99). Con un conto caldo **peggiora tutto**: più connessioni significano più transazioni ferme dentro PostgreSQL sullo stesso lock. **Il pool resta a 10.**
- Nella fase moderata di B con pool 20 ci sono stati stalli intermittenti, con p95 per secondo fino a 1,4 s. Non sono dovuti al pool, che a quel ritmo non era saturo, né a checkpoint di PostgreSQL. Non sono spiegati, e mostrano che una sola esecuzione per configurazione non basta per conclusioni fini.

### 5.6 Scenario D — idempotenza

| Verifica | Risultato |
|---|---|
| Chiavi inviate 9 volte (8 in parallelo, poi una dopo) | 1.045 chiavi → **1.045** bonifici nel database, 1.045 prime esecuzioni |
| Replay | 8.359, tutti `201` con `Idempotent-Replayed: true` e corpo **identico byte per byte** alla prima risposta |
| `409 IDEMPOTENCY_IN_PROGRESS` | 0: le richieste concorrenti aspettano il lock della chiave e poi ricevono il replay |
| Stessa chiave, importo diverso | 120 su 120 rifiutate con `422 IDEMPOTENCY_KEY_REUSED`; un solo bonifico per chiave |
| Chiavi diverse, stesso contenuto | 602 richieste → 602 bonifici (sono intenzioni diverse) |
| Doppi addebiti, bonifici senza chiave, bonifici rivendicati da due chiavi | 0, 0, 0 |

L'unica risposta non `201` è un `503` per il pool durante la raffica: il client la ritenta con la stessa chiave.

### 5.7 Volume, piani di esecuzione e costo del trigger

**Caricamento** di 2,5 milioni di bonifici in lotti da 250.000: 3 min 55 s in tutto.
- Per lotto: 16–27 s di inserimenti, poi 2,4–3,2 s di commit, che è il momento in cui il trigger differito INV-01 controlla ogni bonifico. **Il trigger costa circa l'11–13 % del caricamento, cioè circa 11 µs a bonifico.**
- Verifiche contabili su 5,08 milioni di registrazioni: tutte 0, in 40 s.
- Riconciliazione dell'applicazione: **`PASSED`**, 1.104 conti, 0 discrepanze, in 35,3 s.

**Piani** ([`sql/explain.sql`](../infra/perf/sql/explain.sql), le query dell'applicazione, `EXPLAIN (ANALYZE, BUFFERS)`):

| Query | Tempo | Blocchi letti (hit + read) | Esito |
|---|---:|---:|---|
| Conto caldo, prima pagina senza filtri | 0,94 ms | 153 | NFR-P1 |
| Conto caldo, pagina a metà (1 milione di movimenti più indietro) | 0,64 ms | 156 | NFR-P1 |
| Conto caldo, pagina più vecchia | 0,63 ms | 154 | NFR-P1 |
| Conto caldo, filtro comune (accrediti) | 0,35 ms | 153 | |
| Conto caldo, **filtro raro (addebiti: 20 sotto 2 milioni)** | **587 ms** | 89.273 | DI-30 |
| Conto caldo, **periodo remoto** (prima settimana) | **632 ms** | 88.414 | DI-30 |
| Conto caldo, **periodo vuoto** | **448 ms** | 72.522 | DI-30 |
| Conto ordinario, filtro raro | 1,0 ms | 267 | |
| Analisi, spese del mese, conto caldo | 7,5 ms | 852 | NFR-P2 |
| Analisi, flusso di 6 mesi, conto caldo (circa 500.000 righe) | 214 ms | 18.787 | NFR-P2 |
| Analisi, spese del mese / flusso di 6 mesi, conto ordinario | 0,2 / 3,3 ms | 30 / 655 | NFR-P2 |

- **NFR-P1 è confermato:** il costo della pagina non dipende dalla profondità. **NFR-P2 è confermato:** le analisi leggono solo le righe dell'utente nel periodo, con l'indice `(user_id, booked_on)`; il costo cresce con quelle righe.
- **DI-30, misurato:**
  - con un filtro raro o un periodo lontano dal presente, l'indice `(account_id, account_seq)` costringe a scorrere all'indietro tutta la storia del conto;
  - esperimento sul solo database di carico: l'indice candidato `(account_id, direction, account_seq)` porta il filtro raro **da 587 ms a 0,57 ms** (146 blocchi) e lascia invariato il piano senza filtri;
  - costa però 241 MB, contro i 349 dell'indice esistente, e un inserimento in più per registrazione, il cui costo non è misurato. L'indice è stato rimosso: è una proposta per DI-30.
  - Per il periodo resta la direzione già approvata: tradurre le date in un intervallo di progressivi.

### 5.8 Virtual threads, memoria e avvio

- **Pinning:** Java Flight Recorder (impostazioni `profile`, soglia 20 ms) **non ha registrato nessun evento `jdk.VirtualThreadPinned`** in 899 s di registrazione: scenari A, C e D, accessi Argon2 compresi, più lo smaltimento dell'outbox. Lo scenario B è stato eseguito in un processo la cui registrazione non è stata salvata.
- **Pause GC (G1):**
  - 1,29 s su 482 s, mediana 1,9 ms;
  - 0,81 s su 417 s, mediana 3,0 ms.
  - Non spiegano le code di latenza.
- **Memoria:** heap usato tra 97 e 344 MiB a fine scenario, nessun limite impostato. PostgreSQL ha avuto un picco di 480 MiB nel container.
- **Avvio con volume:** il backfill della proiezione (DI-27) rilegge l'intero ledger a ogni avvio, a circa **1.190 registrazioni al secondo**.
  - A 5 milioni sono circa **71 minuti**, durante i quali l'applicazione non è pronta: la readiness arriva dopo gli `ApplicationRunner`.
  - Il codice lo dichiarava già un limite da sostituire con una watermark in M10. La misura lo conferma; la watermark non è implementata.
  - Per misurare la riconciliazione il backend è stato avviato con `bankingsim.analytics.backfill-on-startup=false`.

## 6. Prove delle invarianti contabili

Dopo ogni esecuzione (B, A, C, D, B e C con pool 20, volume): **0 violazioni** su tutte le verifiche di [`sql/invariants.sql`](../infra/perf/sql/invariants.sql).

| Verifica | Che cosa esclude |
|---|---|
| INV-03 saldo = somma con segno delle registrazioni | saldi alterati fuori dal ledger |
| INV-05 progressivo e saldo = ultima registrazione; catena 1, 2, 3… con saldo progressivo | buchi, doppioni, saldi intermedi sbagliati |
| INV-01 un DEBIT e un CREDIT coerenti per bonifico | registrazioni a metà o sbilanciate |
| INV-02 somma dei saldi per valuta = 0 | denaro creato o distrutto |
| INV-04 nessun conto cliente sotto il minimo | saldo negativo non autorizzato, double spending |
| Totale DEBIT = totale CREDIT | sbilanciamento globale |
| Ogni bonifico web ha la sua chiave; nessun bonifico rivendicato da due chiavi | esecuzioni fuori dall'idempotenza |
| Un solo bonifico per chiave negli scenari D | doppie esecuzioni della stessa chiave |
| Nessuna consegna `DEAD`, nessuna registrazione assente dalla proiezione | eventi persi o falliti |

La riconciliazione dell'applicazione (`ReconciliationService`, all'avvio del backend) ha dato `PASSED` dopo B, dopo C e D, e sul volume. I conteggi dei `201` di k6 coincidono con i bonifici nel database per ogni scenario.

## 7. Problemi individuati

| # | Problema | Evidenza | Stato |
|---|---|---|---|
| 1 | **Contesa sul pool (DI-23)**: le transazioni in coda sul lock di un conto caldo tengono le connessioni e fanno attendere o fallire richieste su conti indipendenti | C: passanti p95 1,6 s a 50/s; `503` sul 64 % dei bonifici e sul 12 % delle letture dei passanti durante la raffica; pool 20 peggiora | Aperto. Da decidere: limite di concorrenza delle scritture (direzione approvata), limite di attesa per conto, pool separato per i lavori di fondo |
| 2 | **Timeout del pool restituito come `500`** invece di `503` con `Retry-After` | A: 53 `500 INTERNAL_ERROR` con `CannotCreateTransactionException` ← `SQLTransientConnectionException` | **Corretto** (§8) |
| 3 | **Filtri rari e periodi remoti dell'estratto** (DI-30) | 0,45–0,63 s e 72–89 mila blocchi sul conto con 2 milioni di movimenti | Proposta misurata (indice per direzione); costo in scrittura da misurare |
| 4 | **Backfill a ogni avvio** proporzionale al ledger | 1.190 registrazioni/s, circa 71 min a 5 milioni, readiness bloccata | Aperto: watermark |
| 5 | **Proiezione in ritardo a pool saturo** (NFR-P4) | 39 s di ritardo e oltre 10 mila consegne in coda a 270 bonifici/s; smaltimento a circa 120/s | Legato al n. 1: worker con connessioni proprie (DI-23) |
| 6 | Code di latenza delle letture a circa 600 richieste/s | p95 164 ms con p50 5 ms; attesa media del pool 70 ms | Effetto del pool da 10 e dell'ambiente; nessuna query lenta |

Nessun N+1 rilevato: per ogni richiesta il numero di istruzioni è fisso (`pg_stat_statements`: chiamate proporzionali alle richieste).

## 8. Ottimizzazioni effettuate, con misure prima e dopo

| Modifica | Prima | Dopo |
|---|---|---|
| **`503` per il pool esaurito** (`ProblemDetailsHandler`): se la catena delle cause contiene `SQLTransientConnectionException`, cioè il timeout di HikariCP, la risposta è `503 SERVICE_UNAVAILABLE` con `Retry-After: 1`. Un database che rifiuta le connessioni resta `500`. Test: `ProblemDetailsHandlerTest`, 2 nuovi casi. | A, stress: 53 timeout del pool → 53 `500` | C: 3.478 risposte `503` (3.277 sul conto caldo, 201 ai passanti), **0 `500`** nel log; gli altri 3 timeout del pool non erano richieste HTTP. Il client ritenta con la stessa chiave (API §8.4) |
| Pool 10 → 20 | vedi [§5.5](#55-esperimento-dimensione-del-pool) | Non adottato: peggiora la contesa |
| Indice `(account_id, direction, account_seq)` | 587 ms | 0,57 ms, solo come esperimento, rimosso: costo in scrittura non misurato |

Nessun indice né lock è stato cambiato nell'applicazione: l'unico problema di query misurato (DI-30) richiede prima la misura del costo in scrittura. Nessuna invariante contabile è stata toccata.

## 9. Decisioni sui requisiti

- **NFR-P3** (p95 di `POST /transfers` sotto 300 ms con 50 VU): **confermato come soglia provvisoria**. Misurato 264 ms (pool 10) e 271 ms (pool 20) in questo ambiente, quindi il margine è piccolo. La soglia vale per bonifici su conti indipendenti; con un conto caldo il p95 supera il secondo già a 50 bonifici al secondo verso quel conto (§5.4).
- **NFR-P1:** confermato per l'estratto senza filtri; per i filtri resta un obiettivo (DI-30).
- **NFR-P2:** confermato: le analisi leggono solo le righe dell'utente nel periodo.
- **NFR-P4:** confermato fino a 100 bonifici al secondo (evento più vecchio ≤ 5 s); non rispettato a pool saturo (§5.2).

## 10. Che cosa manca per chiudere M10

- DI-23: scegliere e implementare il limite di concorrenza delle scritture o il limite per conto, il worker con connessioni proprie, e rimisurare C.
- DI-30: misurare il costo in scrittura dell'indice per direzione e decidere; implementare la traduzione del periodo in progressivi.
- Backfill con watermark (DI-27) e rimisura dell'avvio sul volume.
- Più esecuzioni per configurazione, per stimare la varianza; esperimento sui tempi massimi (lock 3 s, pool 2 s).
- Java Flight Recorder anche sullo scenario B; piani generici delle istruzioni preparate (dopo 5 esecuzioni JDBC usa il piano generico, che con dati sbilanciati può differire da quello misurato qui).
- Decisioni sui punti della sezione 14 del [modello di dominio](DOMAIN_MODEL.md) e aggiornamento degli ADR (0003, 0005, 0009).
- Il caricatore di volume è SQL (`infra/perf`), non una classe del modulo `simulation` come diceva il piano. Scrive transfer, registrazioni, conti e proiezione, ma non eventi, audit e chiavi.

## 11. Come rieseguire

Istruzioni complete in [`infra/perf/README.md`](../infra/perf/README.md). In breve:

```bash
docker compose -f infra/perf/compose.yaml up -d --wait         # database di carico, marcato
infra/perf/run-perf-backend.sh                                 # backend "perf" su 8083 (gestione 8093)
K6=<percorso di k6> infra/perf/run-scenario.sh b-transfers     # poi a-reads, c-contention, d-idempotency
# volume: fermare il backend perf, poi
docker exec -i bankingsim-perf-perf-db-1 psql -U postgres -d bankingsim -v transfers=2500000 -v batch=250000 < infra/perf/sql/volume-load.sql
docker exec -i bankingsim-perf-perf-db-1 psql -U postgres -d bankingsim < infra/perf/sql/explain.sql
docker compose -f infra/perf/compose.yaml down -v              # cancella solo i dati di carico
```

Per l'esperimento sul pool: `SPRING_DATASOURCE_HIKARI_MAXIMUMPOOLSIZE=20 infra/perf/run-perf-backend.sh`, su un database azzerato. Per avviare il backend sul volume senza il backfill: `BANKINGSIM_ANALYTICS_BACKFILLONSTARTUP=false`.

I risultati grezzi di ogni esecuzione restano in `infra/perf/results/` (non versionato): CSV di k6, contatori prima e dopo, istruzioni costose, verifiche e tabelle generate da `infra/perf/analyse.mjs`.
