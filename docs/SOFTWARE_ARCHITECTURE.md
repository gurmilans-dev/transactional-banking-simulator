# Transactional Banking Simulator — Software Architecture

> **Stato:** bozza 1.1 · Rivista dopo la revisione indipendente della Fase 0.
>
> **Documenti collegati:** [Requisiti](PRODUCT_REQUIREMENTS.md) · [Modello di dominio](DOMAIN_MODEL.md) · [Specifica API](API_SPECIFICATION.md) · [Piano di implementazione](IMPLEMENTATION_PLAN.md) · [Questioni di progettazione](DESIGN_ISSUES.md) · [ADR](adr/README.md)

## 1. Sintesi

Transactional Banking Simulator è un **modular monolith**: un'unica applicazione Spring Boot, divisa in moduli con confini verificati da un test, che usa **PostgreSQL** come unico archivio dati. Il frontend è una SPA React servita da nginx, che fa anche da reverse proxy verso l'API: browser e API condividono la stessa origine.

Le scelte che danno forma al sistema sono sei:

1. Un trasferimento è una **transazione ACID locale** che scrive registrazioni contabili immutabili a partita doppia e aggiorna i saldi. La struttura della partita doppia è **verificata dal database al commit**.
2. La concorrenza sui conti è governata da **lock di riga pessimistici acquisiti in ordine deterministico**.
3. Le operazioni sensibili sono **idempotenti** grazie a una chiave registrata nella stessa transazione, insieme alla risposta da riprodurre. Il client può **verificare l'esito** di un'operazione incerta senza ripeterla.
4. Tutto ciò che avviene "dopo" un trasferimento (notifiche, analytics) passa da una **transactional outbox** su PostgreSQL, senza message broker.
5. L'autenticazione usa **JWT di breve durata** e refresh token opachi a rotazione.
6. Il modello di esecuzione è **Spring MVC con virtual threads**: codice bloccante, un thread per richiesta.

Ogni scelta ha un ADR con alternative e conseguenze. Questo documento spiega come le scelte stanno insieme.

## 2. Driver architetturali

### 2.1 Qualità in ordine di priorità

Quando due qualità sono in conflitto, vince quella più in alto.

1. **Correttezza dei dati finanziari.** Nessun saldo sbagliato, nessuna doppia esecuzione.
2. **Sicurezza.** Isolamento tra utenti, tracciabilità delle azioni.
3. **Comprensibilità.** Chi legge il codice deve poter seguire il percorso di una richiesta e capire perché funziona. Il progetto serve anche a imparare, quindi un meccanismo esplicito è preferito a uno nascosto.
4. **Operabilità.** Stato del sistema osservabile, guasti diagnosticabili.
5. **Prestazioni.** Progettate con cura, dichiarate solo dopo la misura.

### 2.2 Vincoli

- Tempo limitato, una sola persona.
- Una demo del nucleo funzionante prima delle funzionalità avanzate.
- Esecuzione su una singola macchina di sviluppo (Windows 11, Docker Desktop).
- Stack di riferimento: Java, Spring, React, SQL.

Questi vincoli spiegano la maggior parte dei "no" di questo documento: ogni componente in più va installato, configurato, capito e tenuto in vita.

## 3. Vista d'insieme

```mermaid
flowchart LR
    B["Browser<br/>SPA React"] -->|"HTTP(S), stessa origine"| N["nginx<br/>file statici + reverse proxy"]
    N -->|"/api/*"| A1["Spring Boot<br/>istanza 1"]
    N -->|"/api/*"| A2["Spring Boot<br/>istanza 2 (opzionale)"]
    A1 --> DB[("PostgreSQL")]
    A2 --> DB
    P["Prometheus"] -->|"scrape metriche"| A1
    P --> A2
    G["Grafana"] --> P
```

| Componente | Responsabilità | Stato che conserva |
|---|---|---|
| SPA React | Interfaccia utente; tiene l'access token in memoria. | Nessuno che sopravviva alla chiusura della scheda. |
| nginx | Serve i file statici, inoltra `/api/*`, limita la frequenza sugli endpoint di autenticazione, bilancia tra le istanze. | Nessuno. |
| Applicazione Spring Boot | API REST, regole di dominio, worker dell'outbox, lavori pianificati. | Nessuno tra una richiesta e l'altra. |
| PostgreSQL | Unico archivio dati: dominio, outbox, idempotenza, audit. | Tutto lo stato del sistema. |
| Prometheus e Grafana | Raccolta e visualizzazione delle metriche. | Serie storiche, non critiche. |

Tutto lo stato sta nel database. È la proprietà che rende le istanze applicative intercambiabili e il sistema semplice da ragionare; è anche il motivo per cui il database è il punto in cui il sistema smetterà di scalare.

## 4. Stile architetturale: modular monolith

**Problema.** Sette aree funzionali devono restare separate, ma un trasferimento deve aggiornare conti, movimenti, idempotenza e audit in modo atomico.

**Scelta.** Un solo processo e un solo database, con moduli che comunicano tramite interfacce pubbliche ed eventi. In un monolite l'atomicità costa una transazione locale.

| Alternativa | Perché non è stata scelta |
|---|---|
| Microservizi | Il trasferimento attraverserebbe più servizi: servirebbero saga e compensazioni per ottenere ciò che una transazione locale dà gratis. Con una sola persona e tempo limitato, lo sforzo andrebbe in infrastruttura, non in Java e Spring. |
| Monolite a layer globali (`controller`, `service`, `repository`) | Nessun confine tra aree funzionali: qualunque classe può usare qualunque altra e la separazione si perde in pochi giorni. |
| Maven multi-module | I confini sarebbero garantiti dal compilatore, ma con più cerimonia di build. Resta un'evoluzione possibile se il test di architettura non bastasse. |

**Svantaggi accettati.** I confini sono protetti da un test e non dal compilatore. L'applicazione si rilascia e si scala tutta insieme.

**Verifica.** Un test eseguito in CI analizza le dipendenze tra package e fallisce se un modulo usa gli interni di un altro o se compare un ciclo. Dettagli in [ADR-0001](adr/0001-modular-monolith.md).

## 5. Moduli e responsabilità

### 5.1 Elenco dei moduli

Ogni modulo è un package di primo livello sotto `io.github.gurmilansdev.bankingsim` e possiede uno schema PostgreSQL con lo stesso nome.

| Modulo | Responsabilità | Dati posseduti |
|---|---|---|
| `shared` | Tipi di base senza dipendenze: `Money`, valuta, categoria di spesa, identificatori. | Nessuno. |
| `platform` | Capacità tecniche comuni: outbox, idempotenza, formato degli errori, identificativo di richiesta, utente corrente, orologio. | `outbox_event`, `outbox_delivery`, `idempotency_record`. |
| `identity` | Utenti, credenziali, ruoli, emissione e rinnovo dei token. | `app_user`, `user_role`, `refresh_token`. |
| `ledger` | Conti, trasferimenti, registrazioni contabili, riconciliazione. È il confine di consistenza del denaro. | `account`, `transfer`, `ledger_entry`, `reconciliation_run`. |
| `analytics` | Proiezione dei movimenti per l'analisi, budget, soglie. | `movement`, `budget`, `budget_alert`. |
| `notifications` | Notifiche in-app. | `notification`. |
| `audit` | Registro di audit in sola aggiunta. | `audit_event`. |
| `simulation` | Controparti fittizie, dati demo, generatore di storico, caricatore di volume. | Nessuno (usa le API degli altri moduli). |

Non esiste un modulo "ops". Le funzioni operative sono endpoint sotto `/api/v1/ops/` esposti dal modulo che possiede il dato: la ricerca utenti sta in `identity`, il blocco dei conti in `ledger`, il monitor dell'outbox in `platform`. Un modulo operativo unico dovrebbe conoscere gli interni di tutti gli altri.

### 5.2 Dipendenze ammesse

```mermaid
flowchart TD
    simulation --> identity
    simulation --> ledger
    notifications --> identity
    notifications --> ledger
    notifications --> analytics
    analytics --> ledger
    identity --> audit
    ledger --> audit
    audit --> platform
    platform --> shared
```

Tutti i moduli possono usare `platform` e `shared`; il diagramma mostra solo le dipendenze tra moduli di dominio. Le regole sono quattro:

1. **Niente cicli.** Le frecce vanno solo verso il basso.
2. **Solo l'API pubblica.** Un modulo espone i tipi del proprio package radice (interfacce, eventi, record di scambio). Tutto ciò che sta nei sotto-package è interno, salvo i sotto-package dichiarati esplicitamente come *named interface* di Spring Modulith (`@NamedInterface` nel loro `package-info.java`). È il caso dei sotto-package di `platform` usati dagli altri moduli: `platform.directory`, `platform.idempotency`, `platform.outbox`, `platform.web`, `platform.security`, `platform.time`. Ognuno si dichiara insieme al primo tipo che espone: in M0 `web`, `security` e `time`, in M3 `idempotency`, in M5 `directory` (DI-33). Senza questa dichiarazione il test di architettura li considererebbe interni e ne vieterebbe l'uso. Gli altri moduli dichiarano la dipendenza come `platform :: *`: sono consentiti solo i package dichiarati, mentre il package radice di `platform`, che non contiene API, e i sotto-package non dichiarati restano inaccessibili. Una nuova interfaccia con nome amplia la superficie pubblica di `platform` per tutti i moduli, quindi richiede una revisione architetturale.
3. **Le reazioni passano dagli eventi.** Quando `ledger` registra un trasferimento non chiama `notifications` né `analytics`: pubblica `TransferPosted` nell'outbox. Sono i moduli a valle a dipendere dall'evento.
4. **Scritture sincrone tra moduli solo verso `audit` e `platform`.** Sono le uniche che devono stare nella stessa transazione dell'azione di business.

`ledger` non dipende da `identity`: conosce l'utente solo come identificativo, ricevuto dal contesto di sicurezza tramite `platform`.

**Nomi degli intestatari (DI-33, revisione approvata in M5).** Le risposte del ledger mostrano il nome dell'intestatario, che appartiene a `identity`. La porta `platform.directory.AccountHolders` lo rende possibile senza dipendenza `ledger → identity`: `platform` dichiara l'interfaccia, `identity` la implementa, `ledger.web` la usa. È volutamente stretta: da identificativi a nomi da mostrare, già mascherati per chiunque non sia chi chiama, con una sola query per risposta; nessuna email, nessuna ricerca per nome, nessun endpoint. Il mascheramento sta in `identity`, quindi il nome intero di un altro utente non esce mai da quel modulo, e lo schema `ledger` non contiene dati anagrafici. Il costo: le letture del ledger dipendono a runtime dall'implementazione in `identity`, e ogni risposta con parti clienti fa una lettura in più su `identity.app_user`.

### 5.3 Struttura interna di un modulo

```
io.github.gurmilansdev.bankingsim.ledger                 API pubblica: interfacce, eventi, record di scambio
io.github.gurmilansdev.bankingsim.ledger.web             controller REST e DTO HTTP
io.github.gurmilansdev.bankingsim.ledger.application     casi d'uso; qui stanno i confini transazionali
io.github.gurmilansdev.bankingsim.ledger.domain          entità, value object, regole e invarianti
io.github.gurmilansdev.bankingsim.ledger.persistence     repository e query
```

Le dipendenze interne vanno da `web` ad `application`, da `application` a `domain` e `persistence`. Il dominio non conosce HTTP.

**Decisione: le entità di dominio sono entità JPA.** Non c'è un modello di dominio separato dal modello di persistenza con mapper nel mezzo, come vorrebbe un'architettura esagonale completa. Quella separazione raddoppia le classi e protegge da un cambio di tecnologia di persistenza che qui non è in programma. Lo svantaggio è che il dominio porta annotazioni JPA e subisce alcune regole di Hibernate (costruttore senza argomenti, attenzione a `equals`). Le regole di business restano comunque nelle entità e nei servizi di dominio, non nei controller.

**Regole sulle transazioni:**

- `@Transactional` sta solo sui servizi del package `application`. Mai su controller o repository.
- Le letture usano transazioni `readOnly`.
- Dentro una transazione non si fanno operazioni lente che non siano sul database: niente hashing delle password, niente chiamate di rete.
- `spring.jpa.open-in-view` è disattivato: la connessione al database non resta occupata durante la serializzazione della risposta, e il caricamento pigro fuori transazione fallisce subito invece di generare query nascoste.
- L'idempotenza si gestisce **nel servizio applicativo**, dentro la transazione del caso d'uso, con una chiamata esplicita ([ADR-0006](adr/0006-idempotenza.md)). Un filtro o un interceptor HTTP non può farlo, perché gira fuori da quella transazione.
- Un caso d'uso che deve confermare modifiche anche quando l'esito per il client è negativo (contatore dei tentativi falliti, revoca di una sessione per riuso) **restituisce un risultato** invece di lanciare un'eccezione: una `sealed interface` con le varianti possibili. In Spring un'eccezione non controllata che esce da un metodo `@Transactional` annulla la transazione, e con essa proprio la modifica di sicurezza. Il controller traduce il risultato in `401` o `429`.

### 5.4 Struttura del repository

```
backend/     progetto Maven (wrapper incluso), codice e test
frontend/    SPA React
infra/       Docker Compose, nginx, Prometheus, Grafana, scenari k6
docs/        questi documenti e gli ADR
.github/     workflow di CI
```

## 6. Stack tecnologico

Versioni verificate su Spring Initializr a novembre 2026. Le versioni delle librerie collegate sono quelle gestite dal BOM di Spring Boot; la compatibilità delle librerie esterne al BOM va confermata nella milestone M0.

| Area | Scelta | Motivazione | Alternativa scartata |
|---|---|---|---|
| Linguaggio | Java 21 LTS | Già installato; ha record, pattern matching, sealed types e virtual threads. | Java 25 LTS: nessuna funzione che ci serva oggi; aggiornamento semplice in seguito. |
| Framework | Spring Boot 4.1.x (4.1.2 alla data) | Linea stabile corrente. La 4.2 è in release candidate. | Spring Boot 3.5: non più la linea corrente. |
| Web | Spring MVC | Modello bloccante, coerente con JDBC e JPA. | WebFlux: vedi sezione 10. |
| Sicurezza | Spring Security (resource server JWT) | Standard dell'ecosistema; filter chain esplicita. | Keycloak: vedi sezione 9. |
| Persistenza | Spring Data JPA e Hibernate; SQL nativo per query analitiche | Competenza attesa in ambito Java enterprise; SQL esplicito dove l'ORM non aiuta. | jOOQ, solo JDBC: vedi sezione 8. |
| Migrazioni | Flyway con script SQL | Lo schema è scritto a mano e revisionabile. | Liquibase; generazione automatica dello schema (mai). |
| Database | PostgreSQL | MVCC, `SKIP LOCKED`, indici parziali, vincoli `CHECK`, `jsonb`. | SQL Server: vedi sezione 8. |
| Confini tra moduli | Spring Modulith (verifica e test di modulo) | Un test al posto di regole scritte a mano. | ArchUnit diretto: equivalente, più codice. |
| Build | Maven con wrapper | Modello dichiarativo, nessuna installazione globale. | Gradle: più flessibile, più da imparare, nessun vantaggio qui. |
| Contratto API | OpenAPI generato da springdoc | Il codice è la fonte; il frontend ne deriva i tipi. | Contract-first con generazione del server: più rigido, più strumenti. |
| Frontend | React, TypeScript, Vite | Competenze già presenti. | Next.js: rendering lato server non necessario. |
| Stato server nel frontend | TanStack Query | Cache, invalidazione, retry e polling già risolti. | Redux per dati remoti: più codice per lo stesso risultato. |
| UI | Tailwind CSS e shadcn/ui | Componenti accessibili e modificabili. | Libreria di componenti chiusa. |
| Form | React Hook Form e Zod | Validazione dichiarativa lato client. | — |
| Grafici | Recharts | Sufficiente per torte e serie mensili. | D3 diretto: eccessivo. |
| Test backend | JUnit 5, AssertJ, Testcontainers | Test contro PostgreSQL reale. | H2 in memoria: semantiche di lock diverse. |
| Test frontend | Vitest, Testing Library; Playwright per un percorso end-to-end | Standard dell'ecosistema Vite. | — |
| Test di carico | k6 | Scenari in JavaScript, immagine Docker. | Gatling: valido, DSL in più da imparare. |
| Metriche | Micrometer, Prometheus, Grafana | Integrazione nativa con Actuator. | — |
| Contenitori | Docker e Docker Compose | Già in uso; un comando per avviare tutto. | Kubernetes: vedi sezione 13. |
| CI | GitHub Actions | Ipotesi: repository su GitHub. | — |

## 7. Comunicazione tra frontend e backend

**Stile.** REST su HTTP con JSON. Le convenzioni complete sono nella [specifica API](API_SPECIFICATION.md).

**Stessa origine.** In sviluppo il server di Vite inoltra `/api` al backend; in esecuzione containerizzata lo fa nginx. Il browser vede sempre un'unica origine, quindi **CORS resta disattivato** e il cookie di refresh funziona senza eccezioni. È una superficie in meno da configurare e da sbagliare.

**Contratto.** Il backend genera il documento OpenAPI; da questo si generano i tipi TypeScript del client. La CI rigenera i tipi e fallisce se differiscono da quelli versionati: frontend e backend non possono divergere in silenzio.

**Errori.** Formato unico `application/problem+json` (RFC 9457), con un codice applicativo stabile che il frontend traduce in messaggi.

**Notifiche.** Il frontend interroga periodicamente il conteggio delle non lette. Gli aggiornamenti in tempo reale (SSE o WebSocket) restano in roadmap: richiedono connessioni persistenti, gestione dell'autenticazione sul canale e un meccanismo di distribuzione tra istanze, per un beneficio che qui è di pochi secondi.

**Denaro in JSON.** Gli importi viaggiano come stringhe decimali accompagnate dalla valuta, mai come numeri JSON: un `number` JavaScript è un double IEEE 754 e non rappresenta esattamente `0.1`.

**Struttura del frontend.** Cartelle per funzionalità (`auth`, `accounts`, `transfers`, `analytics`, `notifications`, `ops`) più una parte condivisa (client API, componenti, utilità per il denaro). Il client HTTP aggiunge l'access token, gestisce il rinnovo su `401` con una sola richiesta di refresh alla volta e genera la chiave di idempotenza quando l'utente conferma un'operazione.

**Operazioni con esito incerto.** Prima di inviare un'operazione con chiave di idempotenza, il client salva in `localStorage` un record minimo (chiave, tipo di operazione, istante), senza dati finanziari. Se la risposta non arriva o la pagina viene ricaricata, mostra l'operazione come "esito da verificare" e ne chiede l'esito al backend con un endpoint autenticato. Non trasforma mai un esito incerto in una nuova operazione. Il protocollo, con tutti gli stati e le azioni ammesse, è normato nella [specifica API](API_SPECIFICATION.md#8-idempotenza-ed-esiti-incerti).

## 8. Persistenza dei dati

### 8.1 PostgreSQL come unico archivio

**Problema.** Servono transazioni ACID, lock di riga, vincoli dichiarativi e una coda affidabile per l'elaborazione asincrona.

**Scelta.** PostgreSQL copre tutte le esigenze con funzioni mature: MVCC, `SELECT … FOR UPDATE [SKIP LOCKED]`, vincoli `CHECK`, indici parziali, `jsonb`.

| Alternativa | Perché non è stata scelta |
|---|---|
| SQL Server | Già noto, quindi insegna meno; immagine più pesante; il modello di concorrenza predefinito è diverso (lock in lettura, salvo snapshot isolation). Resta una scelta tecnicamente valida. |
| MySQL | Valido, ma il supporto a vincoli `CHECK` e indici parziali è più limitato. |
| Database distinti per modulo | Renderebbe distribuita la transazione del trasferimento. |
| Redis per code, cache o idempotenza | Un secondo archivio non transazionale con il primo. Vedi roadmap. |

**Svantaggio accettato.** Un solo database è un solo punto di contesa e di guasto. Dettagli in [ADR-0002](adr/0002-postgresql-unico-data-store.md).

### 8.2 Uno schema per modulo

Ogni modulo possiede uno schema PostgreSQL. Un modulo non legge né scrive le tabelle di un altro: passa dalla sua API o dai suoi eventi. **Nessuna chiave esterna attraversa gli schemi**: i riferimenti a dati di altri moduli, come l'intestatario di un conto, sono identificativi senza vincolo. Così ogni schema appartiene davvero a un solo modulo, la migrazione di un modulo non tocca le tabelle di un altro e gli schemi si possono creare in qualunque ordine. Il rischio di riferimenti orfani è basso, perché gli utenti non vengono mai cancellati. Un test verifica che non esistano chiavi esterne tra schemi.

### 8.3 Accesso ai dati

**Scelta.** JPA con Hibernate per il modello transazionale; SQL nativo per le query di aggregazione e per i caricamenti massivi.

| Alternativa | Perché non è stata scelta |
|---|---|
| jOOQ | SQL tipizzato eccellente, ma JPA è la competenza che il progetto vuole costruire. |
| Solo JDBC (`JdbcClient`) | Massimo controllo, ma si rinuncia a comprendere persistence context e dirty checking, che sono proprio i meccanismi da imparare. |
| Solo JPA, anche per l'analytics | Le aggregazioni con funzioni finestra e raggruppamenti sono più chiare e controllabili in SQL. |

**Regole d'uso di Hibernate:**

- Associazioni sempre `LAZY`; il caricamento di ciò che serve è esplicito nella query.
- Le letture per l'API restituiscono proiezioni (record), non entità.
- Un'entità da modificare sotto lock si carica **con la query che acquisisce il lock**, mai prima. Caricarla e poi bloccarla lascia in memoria lo stato letto prima del lock.
- I test contano le query SQL emesse dai casi d'uso principali, per intercettare il problema N+1.

Il collegamento con ciò che già conosci: il persistence context di Hibernate corrisponde al `DbContext` di EF Core, il dirty checking al change tracker, `flush` a `SaveChanges`. La differenza principale è che in Spring il persistence context è legato alla transazione corrente (e al thread), non a un oggetto che passi in giro. Dettagli in [ADR-0010](adr/0010-jpa-hibernate-e-flyway.md).

### 8.4 Migrazioni e privilegi

Lo schema evolve solo con script Flyway versionati. L'applicazione usa **due utenti database**:

| Utente | Uso | Privilegi |
|---|---|---|
| `bankingsim_owner` | Flyway, all'avvio. | Proprietario degli schemi. |
| `bankingsim_app` | Applicazione a runtime. | `SELECT`, `INSERT`, `UPDATE`, `DELETE` solo dove servono. Su `ledger_entry`, `transfer` e `audit_event` solo `SELECT` e `INSERT`. Su `account`, `UPDATE` limitato alle colonne di saldo, progressivo, stato e chiusura. |

I privilegi si stabiliscono a tre livelli, ciascuno in un posto preciso:

| Livello | Dove | Che cosa |
|---|---|---|
| Ruoli e database | Script di inizializzazione (`infra/postgres/init/`), eseguito dal superutente solo quando il volume è vuoto. Lo stesso script inizializza il database dei test. | I due utenti, senza attributi privilegiati. Il database `bankingsim`, di proprietà di `bankingsim_owner`. `CONNECT` solo a `bankingsim_app`; nessun privilegio a `PUBLIC`, neanche le tabelle temporanee. |
| Schemi | Migrazione `V1`. | Uno schema per modulo, di proprietà di `bankingsim_owner`; `USAGE` a `bankingsim_app`, mai `CREATE`. |
| Oggetti | La migrazione che crea l'oggetto. | `GRANT` espliciti, solo dove servono, anche per colonna. Niente `ALTER DEFAULT PRIVILEGES`: ogni privilegio è visibile nella migrazione che lo concede. |

Lo storico delle migrazioni di Flyway sta in uno schema proprio, `flyway`, su cui `bankingsim_app` non ha alcun privilegio. Durante le migrazioni Flyway mette quello schema in testa al `search_path`, quindi gli script qualificano sempre i nomi degli oggetti (`ledger.account`, non `account`).

L'immutabilità delle registrazioni contabili, dell'audit e delle colonne identificative dei conti è quindi garantita dal database, non dalla disciplina del codice. Insieme alle chiavi esterne composte e al trigger differito della partita doppia ([modello di dominio](DOMAIN_MODEL.md#42-schema-ledger)), il database protegge la struttura contabile anche da difetti del codice. Il [modello di dominio](DOMAIN_MODEL.md#71-che-cosa-garantisce-chi) elenca che cosa garantisce il database e che cosa resta al servizio e alla riconciliazione. Dettagli in [ADR-0012](adr/0012-audit-sincrono-e-immutabilita.md).

## 9. Autenticazione e autorizzazione

### 9.1 Autenticazione

**Problema.** Autenticare una SPA in modo che le istanze applicative restino senza stato e che la sessione sia revocabile.

**Scelta.**

- **Access token**: JWT firmato RS256, durata 10 minuti, secondo il profilo di [ADR-0008](adr/0008-autenticazione-jwt-refresh-rotation.md): header `typ: at+jwt` e `kid`; claim `iss`, `aud`, `sub`, `iat`, `exp`, `jti`, `roles` e `av`, la versione di sicurezza dell'utente. La SPA lo tiene in memoria e lo invia nell'header `Authorization`.
- **Refresh token**: stringa casuale opaca di 256 bit, conservata nel database solo come hash SHA-256. Viaggia in un cookie `HttpOnly`, `Secure`, `SameSite=Strict`, limitato al percorso `/api/v1/auth`. Scade dopo 7 giorni di inattività; una famiglia di token vive al massimo 30 giorni.
- **Rotazione e revoca**: ogni rinnovo legge famiglia e utente con `FOR SHARE`, consuma il refresh token con un `UPDATE` condizionale ed emette un successore nella stessa famiglia. Revocare significa aggiornare una sola riga: la famiglia (uscita, riuso) oppure la versione di sicurezza dell'utente (cambio password, disabilitazione, cambio ruoli). Un token già consumato che ricompare entro 10 secondi è una collisione tra schede e riceve `401 REFRESH_TOKEN_ROTATED`; oltre, indica un furto e revoca la famiglia (da M5).
- **Password**: hash Argon2id tramite `DelegatingPasswordEncoder`, che antepone l'identificativo dell'algoritmo all'hash e permette di cambiarlo in futuro senza invalidare le password esistenti. Gli hash simultanei sono limitati da un semaforo: oltre il limite l'accesso risponde subito `503`, così un picco di accessi non esaurisce CPU e memoria. La password si verifica fuori transazione; poi, nella transazione che crea la sessione, l'utente viene riletto con `FOR SHARE` per controllare che hash, versione e stato non siano cambiati nel frattempo.
- **Chiavi di firma**: fornite dall'esterno (file o variabile d'ambiente), mai generate all'avvio. Con chiavi generate all'avvio ogni riavvio invaliderebbe i token e due istanze non si riconoscerebbero a vicenda.

L'applicazione valida i propri token con il supporto *resource server* di Spring Security. Il giorno in cui i token li emettesse un identity provider esterno, la validazione resterebbe la stessa: cambierebbe solo la configurazione della chiave pubblica.

| Alternativa | Perché non è stata scelta |
|---|---|
| Keycloak (OIDC) | Più vicino a una banca reale, ma costa circa un giorno di configurazione e nasconde la filter chain, che è ciò che si vuole capire. |
| Sessione lato server con cookie | Più semplice e con revoca immediata. Richiede però un archivio di sessioni condiviso tra istanze e insegna meno sul modello a token, il più diffuso nelle architetture a servizi. |
| JWT a lunga durata senza refresh | Un token rubato varrebbe per giorni e non sarebbe revocabile. |
| Token in `localStorage` | Leggibile da qualunque script iniettato nella pagina. |

**Svantaggi accettati.** Un access token già emesso resta valido fino alla scadenza (10 minuti), anche dopo uscita, cambio password o revoca dei ruoli. Il blocco dei conti **non** copre questo rischio, perché un operatore può agire anche sui conti bloccati: da M5 le operazioni privilegiate e quelle che muovono denaro confrontano la versione di sicurezza del token con quella corrente ([DI-19](DESIGN_ISSUES.md#di-19--verifica-corrente-delle-autorizzazioni)). Il flusso ha più parti mobili di una sessione. Dettagli in [ADR-0008](adr/0008-autenticazione-jwt-refresh-rotation.md).

**Protezione dalla forza bruta.** Dopo 5 tentativi falliti consecutivi l'utente resta bloccato per 15 minuti; il contatore sta nel database, quindi vale per tutte le istanze. nginx limita la frequenza per indirizzo IP sugli endpoint di autenticazione. Un limitatore in memoria nell'applicazione non funzionerebbe con più istanze.

**CSRF.** Gli endpoint protetti da header `Authorization` non sono esposti a CSRF: il browser non allega l'header da solo. Gli unici endpoint autenticati da cookie sono rinnovo e uscita; li proteggono `SameSite=Strict` e il controllo dell'header `Origin`, che deve essere presente e uguale all'origine dell'applicazione.

### 9.2 Autorizzazione

L'autorizzazione ha tre livelli, tutti necessari.

| Livello | Dove | Che cosa garantisce |
|---|---|---|
| Per percorso | `SecurityFilterChain` | Tutto è negato salvo ciò che è dichiarato pubblico. `/api/v1/ops/**` richiede `OPERATOR` o `ADMIN`. |
| Per funzione | `@PreAuthorize` sui casi d'uso | Distinzioni fini tra ruoli (ad esempio: solo `ADMIN` può ritentare una consegna). |
| Per proprietà | Query e servizi | Un cliente accede solo ai propri dati. |
| Per versione di sicurezza (da M5) | Filtro su `/ops/**` e sui `POST` che muovono denaro o aprono conti | Un token emesso prima di una revoca non autorizza operazioni privilegiate. |

Il controllo di proprietà sta **nella query**: `findByIdAndOwnerUserId(accountId, currentUserId)`. Se il conto non è dell'utente la query non restituisce nulla e l'API risponde `404`, la stessa risposta di un conto inesistente. Un controllo successivo al caricamento sarebbe più facile da dimenticare e caricherebbe comunque dati altrui.

In Spring Security la catena è questa: un filtro servlet (`DelegatingFilterProxy`) passa la richiesta a `FilterChainProxy`, che sceglie la `SecurityFilterChain` adatta; il filtro del bearer token valida il JWT e deposita un oggetto `Authentication` nel `SecurityContextHolder`, da cui lo leggono `@PreAuthorize` e il codice applicativo. È l'equivalente di `UseAuthentication` e `UseAuthorization` nella pipeline di ASP.NET Core, o degli hook `onRequest` e `preHandler` di Fastify.

## 10. Gestione delle operazioni concorrenti

### 10.1 Modello di esecuzione

**Problema.** Servire molte richieste contemporanee con codice che esegue transazioni JDBC, per natura bloccanti.

**Scelta.** Spring MVC con virtual threads attivi. Ogni richiesta ha il proprio thread e il codice si scrive in modo sequenziale; quando un virtual thread si blocca sull'I/O, la JVM libera il thread di sistema sottostante.

| Alternativa | Perché non è stata scelta |
|---|---|
| WebFlux con R2DBC | Il modello reattivo rende più difficili transazioni, debug e stack trace, e non è compatibile con JPA. Il guadagno riguarda carichi con moltissime connessioni lente, non questo. |
| Spring MVC con thread di piattaforma | Funziona, ma il numero di richieste simultanee è limitato dalla dimensione del pool di thread. |

Il confronto con ciò che conosci:

- **Node.js** ha un solo thread e I/O asincrono: una funzione che blocca ferma tutti. In Spring MVC bloccare è il modo normale di lavorare, perché ogni richiesta ha il suo thread.
- **ASP.NET Core** usa `async`/`await` su un pool di thread: il compilatore spezza il metodo in continuazioni. Con i virtual threads il risultato è simile, ma lo fa la JVM a runtime e il codice resta sincrono.

**Conseguenze da conoscere:**

- Con i virtual threads il limite alla concorrenza non è più il numero di thread ma il **pool di connessioni al database** (HikariCP). Le richieste in eccesso aspettano una connessione, fino a un tempo massimo. Dimensione del pool e tempi di attesa sono parametri di progetto, da tarare con le misure.
- Su Java 21 un virtual thread che si blocca dentro un blocco `synchronized` tiene occupato il thread di sistema (*pinning*); il limite è stato rimosso da JDK 24. Va tenuto presente nel codice proprio e osservato nelle librerie.
- Il contesto di sicurezza, la transazione corrente e il contesto di log sono legati al thread (`ThreadLocal`). Corrispondono ad `AsyncLocal<T>` in .NET e ad `AsyncLocalStorage` in Node. Un lavoro passato a un altro thread non li eredita automaticamente.

Dettagli in [ADR-0009](adr/0009-spring-mvc-virtual-threads.md).

### 10.2 Concorrenza sui dati

Il protocollo completo, con il catalogo delle race condition, è nel [modello di dominio](DOMAIN_MODEL.md). In sintesi:

| Situazione | Meccanismo |
|---|---|
| Movimentazione dei conti | Lock di riga pessimistico, acquisito in ordine di identificativo, in `READ COMMITTED`. |
| Ultima difesa sui saldi | Vincolo `CHECK` sul database. |
| Modifica di entità a bassa contesa (budget) | Lock ottimistico con colonna di versione. |
| Contatori (tentativi di accesso falliti) | `UPDATE` atomico sul valore corrente, mai "leggi e riscrivi". |
| Regole su insiemi di righe (massimo 5 conti per utente) | Lock consultivo transazionale sulla chiave dell'utente. |
| Richieste duplicate | Chiave di idempotenza con vincolo di unicità. |
| Più worker sulla stessa coda | `FOR UPDATE SKIP LOCKED`. |
| Lavori pianificati con più istanze | Lock consultivo: una sola istanza per volta esegue il lavoro. |

### 10.3 Tempi massimi

Ogni attesa ha un limite, così un problema locale non diventa un blocco generale. I limiti sono di due classi.

**Richieste interattive.** I limiti sono ordinati in modo che, quando il client rinuncia, l'esito sul server sia già deciso: confermato o annullato.

| Attesa | Limite iniziale | Esito al superamento |
|---|---|---|
| Connessione dal pool | 2 s | `503 SERVICE_UNAVAILABLE` |
| Lock (di riga, consultivo, della chiave di idempotenza) | 3 s | Rollback; `503 ACCOUNT_BUSY` oppure `409 IDEMPOTENCY_IN_PROGRESS` |
| Singola istruzione SQL | non oltre la durata della transazione | Rollback, `503` |
| Durata della transazione | 5 s, imposta dal database | Rollback, `503` |
| **Tempo massimo lato server** | circa 7 s (attesa del pool più transazione) | — |
| Attesa del backend da parte del proxy | 8 s (nginx, da M5) | `504` al client; l'esito sul server è già deciso |
| Richiesta lato client | 10 s | Retry con la stessa chiave, poi "esito da verificare" |

La relazione da mantenere è **tempo massimo lato server < timeout del proxy < timeout del client**. Ogni modifica a uno di questi valori va verificata rispetto agli altri due e rispetto alla finestra di assestamento di 60 secondi usata nella verifica degli esiti ([specifica API](API_SPECIFICATION.md#8-idempotenza-ed-esiti-incerti)).

**Lavori in background** (riconciliazione, ricostruzione della proiezione, seed, caricamento di volume): limiti propri, dell'ordine dei minuti, configurati per lavoro. Non girano mai sul thread di una richiesta.

Il meccanismo con cui il database impone la durata della transazione non si presume: si sceglie in M1 con un test, tra `SET LOCAL` di `statement_timeout`, `lock_timeout` e `transaction_timeout` (PostgreSQL 17 e successivi) e il timeout di `@Transactional`, che in Spring agisce sulle singole istruzioni JDBC e non sul tempo totale. I valori sono iniziali e vanno rivisti con le misure di M10.

## 11. Elaborazione asincrona

**Problema.** Dopo un trasferimento vanno create le notifiche e aggiornata la proiezione analytics. Farlo nella stessa transazione allunga il tempo in cui i conti restano bloccati e lega il successo del bonifico a funzioni secondarie. Farlo "dopo il commit" in memoria significa perdere il lavoro se il processo si ferma in quell'istante.

**Scelta.** Transactional outbox su PostgreSQL.

1. Nella transazione del trasferimento si inserisce una riga in `outbox_event` e una riga in `outbox_delivery` per ogni consumatore registrato per quel tipo di evento.
2. Un worker interno all'applicazione elabora le consegne una alla volta. Ogni consegna viene **acquisita** con `FOR UPDATE SKIP LOCKED`, **elaborata** dal consumatore e **marcata** come completata nella stessa transazione, così il lock resta valido per tutto il lavoro. Un "gruppo" di consegne è un ciclo di queste transazioni, non un prelievo in blocco seguito da elaborazioni separate: in quel caso i lock si libererebbero al commit del prelievo, prima del lavoro.
3. In caso di errore la transazione viene annullata e la consegna è ripianificata con attesa crescente, con un aggiornamento condizionale che non può riportare in attesa una consegna già completata da un altro worker. Dopo 10 tentativi la consegna passa allo stato `DEAD` e resta visibile nella sezione operativa.
4. Il protocollo completo è in [DI-21](DESIGN_ISSUES.md#di-21--protocollo-del-worker-delloutbox) e si chiude prima di M6.

**Garanzie.**

- Un evento esiste se e solo se la transazione di business è stata confermata.
- La consegna è *at-least-once*. Poiché i consumatori scrivono sullo stesso database e la marcatura avviene nella stessa transazione, gli effetti sono applicati una sola volta. I consumatori restano comunque idempotenti (vincoli di unicità sull'identificativo dell'evento) come seconda difesa.
- **Non c'è garanzia di ordine** tra eventi. I consumatori sono progettati per non dipenderne: inseriscono righe indipendenti o ricalcolano uno stato dal dato corrente.

| Alternativa | Perché non è stata scelta |
|---|---|
| Kafka o RabbitMQ | Un componente in più da gestire. Soprattutto, non elimina l'outbox: per pubblicare su un broker in modo affidabile serve comunque scrivere l'evento nella transazione di business. Il broker è quindi un'aggiunta successiva, alimentata dall'outbox. |
| Eventi in memoria (`@Async`, `@TransactionalEventListener`) | Persi se il processo si ferma tra il commit e l'esecuzione. |
| Registro eventi di Spring Modulith | Fa una cosa simile con meno codice, ma nasconde il meccanismo che il progetto vuole rendere esplicito e lascia da gestire la riconsegna con più istanze. |
| `LISTEN`/`NOTIFY` di PostgreSQL | Utile per ridurre la latenza del polling, non per l'affidabilità. Possibile ottimizzazione futura. |

**Svantaggi accettati.** Latenza pari all'intervallo di polling (1 secondo iniziale); capacità limitata da quella del database; tabelle da ripulire periodicamente. Dettagli in [ADR-0007](adr/0007-transactional-outbox.md).

**Lavori pianificati.** Riconciliazione notturna, pulizia delle consegne completate (dopo 7 giorni), delle chiavi di idempotenza scadute e dei refresh token scaduti. Con più istanze un lock consultivo di PostgreSQL fa sì che una sola istanza esegua ciascun lavoro.

**Lavori su richiesta** (riconciliazione avviata da un operatore, ricostruzione della proiezione, seed via API). Rispondono `202` e devono avere una risorsa di stato durevole, che sopravviva a un riavvio dell'applicazione e non duplichi gli effetti. Il meccanismo, una piccola tabella di lavori su PostgreSQL senza framework di workflow, si chiude prima di M7 in [DI-24](DESIGN_ISSUES.md#di-24--lavori-in-background-durevoli).

## 12. Logging, metriche e osservabilità

### 12.1 Log

- Formato JSON strutturato (supporto nativo di Spring Boot, Elastic Common Schema), una riga per evento. È il default; i profili `local` e `test` usano il testo, con l'identificativo di richiesta tra parentesi quadre.
- Una riga per richiesta, alla fine: metodo, percorso senza query string, stato e durata misurata con un orologio monotono. Nel JSON sono anche campi separati (`httpMethod`, `path`, `status`, `durationMs`, `errorType`).
- Ogni riga porta l'identificativo di richiesta (`X-Request-Id`, generato se assente) e, dopo l'autenticazione, l'identificativo utente. Lo stesso identificativo compare nelle risposte di errore e nell'audit.
- Non si registrano mai password, token, chiavi di idempotenza complete o corpi delle richieste di autenticazione.
- Il log serve alla diagnosi tecnica. Il registro di audit è un'altra cosa: sta nel database, è strutturato per attore e risorsa, ed è parte del prodotto.

### 12.2 Metriche

Spring Boot Actuator espone le metriche tramite Micrometer in formato Prometheus. Oltre a quelle automatiche (HTTP, JVM, pool di connessioni HikariCP) il sistema ne definisce di proprie. Tutte implementate in M9 e verificate da `MetricsIT`:

| Metrica | Tipo | Etichette | Che cosa risponde |
|---|---|---|---|
| `bankingsim.transfers.posted` | contatore | `type`, `channel` | Quanti trasferimenti vengono registrati? Incrementato **dopo il commit**, mai per una transazione annullata. |
| `bankingsim.transfers.amount` | contatore (centesimi) | `type`, `channel`, `currency` | Quanto denaro simulato si muove? |
| `bankingsim.transfers.rejected` | contatore | `reason` (codice di errore) | Perché vengono rifiutati? Un passo del seed già applicato non conta come rifiuto. |
| `bankingsim.transfer.duration` | timer con istogramma | `outcome` | Quanto dura la registrazione, lock inclusi? |
| `bankingsim.ledger.lock.wait` | timer con istogramma | nessuna | Quanto si aspetta per i lock sui conti? |
| `bankingsim.idempotency.replays` | contatore | `operation` | Quante richieste sono ripetizioni? |
| `bankingsim.outbox.pending` | gauge | `handler` | Quante consegne sono in attesa? |
| `bankingsim.outbox.oldest.pending.age` | gauge (secondi) | `handler` | Di quanto è in ritardo l'elaborazione asincrona? |
| `bankingsim.outbox.dead` | gauge | `handler` | Ci sono consegne abbandonate? |
| `bankingsim.outbox.deliveries` | contatore | `handler`, `outcome` | Le consegne riescono, vengono ritentate o abbandonate? |
| `bankingsim.outbox.lag` | timer con istogramma | `handler` | Quanto passa tra il fatto e la sua elaborazione (NFR-P4)? |
| `bankingsim.reconciliation.mismatches` | gauge | nessuna | L'ultima riconciliazione ha trovato scostamenti? |
| `bankingsim.reconciliation.last.run.age` | gauge (secondi) | nessuna | Da quanto non gira? |
| `bankingsim.reconciliation.runs` | contatore | `status` | Quante esecuzioni, con quale esito? |
| `bankingsim.auth.logins` | contatore | `outcome` | Ci sono picchi di accessi falliti o di blocchi? |
| `bankingsim.auth.refreshes` | contatore | `outcome` | Ci sono riusi di refresh token (ADR-0008)? |

Regole, verificate dai test:

- **Mai identificativi come etichette.** Utenti, conti, email, chiavi di idempotenza e importi creerebbero una serie per valore e porterebbero dati personali in un sistema che non è fatto per custodirli. Le etichette sono insiemi chiusi definiti nel codice; l'URI HTTP è il template della rotta (`/api/v1/accounts/{accountId}`). Vale anche per le metriche automatiche: i gauge del disco di Spring Boot indicano la cartella misurata relativa a quella di lavoro (`.`), non il percorso assoluto, che conterrebbe l'utente del sistema operativo e le cartelle della macchina. `MetricsIT` legge lo scrape e fallisce se trova un UUID, un numero di conto, un'email o un'etichetta fuori dall'elenco ammesso.
- **Le serie esistono da subito, a zero.** Un contatore creato al primo evento parte da 1 e `increase()` di Prometheus non vede quel primo incremento. Le combinazioni di etichette, che sono insiemi chiusi, sono registrate all'avvio.
- **Gli stati si leggono dal database, i fatti si contano in memoria.** Le gauge di outbox e riconciliazione interrogano le tabelle (incluso ciò che hanno fatto altre istanze), con una cache di 5 secondi condivisa da tutte le gauge della stessa query; se il database non risponde riportano NaN, cioè "dato assente", non un valore rassicurante. I contatori sono per istanza e ripartono da zero al riavvio: le dashboard usano `rate` e `increase`, che gestiscono i reset.

Prometheus e Grafana girano in Docker Compose con il profilo `observability`, legati a 127.0.0.1 (Prometheus 9090, Grafana 3300). Le dashboard sono file versionati in `infra/observability/grafana/dashboards`, caricati all'avvio e non modificabili dall'interfaccia: una dashboard tecnica (richieste/s, latenza p95, errori HTTP, connessioni attive e in attesa, durata delle registrazioni, attesa e contesa dei lock, JVM) e una operativa (bonifici e importi simulati, rifiuti, stato dell'outbox e ritardo degli eventi, esito della riconciliazione, accessi). Ciò che non ha una sorgente (notifiche, rate limit, budget) è elencato in un pannello con la dipendenza mancante, non simulato.

### 12.3 Salute

Due sonde distinte: *liveness* (il processo è vivo) e *readiness* (può ricevere traffico, cioè raggiunge il database). Gli endpoint di Actuator stanno su una porta di gestione separata (8091, `BANKINGSIM_MANAGEMENT_PORT`), legata a 127.0.0.1 (`BANKINGSIM_MANAGEMENT_ADDRESS`) e non pubblicata dal reverse proxy: sulla porta dell'applicazione `/actuator/**` non esiste. Sono esposti solo `health` (con `liveness` e `readiness`, senza dettagli sui componenti) e `prometheus`; la catena di sicurezza vale anche sulla porta di gestione, quindi ogni altro endpoint risponde 401. I test d'integrazione usano un solo server su porta casuale: la porta separata è dichiarata in un documento di `application.yml` attivo per tutti i profili tranne `test`.

Lo spegnimento è ordinato (NFR-R3): su SIGTERM il server smette di accettare richieste e lascia finire quelle in corso per al massimo 20 secondi per fase; lo scheduler attende fino a 10 secondi che una consegna dell'outbox in corso faccia commit. Una consegna interrotta viene annullata e ripresa al riavvio.

### 12.4 Tracing distribuito

Non incluso nella v1. In un monolite con un solo database l'identificativo di richiesta nei log copre quasi tutta l'utilità del tracing. Diventa necessario quando una richiesta attraversa più processi.

## 13. Deployment e scalabilità

### 13.1 Ambienti

| Ambiente | Come gira |
|---|---|
| Sviluppo | Backend e frontend avviati dall'IDE o da riga di comando; PostgreSQL in Docker. |
| Demo del nucleo (M4) | Come lo sviluppo: PostgreSQL in Docker, backend avviato con il profilo `demo`, frontend con il proxy di sviluppo di Vite. |
| Ambiente completo (da M5) | Tutto in Docker Compose: database, applicazione, nginx con la SPA; Prometheus e Grafana da M9. |
| Test | PostgreSQL avviato da Testcontainers per ogni esecuzione. |

La v1 non prevede un ambiente cloud. Per la stessa ragione **TLS non è configurato** nella demo locale: in un ambiente reale terminerebbe sul reverse proxy.

### 13.2 Immagine e pipeline

- Immagine del backend costruita in due stadi (build con Maven, esecuzione su JRE), con utente non privilegiato.
- La CI esegue: build e test del backend (inclusi i test con Testcontainers e il test di architettura), lint, type-check, test e build del frontend; da M5 anche controllo di allineamento del contratto OpenAPI e build delle immagini.
- Configurazione tramite variabili d'ambiente e profili Spring (`local`, `test`, `demo`, `prod`). Nessun segreto nel repository.

### 13.3 Scalabilità: che cosa il progetto afferma

**Afferma, e verifica:** le istanze applicative sono senza stato e intercambiabili. Lo dimostra l'esecuzione con due istanze dietro nginx (M11): i token valgono su entrambe, l'outbox non elabora due volte, i lavori pianificati non si sovrappongono.

**Non afferma:** quante richieste al secondo regge il sistema in generale. Il [rapporto di misura di M10](PERFORMANCE_REPORT.md) dà i numeri di un portatile, con i loro limiti: per esempio 271 bonifici al secondo con p95 di 264 ms a 50 utenti virtuali su conti indipendenti.

**Limiti noti del progetto:**

- Il database è l'unico componente con stato: scala in verticale ed è il collo di bottiglia finale.
- I movimenti sullo stesso conto sono serializzati dal lock di riga. Un conto molto usato (una controparte che riceve molti pagamenti) limita la capacità di quel conto, non del sistema.
- Aggiungere istanze applicative non aiuta se il limite è il pool di connessioni o il database.

Le leve successive (repliche in lettura, partizionamento del ledger, cache) sono in [roadmap](PRODUCT_REQUIREMENTS.md#93-roadmap-oltre-la-v1) con la condizione che le giustifica. Kubernetes non è nella v1: orchestrare un'applicazione e un database su una macchina sola non risolverebbe alcun problema esistente.

## 14. Sicurezza trasversale

Rischi principali, con riferimento alla OWASP API Security Top 10 (2023), e controllo adottato.

| Rischio | Controllo |
|---|---|
| Accesso a oggetti altrui (API1) | Proprietà verificata nella query; `404` indistinguibile; test di accesso incrociato su ogni endpoint; tentativi tracciati nell'audit (da M5). |
| Autenticazione debole (API2) | Argon2id, token brevi con profilo verificato (algoritmo, emittente, destinatario, claim), rotazione con rilevamento del riuso, revoca atomica, blocco temporaneo, limitazione di frequenza. |
| Esposizione o modifica di campi non previsti (API3) | DTO espliciti in ingresso e in uscita, mai entità serializzate; proprietà JSON sconosciute rifiutate. |
| Consumo illimitato di risorse (API4) | Limite alla dimensione delle pagine e delle richieste, tempi massimi, limite agli hash simultanei, limitazione di frequenza su nginx. |
| Accesso a funzioni riservate (API5) | Negazione predefinita, ruoli per percorso e per funzione, matrice di test. |
| Configurazione insicura (API8) | Actuator su porta separata, documentazione OpenAPI disattivata in produzione, header di sicurezza su nginx, nessuno stack trace nelle risposte. |
| Iniezione SQL | Solo query parametriche, anche nel SQL nativo. |
| Manomissione dei dati contabili | Privilegi del database: nessun `UPDATE` o `DELETE` su registrazioni e audit. |

## 15. Strategia di test

| Livello | Strumenti | Che cosa verifica |
|---|---|---|
| Unità | JUnit 5, AssertJ | Regole di dominio: `Money`, validazioni, calcolo delle registrazioni, numero di conto. |
| Integrazione con database | `@SpringBootTest` o test di modulo, Testcontainers | Casi d'uso transazionali, vincoli, query, migrazioni. |
| Vincoli del database | Scritture deliberatamente errate con l'utente applicativo | Trigger della partita doppia, chiavi esterne composte, privilegi di tabella e di colonna, assenza di chiavi esterne tra schemi. |
| Concorrenza | Interleaving forzati con lock tenuti dalla connessione del test e attesa osservata in `pg_stat_activity`; thread paralleli ripetuti | Assenza di doppie spese, deadlock, duplicati; riconciliazione a fine test. |
| Guasti | Filtro di test che scarta la risposta dopo il commit; arresto reale del processo (da M6) | Recupero degli esiti incerti; riconsegna dell'outbox; lavori interrotti. |
| Browser attraverso il proxy | Playwright con nginx (da M5) | Cookie, rinnovo tra schede, stessa origine. |
| API | MockMvc con la filter chain reale | Codici HTTP, formato degli errori, validazione, autorizzazione per ruolo e per proprietà. |
| Architettura | Spring Modulith | Confini e assenza di cicli tra moduli. |
| Frontend | Vitest, Testing Library | Logica dei componenti, gestione di errori e stati di caricamento. |
| End-to-end | Playwright | Un percorso: accesso, bonifico, verifica nell'estratto. |
| Carico | k6 | Scenari dichiarati, risultati nel rapporto di misura. |

I test usano sempre PostgreSQL reale. Un database in memoria come H2 ha regole di lock e dialetto SQL diversi: un test di concorrenza verde su H2 non direbbe nulla sul comportamento reale.

## 16. Rischi e debito consapevole

| Rischio | Probabilità | Contromisura |
|---|---|---|
| Lo scope supera il tempo. | Alta | Due livelli della v1, ordine di rinuncia dichiarato, revisione del perimetro dopo la demo. |
| Una parte delle regole contabili sta in PL/pgSQL (trigger differito), meno visibile a chi legge solo Java. | Accettato | Documentata nel modello di dominio; test dedicati che scrivono dati errati di proposito. |
| Librerie esterne al BOM non allineate a Spring Boot 4.1. | Verificato | Verificate in M0: Spring Modulith 2.1.2 e springdoc-openapi 3.2.0 sono compilate contro Spring Boot 4.1.2. Nessun ripiego ([ADR-0001](adr/0001-modular-monolith.md#note-di-implementazione), [ADR-0011](adr/0011-contratto-api.md#note-di-implementazione)). |
| Comportamenti inattesi di Hibernate (query nascoste, stato non aggiornato dopo un lock). | Media | Regole della sezione 8.3; conteggio delle query nei test; log SQL in sviluppo. |
| Un conto molto usato limita la capacità sotto carico. | Certa | Misurato in M10: a 50 bonifici al secondo verso un conto caldo, le richieste su conti indipendenti arrivano a p95 1,6 s; in una raffica ricevono `503`. Mitigazione da decidere in [DI-23](DESIGN_ISSUES.md#di-23--contesa-sul-pool-e-limiti-di-concorrenza). |
| Il formato dei payload nell'outbox cambia nel tempo. | Bassa nella v1 | Ogni evento porta una versione dello schema. |
| Entità di dominio accoppiate a JPA. | Accettato | Scelta deliberata (sezione 5.3). |
| Controllo degli accessi dimenticato su un nuovo endpoint. | Media | Negazione predefinita; la matrice di test fallisce per endpoint non classificati. |

## 17. Mappa dei concetti

| Spring | .NET | Node.js |
|---|---|---|
| `ApplicationContext`, bean | `IServiceProvider`, servizi registrati | Nessun container standard (NestJS ne ha uno) |
| Bean *singleton* per impostazione predefinita | Servizi spesso *scoped* per richiesta | Moduli come singleton |
| Auto-configurazione e *starter* | `WebApplication.CreateBuilder`, metodi `AddXxx` | — |
| `@ConfigurationProperties` | `IOptions<T>` | Variabili d'ambiente validate con uno schema |
| `SecurityFilterChain` | Pipeline di middleware | Hook di Fastify, middleware di Express |
| `@PreAuthorize` | `[Authorize(Policy = …)]` | `preHandler` sulla rotta |
| `@Transactional` (proxy AOP) | `TransactionScope`, transazione del `DbContext` | `knex.transaction`, `$transaction` di Prisma |
| `EntityManager`, persistence context | `DbContext`, change tracker | `EntityManager` di TypeORM |
| Flyway | EF Migrations, DbUp | Migrazioni di Knex o Prisma |
| `@RestControllerAdvice`, `ProblemDetail` | Middleware di gestione eccezioni, `ProblemDetails` | `setErrorHandler` |
| Bean Validation | DataAnnotations, FluentValidation | Zod, JSON Schema |
| `@Scheduled` | `BackgroundService` | `node-cron` |
| Actuator, Micrometer | Health checks, metriche OpenTelemetry | `prom-client` |
| Virtual threads | `async`/`await` sul thread pool | Event loop |
| `ThreadLocal` (sicurezza, transazione, log) | `AsyncLocal<T>` | `AsyncLocalStorage` |
| `sealed interface` e `switch` sui tipi (risultati dei casi d'uso) | Gerarchie chiuse con pattern matching | Unioni discriminate in TypeScript |
| Maven, `pom.xml` | MSBuild, `.csproj`, NuGet | npm, `package.json` |

La differenza che sorprende di più chi arriva da .NET: in Spring i servizi sono singleton e lo stato per richiesta (utente, transazione) non sta negli oggetti ma nel thread. Per questo `@Transactional` funziona tramite un proxy che apre la transazione prima di chiamare il metodo, e per questo una chiamata interna alla stessa classe, che non passa dal proxy, non apre nessuna transazione.
