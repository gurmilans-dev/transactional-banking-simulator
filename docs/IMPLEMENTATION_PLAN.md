# Transactional Banking Simulator — Implementation Plan

> **Stato:** bozza 1.1 · Rivista dopo la revisione indipendente della Fase 0.
>
> **Documenti collegati:** [Requisiti](PRODUCT_REQUIREMENTS.md) · [Architettura](SOFTWARE_ARCHITECTURE.md) · [Modello di dominio](DOMAIN_MODEL.md) · [Specifica API](API_SPECIFICATION.md) · [Questioni di progettazione](DESIGN_ISSUES.md) · [ADR](adr/README.md)

## Stato attuale

Che cosa è implementato e verificato da test eseguiti, milestone per milestone. "Parziale" elenca che cosa manca; nessuna milestone parziale è dichiarata conclusa.

| Milestone | Stato | Implementato | Manca |
|---|---|---|---|
| M0–M4 | Completa | Fondamenta, ledger, identità, API, frontend e demo; frontend poi ridisegnato | — |
| M5 | Parziale | FR-ID-04, FR-ID-06, FR-ID-07, FR-ID-08; audit sincrono (`V5`) e audit dei `404` (DI-20); verifica corrente (DI-19) sugli endpoint esistenti; matrice degli endpoint; Web Locks (DI-18 in parte) | nginx, limiti di frequenza, header di sicurezza, immagini Docker, Compose applicativo, controllo OpenAPI in CI, Playwright attraverso nginx |
| M6 | Parziale (nucleo) | Outbox (`V6`), worker secondo DI-21, `TransferPosted` v1 (DI-22) | Notifiche, RC-16 con arresto reale, pulizia delle consegne, monitor |
| M7 | Non iniziata | — | Sezione operativa, lavori durevoli (DI-24), storni |
| M8 | Livello 1 quasi completo | Proiezione (`V7`), spese per categoria, entrate e uscite per mese, ricostruzione e backfill, generatore di storico, pagina di analisi | Ricostruzione come lavoro durevole (DI-24); storni reali (M7); livello 2: budget e avvisi |
| M9 | Parziale (quasi completa) | Metriche di §12.2 con `MetricsIT` (incremento dopo il commit, nessun identificativo nello scrape, serie pre-registrate); pool HikariCP, HTTP e JVM; Actuator su porta di gestione 8091 legata a 127.0.0.1, solo `health` e `prometheus`; liveness e readiness; log JSON e arresto ordinato; Prometheus e Grafana con profilo Compose `observability` e due dashboard versionate, verificate con traffico reale | Test di readiness con database spento; metriche del semaforo di scrittura (DI-23: il semaforo non esiste); dashboard con il simulatore continuo (FR-SI, non implementato); alert |
| M10 | Parziale | Ambiente di carico isolato e marcato (DI-31: `infra/perf`, `PerfSeed`, `PerfDatabaseGuardIT`); scenari k6 A–D con verifiche contabili dopo ogni esecuzione; caricatore di volume SQL (5,08 milioni di registrazioni) con costo del trigger; piani `EXPLAIN` dell'estratto e delle analisi; esperimento sul pool; JFR senza pinning; `503` per il pool esaurito; [rapporto di misura](PERFORMANCE_REPORT.md) | DI-23 (limite delle scritture o per conto, worker con connessioni proprie); indice per direzione e periodo in progressivi (DI-30); backfill con watermark; ripetizioni per la varianza; JFR su B; decisioni del Dominio §14 e aggiornamento degli ADR |
| M11 | Non iniziata | — | Rifinitura |

## 1. Organizzazione del lavoro

Il progetto serve anche a imparare i meccanismi su cui si regge: Java, Spring Boot, JPA, Hibernate, Flyway, PostgreSQL. Per questo una milestone non è finita quando i test passano: è finita quando è chiaro perché passano e che cosa li farebbe fallire.

### 1.1 Ciclo di una milestone

1. **Prerequisiti di progettazione.** Le questioni del [registro](DESIGN_ISSUES.md) con gate in questa milestone devono essere decise prima di iniziare.
2. **Piano breve.** File che verranno toccati, ordine dei passi, punti delicati.
3. **Implementazione a piccoli passi.** Ogni passo ha i suoi test verdi e un commit.
4. **Analisi** dei meccanismi chiave, sul codice appena scritto.
5. **Esperimenti.** Modifiche deliberate che rompono qualcosa, per vedere il meccanismo fallire. Si annullano subito dopo.
6. **Chiusura.** Verifica dei criteri di completamento, aggiornamento di documenti, registro delle questioni e ADR.

### 1.2 Convenzioni

- **Branch:** uno per milestone (`m1-ledger`), unito in `main` quando i criteri sono soddisfatti. Tag `demo-core` per la demo del nucleo e `v1.0.0` per la release.
- **Commit:** piccoli, in formato Conventional Commits (`feat(ledger): …`, `test(ledger): …`, `docs: …`), in inglese.
- **Migrazioni Flyway:** una sola sequenza di versioni (`V1__`, `V2__`, …), file raggruppati per modulo. Una migrazione già unita in `main` non si modifica mai: si aggiunge una migrazione nuova.
- **ADR:** dal primo commit di implementazione, un ADR accettato non si riscrive. Se una decisione cambia in modo sostanziale, un nuovo ADR sostituisce il precedente.
- **Percorsi abbreviati** usati in questo documento:

| Abbreviazione | Percorso |
|---|---|
| `…/` | `backend/src/main/java/io/github/gurmilansdev/bankingsim/` |
| `test/…/` | `backend/src/test/java/io/github/gurmilansdev/bankingsim/` |
| `db/` | `backend/src/main/resources/db/migration/` |
| `fe/` | `frontend/src/` |

### 1.3 Definizione di "completato"

Vale per ogni milestone, in aggiunta ai criteri specifici.

- `./mvnw verify` verde: unità, integrazione, vincoli del database, concorrenza, architettura.
- Frontend (quando toccato): lint, type-check, test e build verdi.
- Il database si crea da zero con le sole migrazioni.
- I test di concorrenza della milestone forzano l'interleaving pericoloso (sezione 9 del [modello di dominio](DOMAIN_MODEL.md#9-catalogo-delle-race-condition)) e vengono anche ripetuti senza fallimenti.
- I criteri di accettazione della milestone sono automatizzati, oppure verificati a mano con una procedura scritta quando l'automazione non è ragionevole.
- Le questioni del registro con gate in questa milestone sono risolte (implementate e verificate) oppure rinviate con motivazione scritta.
- Documenti e ADR sono aggiornati se una decisione è cambiata.
- Nessun segreto nel repository.

## 2. Panoramica

### 2.1 Fasi e livelli

- **Fase 1, demo del nucleo (M0–M4).** È una milestone indipendente, con criteri di accettazione propri (sezione 4) e il tag `demo-core`.
- **Livello 1 della v1 (M5–M11).** È l'impegno della release.
- **Livello 2.** Estensioni da fare se la velocità osservata lo consente, in un ordine fissato (sezione 6). Il margine del piano è fatto di funzionalità rinviabili, non di verifiche sacrificabili.

| Fase | Milestone | Contenuto |
|---|---|---|
| 1 | [M0](#m0--fondamenta) | Fondamenta |
| 1 | [M1](#m1--motore-del-ledger) | Motore del ledger |
| 1 | [M2](#m2--identità-e-sessioni) | Identità e sessioni |
| 1 | [M3](#m3--api-di-conti-bonifici-e-idempotenza) | API di conti, bonifici e idempotenza |
| 1 | [M4](#m4--frontend-minimo-e-demo) | Frontend minimo e demo |
| ★ | **Demo del nucleo** | Sezione 4 |
| L1 | [M5](#m5--sicurezza-avanzata-audit-e-nginx) | Sicurezza avanzata, audit e nginx |
| L1 | [M6](#m6--outbox-e-notifiche) | Outbox e notifiche |
| L1 | [M7](#m7--operatività-essenziale-e-lavori-in-background) | Operatività essenziale e lavori in background |
| L1 | [M8](#m8--analytics-e-simulatore) | Analytics e simulatore |
| L1 | [M9](#m9--osservabilità) | Osservabilità |
| L1 | [M10](#m10--volume-e-carico) | Volume e carico |
| L1 | [M11](#m11--rifinitura) | Rifinitura |
| L2 | — | Estensioni, in ordine di priorità |

```mermaid
flowchart LR
    M0 --> M1
    M0 --> M2
    M1 --> M3
    M2 --> M3
    M3 --> M4
    M4 --> M5
    M1 --> M6
    M5 --> M7
    M6 --> M7
    M3 --> M8
    M6 --> M8
    M7 --> M9
    M8 --> M9
    M9 --> M10
    M10 --> M11
```

**Perché quest'ordine.**

1. **Il ledger viene prima dell'API.** La correttezza del denaro si costruisce e si dimostra senza HTTP di mezzo, dove i test sono più semplici e i fallimenti più leggibili.
2. **L'identità viene prima dell'API dei conti.** Il controllo di proprietà richiede un utente autenticato.
3. **La demo è una fetta verticale.** Deve funzionare dall'interfaccia al database, non essere un insieme di parti separate.
4. **nginx e la sicurezza avanzata vengono subito dopo la demo** (M5): il rinnovo tra più schede e i cookie vanno provati nel browser attraverso il proxy.
5. **L'audit precede la sezione operativa.** Un'azione dell'operatore senza traccia non è accettabile, nemmeno per un giorno.
6. **L'outbox precede analytics e notifiche**, che ne sono i consumatori.
7. **L'osservabilità precede le misure di carico.** Un test di carico senza metriche dice che qualcosa è lento, non perché.
8. **Le estensioni stanno in fondo**, così ciò che si rinvia è una funzionalità e non una verifica.

### 2.2 Punti di controllo

| Quando | Condizione attesa | Se non è soddisfatta |
|---|---|---|
| Fine di M0 | Testcontainers funziona su questa macchina. | Si sistema l'ambiente prima di proseguire: nessun lavoro sul dominio senza test su PostgreSQL reale. |
| Fine di M1 | Test del ledger e vincoli del database completi e verdi. | La demo aspetta. Non si tagliano i test del ledger né i vincoli del database. |
| Fine di M4 | Demo del nucleo superata (sezione 4). | Se non lo è, si rivede il perimetro del livello 1, a partire da M11 e dall'interfaccia di M7. |
| Dopo la demo | Revisione del perimetro di M5–M11 alla luce di M0–M4. | Aggiornamento del piano e del livello 2. |
| Fine di M8 | Analytics di livello 1 complete. | Decisione definitiva sul livello 2 e sulla dimensione del caricamento di M10. |

## 3. Milestone

### M0 — Fondamenta

**Obiettivo.** Un repository che compila, testa e si avvia, con le convenzioni trasversali già pronte, così che ogni milestone successiva aggiunga solo dominio.

**Prerequisiti di progettazione.** [DI-06](DESIGN_ISSUES.md#risolte-nella-documentazione-della-fase-0) (nessuna chiave esterna tra schemi), DI-07 (interfacce con nome di Spring Modulith), DI-32 (strategia di test).

**Funzionalità.**

- Progetto Maven generato da Spring Initializr (Spring Boot 4.1.x, Java 21), con wrapper `mvnw`. Dipendenze iniziali: web, validation, data-jpa, security, oauth2-resource-server, actuator, flyway, driver PostgreSQL, Testcontainers, Spring Modulith.
- `.gitattributes` che normalizza i fine riga (lo script `mvnw` deve restare con LF).
- Docker Compose con PostgreSQL per lo sviluppo; script di inizializzazione che crea gli utenti `bankingsim_owner` e `bankingsim_app`.
- Migrazione `V1`: schemi dei moduli, di proprietà di `bankingsim_owner`, con `USAGE` per `bankingsim_app`. I privilegi sugli oggetti si concedono con `GRANT` espliciti nella migrazione che li crea.
- Package dei moduli; `@NamedInterface` sui sotto-package esposti di `platform`; test di architettura attivo.
- Formato degli errori: `ProblemDetail`, gestore globale delle eccezioni, enumerazione dei codici applicativi.
- Filtro `X-Request-Id` che popola il contesto di log; log JSON.
- `Clock` come bean; profili `local`, `test`, `demo`.
- Base comune per i test di integrazione: un container PostgreSQL condiviso; l'applicazione si collega come `bankingsim_app` e Flyway come `bankingsim_owner`, con credenziali configurate esplicitamente.
- Utilità di test per gli interleaving forzati: una connessione del test che tiene un lock e un'attesa che osserva `pg_stat_activity`.
- Test che verifica l'assenza di chiavi esterne tra schemi.
- Catena di sicurezza provvisoria che nega tutto tranne la sonda di salute.
- CI con GitHub Actions per il backend (verde quando il repository sarà pubblicato).
- Verifica della compatibilità con Spring Boot 4.1 delle librerie esterne al BOM (springdoc, Spring Modulith) e decisione sui ripieghi.

Lo scaffold del frontend è spostato in M4, dove serve.

**Dipendenze.** Nessuna.

**File e moduli.** `backend/pom.xml`, `mvnw`, `.gitattributes`, `application.yml` e varianti per profilo, `…/BankingSimulatorApplication.java`, `…/platform/` (`web`, `time`, `security` con `package-info.java`), `db/V1__create_schemas.sql`, `test/…/ModularityTest.java`, `test/…/support/` (base dei test di integrazione, utilità di interleaving), `infra/compose.yaml`, `infra/postgres/init/`, `.github/workflows/ci.yml`, `.gitignore`, `.editorconfig`, `README.md`.

**Concetti Java e Spring.**

- **Maven:** ciclo di vita (`validate` → `compile` → `test` → `package` → `verify`), scope delle dipendenze, BOM e `dependencyManagement`. È l'equivalente di `package.json` con versioni bloccate o del Central Package Management di NuGet.
- **Starter e auto-configurazione:** come Spring decide quali bean creare (`@ConditionalOnClass`, `@ConditionalOnMissingBean`) e come leggerne il rapporto. È l'equivalente dei metodi `AddXxx` di ASP.NET Core, ma attivati dalla presenza di una libreria invece che da una chiamata esplicita.
- **`ApplicationContext`:** bean, scansione dei componenti, ciclo di vita, scope singleton.
- **Configurazione:** profili, ordine di precedenza delle proprietà, `@ConfigurationProperties` con record (l'equivalente di `IOptions<T>`).
- **Flyway** con credenziali separate da quelle dell'applicazione; privilegi di PostgreSQL concessi con `GRANT` espliciti in ogni migrazione (`ALTER DEFAULT PRIVILEGES` come alternativa da conoscere).
- **Spring Modulith:** moduli applicativi, package interni, interfacce con nome.
- **Filtri servlet** e contesto di log (MDC), l'equivalente di un middleware.
- **Jackson 3**, usato da Spring Boot 4: i package cambiano rispetto a molte guide ancora in circolazione.

**Test.**

- Avvio del contesto applicativo.
- Test di architettura (Spring Modulith); un uso deliberato di una classe interna di `platform` lo fa fallire.
- Migrazioni applicate su database vuoto; nessuna chiave esterna tra schemi.
- L'utente applicativo non ha privilegi da proprietario (prova che la configurazione dei test è corretta).
- Una richiesta a una rotta inesistente produce un errore nel formato standard con `requestId`.
- L'header `X-Request-Id` ricevuto viene restituito nella risposta.

**Criteri di completamento.**

- `./mvnw verify` verde in locale.
- `docker compose up -d db` avvia il database; l'applicazione si avvia con il profilo `local`.
- La decisione sulle librerie esterne al BOM è registrata (nell'ADR interessato, se c'è un ripiego).

**Rischi.**

- Librerie non ancora allineate a Spring Boot 4.1. Ripiego: ArchUnit per i confini; documento OpenAPI scritto a mano.
- Testcontainers con Docker Desktop su Windows e con la versione di Docker Engine installata (29.x): la compatibilità va verificata nella prima ora.
- Con `@ServiceConnection` l'applicazione di test si collegherebbe come superutente del container, e i test sui privilegi passerebbero per il motivo sbagliato.

**Esperimenti.**

- Avviare con `--debug` e leggere il rapporto dell'auto-configurazione: perché esiste un `DataSource` che nessuno ha dichiarato?
- Togliere il driver PostgreSQL dalle dipendenze e leggere l'errore di avvio.
- Togliere `@NamedInterface` da un sotto-package di `platform` e vedere fallire il test di architettura.

### M1 — Motore del ledger

**Obiettivo.** Il nucleo contabile, corretto sotto concorrenza e protetto dal database, prima di qualsiasi API.

**Prerequisiti di progettazione.** DI-01 (partita doppia nel database), DI-02 (colonne immutabili), DI-03 (conti di sistema beneficiari), DI-04 (letture scalari prima del lock), DI-05 (gerarchia dei tempi). Tutte risolte nella documentazione.

**Funzionalità.**

- `Money` e numero di conto (`AccountNumber`) con cifre di controllo mod 97.
- Entità `Account`, `Transfer`, `LedgerEntry`. Le operazioni `debit` e `credit` applicano le invarianti; le colonne immutabili sono `updatable = false`.
- Migrazione `V2` del ledger:
  - tabelle e vincoli `CHECK`;
  - univocità `(id, currency)` sui conti e chiavi esterne composte da `transfer` e `ledger_entry`;
  - *constraint trigger* differito `transfer_balanced`;
  - privilegi di sola aggiunta su `transfer` e `ledger_entry`, e privilegi per colonna su `account`;
  - conto di sistema `WORLD` con `accepts_customer_transfers = false`.
- API interna del modulo (`LedgerPostingApi`) per registrare `TRANSFER`, `DEPOSIT` e `WITHDRAWAL`, con una precondizione facoltativa sul progressivo del conto (usata dal seed in M4 e dal simulatore in M8).
- Flusso della [sezione 6.3 del modello di dominio](DOMAIN_MODEL.md#63-registrazione-di-un-trasferimento): risoluzione con proiezioni; un solo componente che decide l'ordine dei lock; lock con istruzioni distinte; controlli sotto lock.
- Scelta e verifica del meccanismo che impone i tempi massimi della transazione (sezione 10.3 dell'[architettura](SOFTWARE_ARCHITECTURE.md#103-tempi-massimi)).
- Riconciliazione con i quattro controlli, in `REPEATABLE READ`, con esito `FAILED` ed elenco degli scostamenti.
- Generazione degli UUID versione 7.
- Eccezioni di dominio collegate ai codici di errore.

I passi di idempotenza, audit ed evento del flusso si aggiungono in M3, M5 e M6.

**Dipendenze.** M0.

**File e moduli.** `…/shared/Money.java`, `…/ledger/LedgerPostingApi.java` (pubblico), `…/ledger/domain/` (entità, `AccountNumber`, stati, eccezioni), `…/ledger/application/` (servizio di registrazione, ordinamento dei lock, riconciliazione), `…/ledger/persistence/` (repository con lock, proiezioni, query di riconciliazione), `db/V2__ledger.sql`, `test/…/ledger/`.

**Concetti Java, Spring, JPA, Hibernate, Flyway e PostgreSQL.**

- **Entità JPA e ciclo di vita:** transient, managed, detached. Il **persistence context** e il **dirty checking** corrispondono a `DbContext` e al change tracker di EF Core. Il `flush` e l'ordine delle istruzioni SQL.
- **Mappa di identità del persistence context:** perché una query con lock restituisce un'istanza già caricata senza ricaricarne lo stato, e perché le letture preliminari usano proiezioni.
- **Proiezioni di Spring Data** (record o interfacce) contro entità.
- **`updatable = false`** e perché Hibernate, per impostazione predefinita, aggiorna tutte le colonne di un'entità modificata; `@DynamicUpdate` come alternativa.
- **`@Transactional` come proxy AOP.** Perché una chiamata interna alla stessa classe non apre una transazione. Perché per impostazione predefinita il rollback avviene solo per eccezioni non controllate, non per quelle controllate: è una differenza importante rispetto a `TransactionScope` in .NET.
- **Propagazione** delle transazioni (`REQUIRED`, `REQUIRES_NEW`, `MANDATORY`).
- **`@Lock(PESSIMISTIC_WRITE)`** e l'SQL che Hibernate genera davvero.
- **PostgreSQL:** `READ COMMITTED` e la rilettura della riga dopo l'attesa di un lock; `REPEATABLE READ` come fotografia coerente; vincoli differibili e *constraint trigger*; chiavi esterne composte; privilegi per colonna; `lock_timeout`, `statement_timeout`, `transaction_timeout`.
- **Flyway:** migrazioni versionate, checksum, perché una migrazione applicata non si modifica.
- **Record e value object;** `equals` e `hashCode` sulle entità.
- **Sequenze e inserimenti a gruppi** in Hibernate.
- **Test concorrenti:** interleaving forzati con lock tenuti dal test; `ExecutorService` con virtual threads e `CountDownLatch` per le ripetizioni.

**Test.**

- **Unità:** `Money` (scala, overflow, valute diverse), cifre di controllo del numero di conto.
- **Integrazione:** trasferimento base; fondi insufficienti senza alcuna modifica; errore iniettato a metà transazione con rollback completo (NFR-C1); importi e conti non validi; bonifico verso `WORLD` respinto (INV-18).
- **Vincoli del database**, con l'utente applicativo e commit reale:
  - trasferimento senza accredito, accredito con importo diverso, addebito su un conto diverso dall'ordinante: il commit fallisce (INV-01, NFR-C6);
  - trasferimento in valuta diversa da quella di un conto: rifiutato dalla chiave esterna composta (INV-07);
  - `UPDATE` e `DELETE` su `transfer` e `ledger_entry` falliscono (INV-06);
  - `UPDATE` di valuta, intestatario o numero di un conto fallisce (INV-19).
- **Concorrenza**, con riconciliazione alla fine di ognuno: doppia spesa (RC-01), bonifici incrociati (RC-02), conto caricato prima del lock (RC-03).
- **Tempi massimi:** lock tenuto dal test oltre il limite → `ACCOUNT_BUSY` entro il tempo previsto; transazione oltre la durata massima → rollback senza effetti.
- **Riconciliazione:** saldi di due conti alterati di +x/−x dall'utente proprietario → esito `FAILED` con i due scostamenti.

**Criteri di completamento.**

- Tutti i test sopra sono verdi, anche in esecuzioni ripetute.
- L'SQL emesso per il lock, il meccanismo dei tempi massimi e l'ordine degli `INSERT` rispetto alle chiavi esterne sono osservati e registrati nelle note di implementazione di [ADR-0005](adr/0005-lock-pessimistico-ordinato.md) e [ADR-0003](adr/0003-ledger-partita-doppia.md).
- La riconciliazione dà esito `PASSED` dopo ogni test di concorrenza.

**Rischi.**

- Hibernate inserisce le registrazioni prima del trasferimento e viola la chiave esterna non differita. Ripiego: chiave esterna differibile, oppure ordinamento degli inserimenti.
- Comportamento di Hibernate con lock e tempi di attesa diverso dal previsto. Ripiego: `SET LOCAL` in SQL esplicito.
- Tempo speso a perfezionare il modello. Contromisura: il modello è già fissato nel modello di dominio; si implementa quello.

**Esperimenti.**

- Togliere il lock e rieseguire RC-01 come semplice test parallelo: fallisce, ma **non sempre**. Poi con l'interleaving forzato: fallisce **sempre**. È la ragione per cui i test di concorrenza forzano l'ordine.
- Invertire l'ordine dei lock in un solo percorso e provocare un deadlock; leggere l'errore `40P01` nel log di PostgreSQL.
- Caricare il conto come entità prima del lock e vedere il saldo vecchio usato nel controllo.
- Inserire da `psql`, come utente applicativo, un trasferimento con una sola registrazione: l'`INSERT` riesce, il `COMMIT` fallisce. È il comportamento di un vincolo differito.
- Togliere `updatable = false` da una colonna e vedere l'`UPDATE` di Hibernate rifiutato dal database.
- Chiamare il metodo transazionale tramite `this` e verificare che non si apra alcuna transazione.
- Lanciare un'eccezione controllata dentro una transazione e verificare che i dati restano scritti.

### M2 — Identità e sessioni

**Obiettivo.** Utenti autenticati con token dal profilo verificato e sessioni revocabili in modo atomico; tutto il resto negato.

**Prerequisiti di progettazione.** DI-12 (profilo JWT), DI-13 (esiti di sicurezza confermati), DI-14 (famiglie e versione di sicurezza), DI-15 (limite agli hash).

**Funzionalità.**

- FR-ID-01, FR-ID-02, FR-ID-03, FR-ID-05: registrazione, accesso, rinnovo con rotazione, uscita. FR-ID-10: meccanismo di revoca atomica.
- Migrazione `V3`: `app_user` con `security_version`, `user_role`, `refresh_token_family`, `refresh_token`.
- Emissione dei JWT secondo il profilo di [ADR-0008](adr/0008-autenticazione-jwt-refresh-rotation.md) e loro validazione con il supporto resource server: solo RS256, `typ`, `iss`, `aud`, claim obbligatorie, tolleranza di 30 secondi.
- Chiavi per lo sviluppo generate da uno script in una cartella esclusa da git; nei test, generate in memoria per ogni contesto.
- Accesso: verifica Argon2id fuori transazione, limitata da un semaforo; poi, in transazione, `SELECT … FOR SHARE` sull'utente e controllo di hash, versione e stato.
- Rinnovo: `FOR SHARE` su famiglia e utente, consumo con `UPDATE` condizionale, successore nella stessa famiglia. Un token già consumato riceve `401 REFRESH_TOKEN_INVALID`; la tolleranza tra schede e il rilevamento del riuso arrivano in M5.
- Uscita: revoca della famiglia.
- Controllo di `Origin` su rinnovo e uscita; `Cache-Control: no-store` sulle risposte con token; cookie `HttpOnly`.
- Casi d'uso di autenticazione che restituiscono un risultato (`sealed interface`), introdotti con il contatore dei tentativi falliti, che si conferma anche quando la risposta è `401`. La politica di blocco arriva in M5.
- Astrazione `CurrentUser` in `platform`, usata dagli altri moduli per conoscere l'utente senza dipendere da Spring Security.
- Catena di sicurezza definitiva: senza stato, negazione predefinita, `401` nel formato standard.

**Dipendenze.** M0.

**File e moduli.** `…/identity/` (API pubblica, `web`, `application`, `domain`, `persistence`), `…/platform/security/` (configurazione della catena, validatori del token, `CurrentUser`, conversione dei ruoli), `db/V3__identity.sql`, `infra/scripts/generate-dev-keys`, `test/…/identity/`.

**Concetti Java e Spring.**

- **Architettura di Spring Security:** `DelegatingFilterProxy` → `FilterChainProxy` → `SecurityFilterChain`, e l'ordine dei filtri. È la pipeline di middleware di ASP.NET Core, ma con catene multiple selezionate per percorso.
- **`Authentication` e `SecurityContextHolder`:** l'utente corrente vive in un `ThreadLocal`, l'equivalente di `AsyncLocal<T>` o `AsyncLocalStorage`.
- **Resource server:** `JwtDecoder`, validatori del token (emittente, destinatario, tempo, tipo), conversione delle claim in autorità (`ROLE_…`); `JwtEncoder` per l'emissione.
- **`PasswordEncoder` delegante** e il prefisso `{argon2}` nell'hash.
- **`sealed interface` e `switch` con pattern matching** (Java 21): risultati chiusi dei casi d'uso, controllati dal compilatore. È l'equivalente delle unioni discriminate di TypeScript.
- **Concorrenza in Java:** `Semaphore` e perché, con i virtual threads, è preferibile a un blocco `synchronized`.
- **PostgreSQL:** `FOR SHARE` contro `FOR UPDATE` e il loro conflitto.
- **`ResponseCookie`**, politica di sessione senza stato, ragionamento sul CSRF; login a tempo costante.

**Test.**

- Registrazione → accesso → `GET /me`.
- Profilo del token: firma alterata, algoritmo diverso o `none`, `typ`, `iss` o `aud` errati, claim mancanti, token non ancora valido o scaduto → `401`.
- Il rinnovo ruota il token; il token precedente non vale più; uscita → famiglia revocata.
- Rinnovo contro revoca, con ordine forzato in entrambi i sensi (RC-23); accesso contro cambio di hash e versione simulato dal test (RC-24).
- Tentativo fallito: contatore incrementato e visibile da una nuova connessione, nonostante la risposta `401`; tentativi paralleli → contatore esatto (RC-12).
- Limite agli hash: accessi oltre il limite → `503` immediato.
- `Origin` assente, `null` o diverso → `403 ORIGIN_NOT_ALLOWED`; `Cache-Control: no-store` presente.
- Formato Argon2 dell'hash (NFR-S1); email unica anche con registrazioni parallele (RC-09).
- Email inesistente e password errata producono la stessa risposta.
- Nessun endpoint fuori da `/auth` risponde senza token.

**Criteri di completamento.** Il flusso completo funziona tramite MockMvc con la catena di sicurezza reale; nessuna chiave privata nel repository.

**Rischi.**

- Molte guide su Spring Security descrivono API rimosse (ad esempio `WebSecurityConfigurerAdapter`). Contromisura: solo documentazione ufficiale della versione in uso; l'API esatta dei validatori va verificata lì.
- Argon2 rallenta la suite di test. Contromisura: parametri ridotti nel profilo `test`.
- Il cookie `Secure` su `http://localhost`: i browser principali trattano `localhost` come contesto sicuro, ma va verificato sul browser usato.

**Esperimenti.**

- Stampare all'avvio l'elenco dei filtri della catena e seguirne l'ordine.
- Firmare un token con `aud` sbagliato usando la chiave corretta e vederlo respinto.
- Togliere `FOR SHARE` dal rinnovo e riprodurre RC-23 con l'interleaving forzato.
- Lanciare un'eccezione invece di restituire un risultato e vedere il contatore dei tentativi tornare indietro con il rollback.

### M3 — API di conti, bonifici e idempotenza

**Obiettivo.** Il nucleo esposto via REST, con idempotenza a risposta salvata, verifica degli esiti, controllo di proprietà e paginazione a cursore.

**Prerequisiti di progettazione.** DI-08 (risposta salvata), DI-09 (idempotenza nel servizio), DI-10 (finestra di conservazione), DI-11 (verifica degli esiti, parte API).

**Funzionalità.**

- Conti: FR-AC-01 (con limite di 5 protetto da lock consultivo, RC-08), FR-AC-02, FR-AC-03, FR-AC-04.
- Bonifici: FR-TR-01, FR-TR-04, FR-TR-05, FR-TR-06; API di verifica del beneficiario (FR-TR-07, l'interfaccia arriva in M5).
- Idempotenza in `platform` (migrazione `V4`):
  - lock consultivo della chiave;
  - impronta canonica;
  - risposta salvata (codice, `Location`, corpo esatto);
  - il controller invia sempre il corpo salvato.
- `GET /idempotency-keys/{key}` con esiti `COMPLETED`, `IN_PROGRESS` e `404` (FR-TR-10, parte API).
- Cursori opachi legati ai filtri.
- Documento OpenAPI generato e salvato nel repository; tipi TypeScript generati. Il controllo di allineamento in CI arriva in M5.

**Dipendenze.** M1, M2.

**File e moduli.** `…/ledger/web/` (controller e DTO), `…/ledger/application/` (casi d'uso di conti e bonifici), `…/platform/idempotency/`, `…/platform/web/` (cursori, traduzione degli errori di vincolo), `db/V4__idempotency.sql`, `backend/openapi.json`, `test/…/ledger/web/`, `test/…/platform/idempotency/`.

**Concetti Java e Spring.**

- **Ciclo di una richiesta in Spring MVC:** `DispatcherServlet`, `HandlerMapping`, argument resolver, `HttpMessageConverter`. È il percorso che in ASP.NET Core fanno routing, model binding e formatter.
- **Bean Validation:** `@Valid`, vincoli personalizzati (`ConstraintValidator`), errori raccolti per campo.
- **DTO come record;** perché non serializzare mai le entità.
- **Inviare un corpo già serializzato** (`ResponseEntity` con il JSON salvato) e documentarne comunque lo schema per springdoc.
- **Traduzione delle eccezioni:** dalla violazione di un vincolo SQL a `DataIntegrityViolationException`, fino a un codice applicativo.
- **SQL nativo** con `JdbcClient`; **lock consultivi** di PostgreSQL (`pg_advisory_xact_lock`) per idempotenza e *write skew*.
- **Paginazione a cursore** e indici composti.
- **springdoc:** come il documento OpenAPI viene ricavato da controller e annotazioni.

**Test.**

- **Idempotenza:**
  - ripetizione in sequenza (RC-04);
  - 20 richieste identiche in parallelo, un trasferimento e 19 replay con corpo identico byte per byte (RC-05, INV-11, INV-21);
  - stessa chiave con contenuto diverso → `422`;
  - un errore non consuma la chiave;
  - conto aperto, movimentato, apertura ripetuta → corpo originale con saldo `0.00`;
  - bonifico, cambio di nome dell'ordinante, replay → nomi originali;
  - chiave scaduta ma non ancora rimossa (orologio +25 ore) → replay; dopo la pulizia → nuova esecuzione.
- **Verifica degli esiti:**
  - lock della chiave tenuto dal test → `IN_PROGRESS` (RC-25);
  - filtro di test che scarta la risposta dopo il commit → `COMPLETED` con la stessa `Location`, poi un nuovo `POST` con la stessa chiave è un replay, e il trasferimento è uno solo;
  - chiave mai usata → `404`;
  - chiave di un altro utente → `404`.
- **Proprietà:** per ogni endpoint con identificatore, la risorsa di un altro utente restituisce `404` (NFR-S3).
- **Conti:** aperture parallele, al più 5 conti (RC-08, INV-13); collisione forzata del numero di conto (RC-10).
- **Estratto:** nessun duplicato né salto con inserimenti tra una pagina e l'altra (RC-20); cursore non valido → `400`.
- **Validazione:** formato degli errori per campo; importo con troppi decimali rifiutato; `WORLD` come beneficiario → `canReceive: false` e `422`.

**Criteri di completamento.** I criteri di accettazione di US-03, US-04, US-05 e US-06 (parte server) sono automatizzati; documento OpenAPI e tipi TypeScript sono salvati e allineati.

**Rischi.**

- Un controller che restituisce JSON già serializzato perde lo schema nel documento OpenAPI. Contromisura: schema dichiarato esplicitamente nelle annotazioni.
- Compatibilità di springdoc (ripiego deciso in M0).

**Esperimenti.**

- Inviare due volte la stessa richiesta con `curl` e confrontare l'impronta SHA-256 dei due corpi.
- Lanciare 20 richieste in parallelo con un piccolo script e contare i trasferimenti nel database.
- Aprire una transazione in `psql`, prendere il lock consultivo della chiave e chiamare la verifica: `IN_PROGRESS`. Chiudere la transazione e richiamarla.
- Con 100.000 movimenti di prova, confrontare il piano di esecuzione della paginazione a offset con quello a cursore a profondità crescente.

### M4 — Frontend minimo e demo

**Obiettivo.** La fetta verticale utilizzabile dall'interfaccia, con recupero degli esiti incerti, e la demo del nucleo.

**Prerequisiti di progettazione.** DI-11 (verifica degli esiti, parte client), DI-16 (seed idempotente).

**Funzionalità.**

- Scaffold del frontend: Vite, React, TypeScript, Tailwind, shadcn/ui, TanStack Query, proxy di sviluppo verso `/api`.
- Pagine: accesso e registrazione, elenco dei conti, estratto con caricamento progressivo, bonifico con conferma. La verifica del beneficiario nell'interfaccia arriva in M5.
- Client HTTP: access token in memoria; un solo rinnovo alla volta nella stessa scheda; chiave di idempotenza generata alla conferma e riusata nei tentativi.
- Esiti incerti, secondo la [specifica API](API_SPECIFICATION.md#84-obblighi-del-client):
  - record minimo in `localStorage` (`key`, `operation`, `createdAt`);
  - stato "esito da verificare" e verifica tramite il backend, con finestra di assestamento di 60 secondi e limite di 23 ore;
  - avviso con conferma esplicita prima di un nuovo bonifico mentre un esito è da verificare.
- Messaggi di errore in italiano ricavati dal codice applicativo.
- Importi gestiti come stringhe o come `BigInt` in unità minori, mai come `number`; formattazione con `Intl.NumberFormat`, che accetta stringhe decimali.
- Dati demo minimi (FR-SI-01), creati con il profilo `demo` da un `ApplicationRunner`. Ogni passo è idempotente per chiave naturale e protetto dagli stessi lock delle operazioni ordinarie: unicità dell'email; lock consultivo per utente prima di aprire i conti; deposito iniziale con la precondizione "progressivo del conto uguale a zero", controllata sotto il lock del conto.
- Nel profilo `demo`, riconciliazione eseguita all'avvio dopo il seed, con esito nel log.
- Copione della demo nel README.

Immagini Docker e nginx arrivano in M5.

**Dipendenze.** M3.

**File e moduli.** `frontend/` (scaffold), `fe/features/auth/`, `fe/features/accounts/`, `fe/features/transfers/`, `fe/shared/api/`, `fe/shared/money/`, `fe/shared/pending-operations/`, `…/simulation/` (dati demo), `README.md`.

**Concetti Java e Spring.**

- `ApplicationRunner` e attivazione condizionata dal profilo.
- Idempotenza di un processo a più passi senza un lock globale: chiavi naturali più i lock già esistenti del dominio.

**Concetti frontend.** Cache e invalidazione con TanStack Query; caricamento progressivo con cursore; una piccola macchina a stati per le operazioni da verificare; timer finti nei test.

**Test.**

- **Vitest:**
  - conversione e formattazione degli importi, anche molto grandi, senza perdita di precisione;
  - validazione del modulo di bonifico;
  - un solo rinnovo per più `401` simultanei;
  - macchina a stati delle operazioni da verificare, con ogni riga della tabella della specifica API, incluse le soglie di 60 secondi e 23 ore;
  - il record in `localStorage` contiene solo i tre campi ammessi.
- **Backend:** due seed simultanei; seed interrotto dopo ogni passo e ripetuto; totali dei saldi uguali a quelli attesi (RC-26).
- **Verifica manuale** con il copione della demo.

**Criteri di completamento.** I criteri della demo del nucleo (sezione 4.1) sono soddisfatti. Tag `demo-core`.

**Rischi.** Le rifiniture dell'interfaccia assorbono tempo. Contromisura: componenti predefiniti di shadcn/ui, aspetto curato ma non personalizzato; caricamento con un pulsante "carica altri" invece dello scorrimento continuo, se serve.

### M5 — Sicurezza avanzata, audit e nginx

**Obiettivo.** Chiudere i requisiti di sicurezza, rendere tracciabile ogni azione rilevante e portare l'applicazione dietro il proxy.

**Prerequisiti di progettazione.** DI-13 (parte M5), DI-18 (rinnovo tra schede), DI-19 (verifica corrente delle autorizzazioni), DI-20 (audit dei `404` mascherati).

**Funzionalità.**

- FR-ID-04: rilevamento del riuso, con tolleranza di 10 secondi e `401 REFRESH_TOKEN_ROTATED` senza `Set-Cookie`. Oltre la tolleranza, revoca della famiglia confermata con il risultato del caso d'uso.
- FR-ID-06: blocco temporaneo dopo 5 tentativi falliti.
- FR-ID-07: cambio password con incremento della versione di sicurezza. FR-ID-08: modifica del profilo.
- FR-AU-01: modulo `audit` (migrazione `V5`) secondo [ADR-0012](adr/0012-audit-sincrono-e-immutabilita.md). Il flusso di registrazione del ledger scrive l'audit (passo 7).
- Audit dei `404` su conti e trasferimenti (DI-20).
- Filtro di verifica della versione di sicurezza su `/ops/**` e sui `POST` che muovono denaro o aprono conti (DI-19).
- Coordinamento del rinnovo tra schede con la Web Locks API (DI-18).
- Interfaccia per la verifica del beneficiario (FR-TR-07).
- Immagini Docker (backend in due stadi, frontend servito da nginx); nginx con stessa origine, limiti di frequenza, header di sicurezza e timeout coerenti con la sezione 10.3 dell'architettura; Docker Compose completo.
- CI: controllo di allineamento del contratto OpenAPI e build delle immagini.
- Log senza segreti (NFR-S5).
- Prima versione della matrice ruolo × endpoint: il test elenca tutti gli endpoint registrati e fallisce per quelli non classificati.

**Dipendenze.** M3, M4.

**Concetti Java e Spring.**

- **Propagazione `MANDATORY` e `REQUIRES_NEW`:** `REQUIRES_NEW` sospende la transazione corrente e ne apre un'altra su **una seconda connessione**. Sotto carico può esaurire il pool; per questo gli esiti negativi delle operazioni di business si registrano dopo il rollback, e non dentro la transazione fallita.
- **Eventi di Spring Security:** `AuthenticationEntryPoint`, `AccessDeniedHandler`, eventi di autenticazione.
- **Sicurezza sui metodi:** `@PreAuthorize`, espressioni SpEL, prefisso `ROLE_`.
- **Elenco degli endpoint** tramite `RequestMappingHandlerMapping`; test parametrizzati (`@ParameterizedTest`).

**Test.**

- RC-11 con tolleranza; riuso oltre la tolleranza → famiglia revocata, verificato da una nuova connessione.
- Blocco dopo 5 tentativi.
- Criteri di US-02 e US-14.
- Immutabilità dell'audit (INV-16).
- Token di un operatore conservato, poi revoca del ruolo o disabilitazione → `401` su deposito, prelievo, storno e gestione ruoli (NFR-S8).
- Conto altrui e conto inesistente: stessa risposta `404` e stessa voce di audit.
- Playwright con due schede attraverso nginx: rinnovo simultaneo, ordine delle risposte invertito, risposta vincente ritardata.
- Assenza di segreti nei log degli endpoint di autenticazione.
- Matrice dei ruoli per gli endpoint esistenti.

**Criteri di completamento.** NFR-S1…S8 hanno un test automatico; NFR-S7 ha anche una procedura di verifica manuale sul proxy.

**Rischi.** Uso scorretto di `REQUIRES_NEW` che esaurisce il pool; volume dell'audit pari a quello dei trasferimenti (accettato, misurato in M10); configurazione di nginx e cookie.

### M6 — Outbox e notifiche

**Obiettivo.** Elaborazione asincrona affidabile e primo consumatore reale.

**Prerequisiti di progettazione.** DI-21 (protocollo del worker), DI-22 (contratto degli eventi), DI-23 (parte worker).

**Funzionalità.**

- Outbox in `platform` (migrazione `V6`): `OutboxPublisher` utilizzabile solo dentro una transazione attiva; registro dei consumatori (`OutboxHandler` con nome stabile); una consegna per consumatore.
- Worker secondo DI-21: una transazione per consegna, che la acquisisce, la elabora e la completa; fallimenti registrati con aggiornamento condizionale; attesa crescente; `DEAD` dopo 10 tentativi; al più 1–2 connessioni.
- `TransferPosted` versione 1, pubblicato dal ledger (passo 7), con il payload definito in DI-22.
- Modulo `notifications` (migrazione `V7`): consumatore che crea `TRANSFER_RECEIVED` e `TRANSFER_SENT` (FR-NO-01); API delle notifiche (FR-NO-02); notifica di sicurezza (FR-NO-03).
- Frontend: icona delle notifiche con interrogazione periodica e aggiornamento al ritorno sulla scheda.
- Lavori di pulizia con lock consultivo, tramite un'utilità in `platform` riusata in M7.

**Dipendenze.** M1 (eventi del ledger). Il consumatore di sicurezza usa M5.

**Concetti Java e Spring.**

- **`@Scheduled`** e lo scheduler; con i virtual threads attivi, i lavori pianificati girano su virtual threads.
- **Transazioni programmatiche** con `TransactionTemplate`, e quando preferirle a `@Transactional`.
- **Iniezione di collezioni** (`List<OutboxHandler>`): Spring raccoglie tutti i bean di un tipo, come `IEnumerable<T>` nel container di .NET.
- **Savepoint e persistence context:** perché un rollback a un savepoint non riporta indietro lo stato di Hibernate.
- **Arresto ordinato del worker** (`SmartLifecycle`); consegna *at-least-once* ed effetti applicati una volta.

**Test.** Rollback senza evento (INV-17); arresto reale del processo a metà consegna (NFR-R1, RC-16); consumatore che fallisce sempre e finisce in `DEAD` con orologio di test (NFR-R2); due worker sulla stessa coda (RC-15); fallimento registrato dopo un completamento altrui (RC-27); evento riconsegnato senza duplicati (RC-18); contratto di serializzazione di `TransferPosted` v1; criteri di US-10.

**Criteri di completamento.** Il ritardo di consegna è visibile nei log; [ADR-0007](adr/0007-transactional-outbox.md) è aggiornato con l'intervallo di polling verificato.

**Rischi.** Test dipendenti dai tempi (contromisura: scheduler disattivato nei test e worker invocato direttamente; Awaitility dove serve attendere); transazioni del worker che trattengono connessioni.

**Esperimenti.**

- Fermare l'applicazione con consegne in attesa e verificare che al riavvio vengano elaborate.
- Avviare due worker e osservare con `pg_locks` le righe bloccate da ciascuno.
- Prelevare le consegne in blocco in una transazione ed elaborarle in transazioni separate: osservare un secondo worker che prende le stesse righe.

### M7 — Operatività essenziale e lavori in background

**Obiettivo.** Gli strumenti di back-office, ciascuno autorizzato e tracciato, e lavori su richiesta che sopravvivono a un riavvio.

**Prerequisiti di progettazione.** DI-24 (lavori in background), DI-25 (contratti della sezione operativa).

**Funzionalità del livello 1.**

- FR-ID-09: ruoli, abilitazione e disabilitazione degli utenti, con incremento della versione di sicurezza.
- FR-AC-05: blocco e sblocco dei conti (RC-06).
- FR-TR-08: depositi e prelievi via API; FR-TR-09: storno (RC-07); `GET /ops/transfers/{id}`.
- FR-OP-01: ricerca di utenti e conti. FR-OP-02: consultazione dell'audit. FR-OP-03: monitor dell'outbox e retry.
- FR-OP-04: riconciliazione su richiesta tramite lavoro durevole (DI-24) e pianificata, con una sola istanza alla volta (RC-19).
- Interfaccia essenziale: ricerca dei conti, blocco e sblocco, depositi e prelievi, esito delle riconciliazioni.

**Livello 2.** Interfaccia per utenti e ruoli, filtri dell'audit, monitor dell'outbox.

**Dipendenze.** M5, M6.

**Concetti Java e Spring.** Autorizzazione sui metodi per ruolo; esecuzione asincrona con `TaskExecutor` e lo schema `202 Accepted` con risorsa di stato durevole; lock consultivi per i lavori pianificati e ShedLock come alternativa da conoscere; indici per la ricerca per prefisso (`text_pattern_ops`).

**Test.** RC-06, RC-07, RC-19; criteri di US-11, US-12, US-13, US-15; matrice dei ruoli completa; ogni `Location` restituita risponde `200` all'attore che ha creato la risorsa; arresto del processo dopo il `202` e durante un lavoro; ogni azione operativa compare nell'audit.

**Criteri di completamento.** Matrice dei ruoli completa e verde; nessun endpoint `/ops` che modifica lo stato senza voce di audit.

**Rischi.** L'interfaccia operativa si allarga. Contromisura: solo le schermate del livello 1; le altre restano nel livello 2.

### M8 — Analytics e simulatore

**Obiettivo.** Dare dati e valore alle funzioni di analisi.

**Prerequisiti di progettazione.** DI-27 (ricostruzione e backfill, compresa la lettura del ledger da parte di analytics), DI-28 (storni nelle analisi), DI-29 (generatore di storico idempotente); DI-26 (avvisi di budget) per il livello 2.

**Funzionalità del livello 1.**

- Proiezione dei movimenti (migrazione `V8`): consumatore di `TransferPosted` per i conti cliente, con indicatore di giroconto (FR-AN-03) e semantica degli storni (DI-28).
- Spese per categoria (FR-AN-01), in SQL nativo con il fuso `Europe/Rome`.
- Ricostruzione della proiezione tramite lavoro durevole (FR-OP-05, DI-27, RC-22).
- Simulatore (FR-SI-02): controparti `CP:*`; generatore di storico su più mesi tramite l'API interna del ledger, con seme fisso, solo su conti senza movimenti e in ordine cronologico (DI-29).
- Frontend: pagina delle spese per categoria.

**Livello 2.** Andamento mensile (FR-AN-02); budget con lock ottimistico e unicità (FR-AN-04, RC-13, RC-14) e avvisi di soglia senza omissioni né duplicati (FR-AN-05, RC-17, DI-26).

**Dipendenze.** M3, M6.

**Concetti Java e Spring.** `JdbcClient` e SQL con funzioni finestra; `date_trunc` con fuso orario; `@Version` e la traduzione di `OptimisticLockException` in `409`; proiezioni di sola lettura e loro ricostruzione; `Clock` e `Random` con seme per dati riproducibili.

**Test.** FR-AN-03; criteri di US-08; confine di fuso orario (23:30 UTC del 31 ottobre appartiene a novembre); pagamento e storno nello stesso mese, in mesi diversi, su giroconto e su deposito; ricostruzione con riga mancante, errata ed estranea ed eventi pendenti; generatore eseguito due volte senza duplicati. Per il livello 2: criteri di US-09, RC-13, RC-14, RC-17.

**Criteri di completamento.** Un utente demo ha sei mesi di storico plausibile; la pagina delle spese mostra dati reali; la ricostruzione produce la stessa proiezione dell'aggiornamento incrementale.

**Rischi.** Errori di fuso orario nelle aggregazioni; generatore lento perché passa dal percorso completo di registrazione (accettato: il caricatore di volume di M10 usa un percorso diverso).

### M9 — Osservabilità

**Obiettivo.** Capire che cosa fa il sistema senza leggere il codice.

**Prerequisiti di progettazione.** DI-23 (metriche del pool e dei limiti di concorrenza).

**Funzionalità.**

- Metriche della [sezione 12.2 dell'architettura](SOFTWARE_ARCHITECTURE.md#122-metriche) e del pool di connessioni.
- Actuator su porta di gestione separata; gruppi di salute *liveness* e *readiness* (NFR-O3).
- Prometheus e Grafana in Docker Compose, con dashboard versionate: una tecnica e una di business (NFR-O2).
- Configurazione definitiva dei log JSON (NFR-O1) e dell'arresto ordinato (NFR-R3).
- Ritardo dell'outbox osservabile (NFR-P4).

**Dipendenze.** M7, M8.

**Concetti Java e Spring.** Micrometer (`MeterRegistry`, `Counter`, `Timer`, `Gauge`, tag e cardinalità); Observation API; esposizione degli endpoint di Actuator; indicatori e gruppi di salute; modello *pull* di Prometheus.

**Test.** Le metriche esistono e si incrementano; la *readiness* fallisce con database spento; le righe di log contengono identificativo di richiesta e utente.

**Criteri di completamento.** Con il simulatore in esecuzione la dashboard mostra trasferimenti al secondo, durata al 95° percentile, attesa dei lock, uso del pool, ritardo dell'outbox ed esito della riconciliazione.

**Rischi.** Tag ad alta cardinalità: mai l'identificativo utente o del conto come tag.

### M10 — Volume e carico

**Obiettivo.** Sostituire le ipotesi sulle prestazioni con misure.

**Prerequisiti di progettazione.** DI-23 (scenario di saturazione), DI-30 (estratto filtrato), DI-31 (caricamento massivo isolato).

**Funzionalità.**

- Caricatore di volume (FR-SI-03) su un database dedicato e marcato come tale (DI-31): almeno 5 milioni di registrazioni coerenti, seguite da riconciliazione e controllo dei totali.
- Piani di esecuzione (`EXPLAIN (ANALYZE, BUFFERS)`) per l'estratto a profondità diverse, anche con filtri rari, intervalli vuoti e distribuzioni sbilanciate (NFR-P1, DI-30), e per le query di analytics (NFR-P2).
- Scenari k6:
  - letture prevalenti;
  - bonifici distribuiti su molti conti;
  - bonifici concentrati su un conto molto usato;
  - retry con la stessa chiave;
  - saturazione contemporanea di conto caldo, accessi e worker, misurando anche le richieste su conti indipendenti (DI-23).
- Esperimenti su dimensione del pool, limiti di concorrenza e tempi massimi; costo del trigger differito.
- Registrazione con Java Flight Recorder per cercare il *pinning* dei virtual threads.
- Rapporto di misura `docs/PERFORMANCE_REPORT.md`: hardware, dataset, scenari, risultati, limiti, conclusioni.
- Decisione sui punti aperti della [sezione 14 del modello di dominio](DOMAIN_MODEL.md#14-punti-da-decidere-con-le-misure-o-durante-limplementazione), con aggiornamento degli ADR.

**Dipendenze.** M9.

**Concetti Java e Spring.** Inserimenti a gruppi JDBC e `COPY` tramite il driver PostgreSQL; statistiche delle tabelle e autovacuum; lettura dei piani di esecuzione; dimensionamento di HikariCP; Java Flight Recorder e JDK Mission Control; percentili di latenza e *coordinated omission* (perché si usano gli esecutori a frequenza di arrivo di k6).

**Test.** Riconciliazione `PASSED` e totali attesi dopo il caricamento e dopo ogni scenario di carico; il caricatore rifiuta di partire su un database non marcato.

**Criteri di completamento.** Il rapporto contiene solo numeri misurati, ciascuno con il suo ambiente; la soglia di NFR-P3 è confermata o rivista con una motivazione scritta.

**Rischi.** Docker Desktop su Windows limita le risorse e altera i risultati (va dichiarato nel rapporto); caricamento lento; tentazione di ottimizzare oltre il necessario.

### M11 — Rifinitura

**Obiettivo.** Chiudere la v1.

**Funzionalità del livello 1.**

- Test end-to-end con Playwright: accesso, bonifico, verifica nell'estratto.
- Lista di controllo dell'accessibilità (NFR-U1).
- README completo: avvio, demo, mappa dei documenti. ADR e registro delle questioni allo stato finale.

**Livello 2.** Due istanze dell'applicazione dietro nginx, con le stesse chiavi: la suite funzionale passa contro due istanze (NFR-SC1); outbox e lavori pianificati senza doppie elaborazioni (NFR-SC2).

**Dipendenze.** M10.

**Criteri di completamento.** Tutti i requisiti del livello 1 implementati; ogni requisito non implementato è segnato come "rinviato" con motivazione; CI verde; tag `v1.0.0`.

## 4. La demo del nucleo

### 4.1 Criteri di accettazione

La demo è superata quando **tutti** i punti seguenti sono veri.

1. Da un clone pulito, seguendo il README: `docker compose up -d db`, backend con il profilo `demo`, frontend con `npm run dev`.
2. `./mvnw verify` è verde in locale, compresi i test dei vincoli del database, i test di concorrenza di M1–M4 e la riconciliazione.
3. Il seed, eseguito due volte, produce gli stessi utenti, gli stessi conti e gli stessi saldi.
4. Dall'interfaccia: accesso come cliente demo, elenco dei conti, bonifico, nuovo saldo e movimento nell'estratto.
5. La stessa richiesta inviata due volte con la stessa chiave (con `curl`) produce due corpi con la stessa impronta SHA-256, il secondo con `Idempotent-Replayed: true`, e un solo movimento.
6. Un bonifico superiore al saldo produce un errore comprensibile e nessun saldo cambia.
7. La richiesta del conto di un altro utente restituisce `404`.
8. Con il backend fermato durante l'invio di un bonifico, l'interfaccia mostra "verifica non disponibile". Dopo il riavvio la verifica passa da "verifica in corso" a "non eseguito" dopo 60 secondi; nessun bonifico viene inviato senza nuova conferma. Il caso "eseguito ma risposta persa" è coperto dal test automatico di M3.
9. Nel `localStorage` del browser c'è solo il record minimo (`key`, `operation`, `createdAt`).
10. Nel profilo `demo` la riconciliazione viene eseguita all'avvio e il suo esito, `PASSED`, compare nel log.

### 4.2 Copione

1. Avvio secondo il README.
2. Accesso come cliente demo: due conti con saldo.
3. Bonifico di 30,00 € verso l'altro cliente demo; nuovo saldo e movimento.
4. Replay con `curl` e confronto delle impronte.
5. Bonifico oltre il saldo.
6. Richiesta del conto altrui.
7. Bonifico con il backend fermo, riavvio, verifica dell'esito.
8. Esecuzione di `./mvnw verify` e lettura dei test di concorrenza e della riconciliazione.

### 4.3 Fuori dalla demo

Verifica del beneficiario nell'interfaccia, nginx e limiti di frequenza, immagini Docker, controllo del contratto OpenAPI in CI, rilevamento del riuso dei refresh token, blocco per tentativi falliti. Arrivano tutti in M5.

### 4.4 Se la demo è in ritardo

Si applicano i punti di controllo della sezione 2.2. **Non si sacrificano** test di concorrenza, vincoli del database, idempotenza con risposta salvata, controllo di proprietà, autenticazione. Se serve, si semplifica l'interfaccia (caricamento con pulsante, schermate essenziali) oppure la demo slitta.

## 5. Rischi trasversali

| Rischio | Probabilità | Impatto | Contromisura |
|---|---|---|---|
| Lo scope supera il tempo. | Alta | Alto | Livelli 1 e 2, ordine di rinuncia (sezione 6), punti di controllo (sezione 2.2), revisione del perimetro dopo la demo. |
| Librerie non allineate a Spring Boot 4.1. | Media | Medio | Verifica in M0, ripieghi già definiti. |
| Testcontainers e Docker Desktop su Windows. | Media | Alto | Verifica nella prima ora di M0; la suite gira anche in CI su Linux. |
| Test di concorrenza instabili. | Media | Alto | Interleaving forzati con lock tenuti dal test; asserzioni sullo stato finale. |
| Comportamenti inattesi di Hibernate (ordine degli inserimenti, stato non ricaricato dopo un lock). | Media | Medio | SQL visibile nei log di sviluppo; test dedicati; proiezioni prima del lock. |
| Il codice cresce più in fretta della comprensione. | Media | Alto | Analisi ed esperimenti obbligatori a fine milestone (sezione 1.1). |
| Risultati di carico falsati dall'ambiente. | Alta | Basso | Ambiente dichiarato nel rapporto; confronti solo nello stesso ambiente. |

## 6. Livello 2 e ordine di rinuncia

**Priorità del livello 2**, nell'ordine in cui si realizza se c'è tempo:

1. Esecuzione con due istanze (M11).
2. Andamento mensile (FR-AN-02, M8).
3. Interfaccia operativa completa (M7).
4. Budget e avvisi (FR-AN-04, FR-AN-05, M8).

**Ordine di rinuncia**, coerente con i [requisiti](PRODUCT_REQUIREMENTS.md#92-release-v1): si rinuncia prima all'ultima voce del livello 2 e si risale; se non basta, il caricatore di volume di M10 scende da 5 a 1 milione di registrazioni. Il nucleo contabile, l'idempotenza, la sicurezza e l'audit non si riducono. Un requisito rinviato si segna come "rinviato" con motivazione, mai come "soddisfatto".
