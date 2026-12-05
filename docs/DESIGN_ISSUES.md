# Transactional Banking Simulator — Questioni di progettazione

> **Stato:** 1.0
>
> **Documenti collegati:** [Requisiti](PRODUCT_REQUIREMENTS.md) · [Architettura](SOFTWARE_ARCHITECTURE.md) · [Modello di dominio](DOMAIN_MODEL.md) · [Specifica API](API_SPECIFICATION.md) · [Piano di implementazione](IMPLEMENTATION_PLAN.md) · [ADR](adr/README.md)

Questo registro raccoglie le criticità emerse dalla revisione della Fase 0 e le tiene legate alle milestone in cui vanno chiuse. Serve a non perdere una decisione rinviata, e a non iniziare una milestone con un problema noto ancora aperto.

## Come si usa

**Origine delle voci.** La Fase 0 è stata sottoposta a una revisione indipendente. Le osservazioni del report sono indicate con C1…C19; quelle aggiunte nella verifica del report con N1…N8. Le direzioni di soluzione sono state approvate prima dell'implementazione.

**Stati.**

| Stato | Significato |
|---|---|
| Risolta nei documenti | Decisione presa e scritta nei documenti principali. Va verificata con i test indicati nella milestone di gate. |
| Aperta | Direzione approvata, ma dettagli e test da completare prima della milestone di gate. |
| Chiusa | Implementata e verificata dai test. |
| Rinviata | Spostata oltre la v1, con motivazione scritta. |

**Regola.** Una questione con gate in una milestone deve essere almeno "Risolta nei documenti" prima che la milestone inizi, e "Chiusa" o "Rinviata" quando la milestone termina. Chiudere una questione aperta significa riportare la decisione nei documenti principali e negli ADR, non lasciarla solo qui.

## Indice

| ID | Questione | Origine | Gate | Stato |
|---|---|---|---|---|
| DI-01 | Partita doppia garantita dal database | C4, N | M1 | Chiusa |
| DI-02 | Colonne immutabili del conto | N1 | M1 | Chiusa |
| DI-03 | Conti di sistema come beneficiari | N2 | M1 | Chiusa |
| DI-04 | Letture scalari prima del lock | Report | M1 | Chiusa |
| DI-05 | [Gerarchia dei tempi massimi](#di-05--durata-totale-della-transazione) | N5 | M1 | Aperta |
| DI-06 | Nessuna chiave esterna tra schemi | N7 | M0 | Chiusa |
| DI-07 | Interfacce con nome di Spring Modulith | N8 | M0 | Chiusa |
| DI-08 | Risposta salvata e replay identico | C6 | M3 | Risolta nei documenti |
| DI-09 | Idempotenza nel servizio applicativo | N3 | M3 | Chiusa |
| DI-10 | Finestra di conservazione delle chiavi | N4 | M3 | Risolta nei documenti |
| DI-11 | Verifica e recupero degli esiti incerti | C7 | M3, M4 | Risolta nei documenti |
| DI-12 | Profilo dell'access token | C12 | M2 | Chiusa |
| DI-13 | Esiti di sicurezza confermati anche con risposta negativa | C1 | M2, M5 | Chiusa |
| DI-14 | Famiglie di sessione e versione di sicurezza | C2 | M2 | Risolta nei documenti |
| DI-15 | Limite agli hash simultanei | C15 | M2 | Chiusa |
| DI-16 | Seed idempotente | C18 | M4 | Risolta nei documenti |
| DI-17 | Livelli e punti di controllo | C19, N6 | Ogni milestone | Risolta nei documenti |
| DI-18 | [Rinnovo della sessione tra più schede](#di-18--rinnovo-della-sessione-tra-più-schede) | C9 | M5 | Aperta |
| DI-19 | [Verifica corrente delle autorizzazioni](#di-19--verifica-corrente-delle-autorizzazioni) | C3 | M5 | Aperta |
| DI-20 | [Audit degli accessi mascherati da `404`](#di-20--audit-degli-accessi-mascherati-da-404) | C14 | M5 | Chiusa |
| DI-21 | [Protocollo del worker dell'outbox](#di-21--protocollo-del-worker-delloutbox) | C5 | M6 | Aperta |
| DI-22 | [Contratto degli eventi interni](#di-22--contratto-degli-eventi-interni) | C13 | M6 | Chiusa |
| DI-23 | [Contesa sul pool e limiti di concorrenza](#di-23--contesa-sul-pool-e-limiti-di-concorrenza) | C15 | M6, M9, M10 | Aperta |
| DI-24 | [Lavori in background durevoli](#di-24--lavori-in-background-durevoli) | C10 | M7 | Aperta |
| DI-25 | [Contratti della sezione operativa](#di-25--contratti-della-sezione-operativa) | C13 | M7 | Aperta |
| DI-26 | [Avvisi di budget mancanti](#di-26--avvisi-di-budget-mancanti) | C8 | M8 (livello 2) | Aperta |
| DI-27 | [Ricostruzione e backfill della proiezione](#di-27--ricostruzione-e-backfill-della-proiezione) | C11 | M8 | Aperta |
| DI-28 | [Storni nelle analisi](#di-28--storni-nelle-analisi) | C17 | M8 | Aperta |
| DI-29 | [Generatore di storico idempotente](#di-29--generatore-di-storico-idempotente) | C18 | M8 | Chiusa |
| DI-30 | [Prestazioni dell'estratto filtrato](#di-30--prestazioni-dellestratto-filtrato) | C16 | M10 | Aperta |
| DI-31 | [Caricamento massivo isolato](#di-31--caricamento-massivo-isolato) | C18 | M10 | Chiusa |
| DI-32 | Strategia di test rafforzata | Report | Da M0 | Risolta nei documenti |
| DI-33 | [Nome dell'intestatario nelle risposte del ledger](#di-33--nome-dellintestatario-nelle-risposte-del-ledger) | M3 | M5 | Chiusa |
| DI-34 | [Blocco deliberato ed enumerazione tramite il blocco](#di-34--blocco-deliberato-ed-enumerazione-tramite-il-blocco) | M5 | M5 | Aperta |

## Risolte nella documentazione della Fase 0

Ogni riga dice dove sta la decisione e quale verifica la chiude.

| ID | Decisione | Dove è documentata | Verifica |
|---|---|---|---|
| DI-01 | Chiavi esterne composte `(account_id, currency)`; *constraint trigger* differito che al commit verifica un addebito sull'ordinante e un accredito sul beneficiario con importo e valuta del trasferimento; tabella di chi garantisce ogni invariante; risposta operativa a una riconciliazione fallita. | [Dominio §4.2, §4.5, §7](DOMAIN_MODEL.md#7-invarianti-del-dominio); [ADR-0003](adr/0003-ledger-partita-doppia.md) | M1: scritture errate deliberate falliscono al commit; riconciliazione con scostamenti introdotti. **Chiusa** (M1): `LedgerConstraintsIT` (tre coppie errate: gli `INSERT` riescono, il `COMMIT` fallisce con `23514`); `ReconciliationIT` (saldi alterati +x/−x: esito `FAILED` con i due conti). |
| DI-02 | Privilegi di `UPDATE` per colonna su `account`; `updatable = false` sulle colonne immutabili. | [Dominio §4.2](DOMAIN_MODEL.md#42-schema-ledger); [Architettura §8.4](SOFTWARE_ARCHITECTURE.md#84-migrazioni-e-privilegi); [ADR-0010](adr/0010-jpa-hibernate-e-flyway.md) | M1: `UPDATE` della valuta come utente applicativo fallisce. **Chiusa** (M1): `LedgerConstraintsIT` rifiuta con `42501` l'`UPDATE` di valuta, intestatario, numero, tipo, `accepts_customer_transfers` e saldo minimo; le entità usano `updatable = false`. |
| DI-03 | Colonna immutabile `accepts_customer_transfers`; `WORLD` non riceve bonifici dai clienti. | [Dominio §4.2, §6.1](DOMAIN_MODEL.md#61-partita-doppia); [API §11.4–11.5](API_SPECIFICATION.md); requisiti FR-TR-01, US-05 | M1 e M3: bonifico verso `WORLD` respinto con `422`. **Chiusa per M1**: `LedgerPostingIT` respinge il bonifico verso `WORLD` con `DESTINATION_ACCOUNT_UNAVAILABLE` senza modifiche; resta da verificare in M3 attraverso l'API. |
| DI-04 | Le letture prima del lock usano proiezioni su colonne immutabili, mai entità `Account`. | [Dominio §6.3, §8.2, RC-03](DOMAIN_MODEL.md#63-registrazione-di-un-trasferimento); [ADR-0005](adr/0005-lock-pessimistico-ordinato.md) | M1: RC-03 esteso. **Chiusa** (M1): le letture prima del lock sono proiezioni (`AccountRef`); `LedgerConcurrencyIT` forza due pagamenti in coda sullo stesso conto e verifica che il secondo usi il saldo lasciato dal primo. Non è automatizzata l'asserzione che il persistence context non contenga `Account` prima del lock. |
| DI-05 | Due classi di tempi; tempo massimo lato server < timeout del proxy < timeout del client; meccanismo scelto con un test. | [Architettura §10.3](SOFTWARE_ARCHITECTURE.md#103-tempi-massimi); [ADR-0005](adr/0005-lock-pessimistico-ordinato.md), [ADR-0009](adr/0009-spring-mvc-virtual-threads.md) | M1: test sui limiti di lock e di transazione. **Aperta dopo M1:** `lock_timeout` di 3 s e `statement_timeout` di 5 s per transazione sono verificati (`LedgerConcurrencyIT`); la durata **totale** della transazione non è imposta da un'unica impostazione del database (`transaction_timeout` termina la sessione). Vedi [ADR-0005](adr/0005-lock-pessimistico-ordinato.md#note-di-implementazione). Da decidere entro M10, con le misure. |
| DI-06 | Nessuna chiave esterna tra schemi. | [Architettura §8.2](SOFTWARE_ARCHITECTURE.md#82-uno-schema-per-modulo); [Dominio §4](DOMAIN_MODEL.md#4-schema-logico-del-database); [ADR-0001](adr/0001-modular-monolith.md) | M0: test su `pg_constraint`. **Chiusa** (M0, incremento 3): `SchemaBoundariesIT` è verde e, con una sonda annullata a fine test, distingue una chiave esterna dentro un modulo (ammessa) da una tra moduli (segnalata). |
| DI-07 | `@NamedInterface` sui sotto-package esposti di `platform`. | [Architettura §5.2](SOFTWARE_ARCHITECTURE.md#52-dipendenze-ammesse); [ADR-0001](adr/0001-modular-monolith.md#note-di-implementazione) | M0: test di architettura verde; violazione deliberata rossa. **Chiusa** (M0, incremento 4). `platform.web`, `platform.security` e `platform.time` sono dichiarate; `idempotency` e `outbox` si aggiungono in M3 e M6. `ModularityTest` è verde: riconosce gli otto moduli, le tre interfacce con nome e le dipendenze consentite. Sulla fixture rifiuta l'uso di un interno di `platform`, una dipendenza non dichiarata e un ciclo. Una dipendenza vietata temporanea nel codice di produzione ha fatto fallire `verify()`. |
| DI-08 | Risposta salvata nella stessa transazione: codice, `Location`, corpo esatto (`text`); il controller invia sempre il corpo salvato. | [Dominio §4.3, §10](DOMAIN_MODEL.md#10-richieste-duplicate-retry-ed-esiti-incerti); [API §8.2](API_SPECIFICATION.md#82-semantica); [ADR-0006](adr/0006-idempotenza.md) | M3: replay byte per byte dopo modifiche a saldo e nomi. |
| DI-09 | Chiamata esplicita nel servizio applicativo, dentro la transazione, con lock consultivo della chiave. | [Dominio §10.2](DOMAIN_MODEL.md#102-meccanismo); [Architettura §5.3](SOFTWARE_ARCHITECTURE.md#53-struttura-interna-di-un-modulo); [ADR-0006](adr/0006-idempotenza.md) | M3: eccezione dopo l'inizio non lascia né chiave né effetto. **Chiusa** (M3): `BankingApiIT` — un bonifico respinto (`INSUFFICIENT_FUNDS`) non consuma la chiave, che dopo un deposito esegue il bonifico; chiave, posting e risposta salvata stanno in un'unica transazione (`IdempotencyService`). |
| DI-10 | Chiave onorata per almeno 24 ore; finché è presente resta valida; dopo la pulizia una richiesta è nuova. | [Dominio §10.1](DOMAIN_MODEL.md#101-semantica-dellidempotenza); [API §8.2](API_SPECIFICATION.md#82-semantica) | M3: orologio +25 ore prima e dopo la pulizia. |
| DI-11 | Record minimo in `localStorage`; `GET /idempotency-keys/{key}` con `COMPLETED`, `IN_PROGRESS`, `404`; finestra di assestamento di 60 secondi; limite di 23 ore; nessuna esecuzione implicita. | [API §8.3–8.4](API_SPECIFICATION.md#84-obblighi-del-client); [Dominio §10.3](DOMAIN_MODEL.md#103-verifica-di-un-esito-incerto); [Architettura §7](SOFTWARE_ARCHITECTURE.md#7-comunicazione-tra-frontend-e-backend); requisiti FR-TR-10, US-06; [ADR-0006](adr/0006-idempotenza.md) | M3: RC-25, risposta persa. M4: macchina a stati del client. |
| DI-12 | Profilo del token: solo RS256, `typ: at+jwt`, `kid`; claim obbligatorie `iss`, `aud`, `sub`, `iat`, `exp`, `jti`, `roles`, `av`; tolleranza di 30 secondi; `Origin` obbligatorio su rinnovo e uscita; `Cache-Control: no-store`. | [ADR-0008](adr/0008-autenticazione-jwt-refresh-rotation.md); [Architettura §9.1](SOFTWARE_ARCHITECTURE.md#91-autenticazione); [API §2.1, §11.1](API_SPECIFICATION.md#21-autenticazione) | M2: test del profilo. **Chiusa** (M2): `AccessTokenProfileIT` accetta un token con il profilo giusto e rifiuta firma alterata, HS256 e `none`, altra chiave, `typ`, `iss`, `aud` errati, claim mancanti (anche `iat`, che Spring Security altrimenti ricostruirebbe) e scadenza oltre la tolleranza. |
| DI-13 | I casi d'uso di autenticazione restituiscono un risultato (`sealed interface`) e confermano contatore, blocco, revoca e audit; il controller traduce in `401` o `429`. | [Architettura §5.3](SOFTWARE_ARCHITECTURE.md#53-struttura-interna-di-un-modulo); [ADR-0008](adr/0008-autenticazione-jwt-refresh-rotation.md), [ADR-0012](adr/0012-audit-sincrono-e-immutabilita.md) | M2: contatore visibile da una nuova connessione. M5: blocco e revoca per riuso. **Verificato in M5** per blocco e revoca: `LoginLockoutIT` e `RefreshReuseIT` leggono da una nuova connessione `locked_until` e `revoked_reason = 'REUSE_DETECTED'`, confermati nonostante le risposte `429` e `401`. **Audit aggiunto in M5**: accessi falliti, blocco e riuso scrivono la propria voce nella stessa transazione della modifica (`AuditIT`). |
| DI-14 | `refresh_token_family` con revoca su una riga; `security_version` sull'utente; rinnovo con `FOR SHARE` su famiglia e utente; accesso con ricontrollo di hash, versione e stato. | [Dominio §4.1, §11, RC-23, RC-24](DOMAIN_MODEL.md#41-schema-identity); [Architettura §9.1](SOFTWARE_ARCHITECTURE.md#91-autenticazione); [ADR-0008](adr/0008-autenticazione-jwt-refresh-rotation.md) | M2: RC-23, RC-24. |
| DI-15 | Semaforo sugli hash Argon2 simultanei; oltre il limite `503` immediato. | [Architettura §9.1](SOFTWARE_ARCHITECTURE.md#91-autenticazione); [API §11.1](API_SPECIFICATION.md#111-autenticazione) | M2: accessi oltre il limite. **Chiusa** (M2): `PasswordHashingTest` — senza permessi liberi hash e verifica rispondono subito "occupato", tradotto in `503` con `Retry-After`. |
| DI-16 | Seed con passi idempotenti per chiave naturale, protetti dai lock del dominio; deposito iniziale con precondizione sul progressivo. | [Piano M4](IMPLEMENTATION_PLAN.md#m4--frontend-minimo-e-demo); [Dominio RC-26](DOMAIN_MODEL.md#9-catalogo-delle-race-condition) | M4: due seed simultanei, arresti, totali attesi. |
| DI-17 | Fase 1 e livelli 1 e 2; punti di controllo legati alle milestone; ordine di rinuncia; criterio della demo in locale. | [Piano §2, §6](IMPLEMENTATION_PLAN.md#2-panoramica); [Requisiti §9](PRODUCT_REQUIREMENTS.md#9-ambito-della-prima-release-e-roadmap) | A ogni milestone: punti di controllo del piano (§2.2). |
| DI-32 | Interleaving forzati con lock tenuti dal test; filtro che scarta la risposta dopo il commit; arresti reali del processo; Playwright attraverso nginx. | [Architettura §15](SOFTWARE_ARCHITECTURE.md#15-strategia-di-test); [ADR-0013](adr/0013-test-con-postgresql-reale.md); [Dominio §9](DOMAIN_MODEL.md#9-catalogo-delle-race-condition) | Da M0, in ogni milestone. M0: PostgreSQL reale con gli utenti di produzione (ADR-0013) e strumenti per gli interleaving forzati, `LockHolder` e `PgActivity`, verificati da `InterleavingToolsIT`. Restano da realizzare nelle milestone indicate il filtro della risposta persa (M3), gli arresti reali (M6) e Playwright (M5). |

## Aperte

### DI-05 — Durata totale della transazione

- **Gate:** M1, riaperta dopo M1; analisi aggiornata in seguito. Resta aperta: nessuna soluzione è ancora coerente **e** verificata.
- **Che cosa è imposto oggi** (verificato da `LedgerConcurrencyIT` e dai test di idempotenza):
  - **attesa di una connessione dal pool:** 2 s (`spring.datasource.hikari.connection-timeout`), poi `SQLTransientConnectionException`;
  - **attesa di un lock:** `SET LOCAL lock_timeout = '3000ms'` (`TransactionLimits`, `IdempotencyService`), **per ogni singolo lock**: le righe dei conti e il lock consultivo della chiave di idempotenza. Oltre il limite SQLState `55P03`, tradotto in `503 ACCOUNT_BUSY` o in `409 IDEMPOTENCY_IN_PROGRESS`;
  - **durata di una singola istruzione:** `SET LOCAL statement_timeout = '5000ms'` nelle transazioni del ledger. Oltre il limite SQLState `57014`, tradotto in `503 SERVICE_UNAVAILABLE`.
  - Entrambi annullano l'intera transazione: nessun effetto parziale.
- **Che cosa manca.** Nessun limite assoluto alla durata complessiva della transazione. I limiti si sommano: un bonifico attende al più 3 s per il lock della chiave, 3 s per il primo conto e 3 s per il secondo, e ogni istruzione può durare fino a 5 s. Già due attese di lock vicine al limite (2,9 s + 2,9 s) superano i 5 s di obiettivo dell'[architettura §10.3](SOFTWARE_ARCHITECTURE.md#103-tempi-massimi), e con l'attesa del pool il tempo lato server può avvicinarsi agli 8 s del proxy previsto in M5.
- **`transaction_timeout` (PostgreSQL 17+), verificato su 18.7.** Superato il limite, il server **termina la connessione** (`FATAL: terminating connection due to transaction timeout`), sia con l'impostazione di sessione sia con `SET LOCAL` dentro la transazione: la transazione è annullata, ma la connessione del pool è perduta e l'istruzione in corso fallisce con un errore di connessione. HikariCP scarta le connessioni interrotte, ma il comportamento con il pool non è ancora provato da un test.
- **Mitigazioni possibili.**
  1. **Scadenza applicativa unica:** fissare all'inizio della transazione una scadenza (orologio monotono) e impostare prima di ogni lock `lock_timeout` uguale al tempo rimasto, invece di 3 s fissi. Limita la somma delle attese di lock; non interrompe un'istruzione già in corso.
  2. **`statement_timeout` più basso** nelle transazioni con un numero noto di istruzioni brevi, in modo che istruzioni più attese restino sotto l'obiettivo.
  3. **`transaction_timeout` come rete di sicurezza**, poco sopra l'obiettivo, che in condizioni normali non scatta mai: un limite assoluto al prezzo di una connessione quando scatta.
  4. Già in vigore: nessun I/O di rete né hash delle password dentro le transazioni (architettura §5.3).
- **Limiti residui anche con 1 e 2.** Il tempo tra un'istruzione e l'altra speso in Java non è limitato dal database; un limite assoluto richiede comunque la 3.
- **Test di accettazione.** Due lock tenuti dal test, ciascuno per 2,9 s: la richiesta fallisce entro l'obiettivo. Con `transaction_timeout`: la connessione terminata viene scartata dal pool, la richiesta riceve `503` e la successiva riceve una connessione sana.
- **Documenti da aggiornare.** [ADR-0005](adr/0005-lock-pessimistico-ordinato.md#note-di-implementazione), architettura §10.3.

### DI-33 — Nome dell'intestatario nelle risposte del ledger

- **Gate:** M5. Emersa in M3. **Chiusa** con l'opzione A, approvata (dettagli in fondo alla sezione).
- **Problema.** `PayeeResponse.holderName` e `PartyRef.displayName` (API §10.2, §11.4) devono mostrare il nome dell'intestatario, mascherato se non è chi chiama. Il nome sta in `identity`, ma `ledger` non può dipendere da `identity` ([architettura §5.2](SOFTWARE_ARCHITECTURE.md#52-dipendenze-ammesse)) e nessun modulo consentito compone i due dati.
- **Stato prima della chiusura.** Le risposte mostravano il nome del conto (`account.display_name`), che non è un dato personale: la verifica del beneficiario era quindi meno utile di quanto previsto.
- **Direzioni possibili.** Una copia immutabile del nome mascherato dell'intestatario su `ledger.account`, scritta all'apertura dal chiamante; oppure un evento di `identity` consumato da `ledger` (M6). La prima richiede una modifica allo schema e al contratto di apertura del conto, la seconda l'outbox.
- **Nota.** La copia scritta all'apertura non basta: `POST /api/v1/accounts` sta in `ledger` e conosce solo l'identificativo dell'utente, non il nome. Restano due opzioni, **in attesa di approvazione**; nessuna è implementata.
  - **A — Porta in `platform`, implementata da `identity`, letta a richiesta.** Un'interfaccia in una nuova interfaccia con nome `platform.directory` (`AccountHolders`: nomi per un insieme di identificativi, nome intero per chi chiama e "Nome I." per gli altri), implementata in `identity`, che possiede i dati personali e il mascheramento. `ledger.web` la usa con una sola query per risposta. Nessuna dipendenza `ledger → identity`, nessuno schema nuovo, contratto rispettato senza modifiche. Costi: accoppiamento a runtime, una lettura in più per risposta, superficie pubblica di `platform` più ampia (revisione di §5.2).
  - **B — Proiezione di `ledger` alimentata da eventi di `identity`.** Tabella `ledger.account_holder` con il solo nome mascherato (migrazione V5), aggiornata da un evento il cui contratto deve stare in un modulo neutro (DI-22) e consegnato in modo affidabile solo con l'outbox (DI-21, M6). `ledger` legge solo il proprio schema. Costi: dipende da M6, consistenza eventuale, copia di un dato personale (mascherato) nello schema bancario, e per i conti di chi chiama un cambio del contratto (nome mascherato invece che intero) oppure la copia del nome intero.
- **Decisione: opzione A, implementata.**
  - `platform.directory.AccountHolders` (nuova interfaccia con nome, revisione di §5.2 approvata): `displayNames(holderIds, callerId)`, nient'altro.
  - `identity.application.AccountHoldersService` la implementa con una sola query (`UserStore.fullNamesOf`, `WHERE id IN (…)`) e applica `HolderNameMasking`: nome intero solo per `callerId`, mascherato per gli altri. Il nome intero di un altro utente non esce da `identity`.
  - `ledger.web.PartyNames` risolve tutte le parti di una risposta con **una** chiamata (una pagina di 100 movimenti: una query, non 100). I conti di sistema mostrano il proprio nome; un intestatario sconosciuto mostra `***`, mai il nome del conto.
  - Chi chiama è sempre l'utente del token (`CurrentUser`); nessun parametro, header o campo del corpo cambia il risultato.
  - Nessuna tabella nuova, nessun dato anagrafico nello schema `ledger`, nessuna dipendenza `ledger → identity`.
  - Regola di mascheramento e casi limite: [API §10.2](API_SPECIFICATION.md#102-partyref). `full_name` è un campo unico: la regola è una convenzione e non distingue nome e cognome con certezza; campi strutturati in `identity` sono un'evoluzione da valutare.
- **Verifica.**
  - `HolderNameMaskingTest` (30 casi): esempi approvati, spazi, nullo e vuoto, una sola parola, Unicode (NFC, accento combinato, coppie surrogate, greco, CJK, spazio non separabile), caratteri di formato e forzature bidirezionali.
  - `PartyNamesTest`: 51 parti → una sola chiamata alla directory.
  - `HolderNamesIT` (7 test): ciascuna parte vede il proprio nome intero e l'altro mascherato; estratto con controparti mascherate e `World`; verifica del beneficiario; parametri, header e campi del corpo non smascherano nulla (il campo in più è rifiutato con `400`, nessun movimento); l'elenco degli endpoint dell'API è esattamente quello noto, senza ricerche anagrafiche; i log non contengono i cognomi; **replay dopo il cambio di nome** identico all'originale (stato, corpo byte per byte, `Location`, `Content-Type`), mentre una `GET` successiva mostra i nomi nuovi.
  - Mutazione: con la directory che restituisce sempre il nome intero falliscono 5 test su 7 di `HolderNamesIT`.
  - `ModularityTest`: interfacce di `platform` = `directory`, `idempotency`, `security`, `time`, `web`; `verify()` verde.
  - Playwright: nella demo la conferma mostra "Bob B." e l'estratto "A Bob B."; il nome intero di Bob non compare.
- **Rischi residui.** Finché manca la limitazione di frequenza su nginx, provare numeri di conto validi restituisce i nomi mascherati degli intestatari. Le letture del ledger dipendono a runtime da `identity` (stesso processo). Nessuna validazione dei caratteri di `full_name` alla registrazione: i caratteri invisibili si tolgono solo dai nomi mascherati.
- **Documenti da aggiornare.** [Dominio §4.2](DOMAIN_MODEL.md#42-schema-ledger), API §10.2 e §11.4, ADR-0001 se cambia il grafo.

### DI-34 — Blocco deliberato ed enumerazione tramite il blocco

- **Gate:** M5 (limiti di frequenza su nginx). Aperta con l'implementazione di FR-ID-06.
- **Implementato** (`AuthenticationService.login`, `UserStore.recordFailedLogin`):
  - un unico `UPDATE` atomico conta il fallimento; al 5° consecutivo imposta `locked_until = now + 15 min` e azzera il contatore;
  - un fallimento durante il blocco non modifica nulla, quindi non lo prolunga;
  - con il blocco attivo la password non viene verificata, neppure quella giusta: risposta `429 LOGIN_TEMPORARILY_LOCKED` con `Retry-After`, senza hash e senza costo di CPU;
  - la transazione che crea la sessione rilegge l'utente `FOR SHARE` e rifiuta se un blocco è stato confermato mentre l'hash era in corso;
  - il blocco ferma i nuovi accessi con password, **non** le sessioni esistenti: rinnovo e access token continuano a funzionare.
- **Rischi residui.**
  1. **Blocco deliberato:** chi conosce l'email di un cliente può bloccarne l'accesso con 5 richieste ogni 15 minuti. Le sessioni già aperte non cadono, ma un nuovo accesso resta impossibile finché l'attacco continua.
  2. **Enumerazione:** un'email sconosciuta risponde sempre `401`; un'email registrata, dopo 5 tentativi, risponde `429`. Il blocco rivela quindi l'esistenza dell'account a chi è disposto a bloccarlo.
  3. **Falsi positivi:** il contatore non ha una finestra temporale, quindi 5 errori consecutivi distribuiti su giorni bloccano comunque. È la lettura letterale di FR-ID-06 ("consecutivi").
- **Mitigazioni possibili.** Limiti di frequenza per IP su nginx (già previsti in M5, non implementati); blocco per coppia account e dispositivo (*device cookie*, raccomandazione OWASP) invece che per account; ritardo progressivo al posto del blocco netto; per l'enumerazione, nessuna mitigazione semplice senza tracciare anche le email sconosciute.
- **Test** (`LoginLockoutIT`): blocco al 5° fallimento anche con la password giusta; fine del blocco dopo 15 minuti con orologio di test; azzeramento dopo un accesso riuscito; fallimenti durante il blocco che non lo prolungano; sessioni esistenti che restano valide; 10 fallimenti paralleli → esattamente 4 risposte `401` e 6 `429`; password giusta in ordine forzato dietro al fallimento che blocca → `429` (provato con una mutazione che toglie il ricontrollo).
- **Documenti da aggiornare.** [ADR-0008](adr/0008-autenticazione-jwt-refresh-rotation.md), architettura §9.1.

### DI-18 — Rinnovo della sessione tra più schede

- **Gate:** M5. In M4 il client gestisce un solo rinnovo alla volta nella stessa scheda.
- **Problema.** Due schede rinnovano la stessa sessione nello stesso momento. La richiesta perdente riceveva `401` e il client mandava l'utente alla pagina di accesso; inoltre la risposta vincente può perdersi, lasciando nel browser un token già consumato.
- **Rischio.** Disconnessioni spurie; falsi allarmi di sicurezza.
- **Direzione approvata.**
  1. Il client usa la Web Locks API (`navigator.locks`) per fare un solo rinnovo alla volta tra le schede della stessa origine.
  2. Il server tollera per 10 secondi un token appena consumato: risponde `401 REFRESH_TOKEN_ROTATED`, senza revoca e senza `Set-Cookie`.
  3. Su `REFRESH_TOKEN_ROTATED` il client attende circa 500 ms e riprova una sola volta.
  4. Se la risposta vincente si perde del tutto, il browser conserva il token consumato; oltre la tolleranza il suo uso è un riuso: famiglia revocata, logout, notifica di sicurezza. È un falso positivo raro, accettato e documentato.
- **Alternative scartate.** Restituire lo stesso successore entro la tolleranza: richiederebbe di conservare il successore in chiaro. Nessuna tolleranza: disconnessioni frequenti.
- **Da decidere entro il gate.** Valori di tolleranza e attesa dopo prove nel browser; comportamento con un browser senza Web Locks.
- **Documenti da aggiornare.** ADR-0008 (note di implementazione); [Dominio RC-11](DOMAIN_MODEL.md#9-catalogo-delle-race-condition) e [API §2.1](API_SPECIFICATION.md#21-autenticazione) sono già allineati.
- **Test di accettazione.** Playwright con due schede attraverso nginx: rinnovo simultaneo senza logout; risposte in ordine invertito; risposta vincente ritardata oltre la tolleranza; risposta vincente persa → logout, notifica e voce di audit `REUSE_DETECTED`.
- **Stato (M5, punti 1–4 implementati).**
  - Valori: tolleranza 10 s (`bankingsim.identity.refresh-reuse-tolerance`), attesa del client 500 ms, un solo nuovo tentativo.
  - Server (`AuthenticationService.refresh`): token consumato entro la tolleranza, oppure `UPDATE` condizionale che non trova più il token libero → `401 REFRESH_TOKEN_ROTATED` senza `Set-Cookie`. Oltre la tolleranza → revoca della famiglia con `REUSE_DETECTED`, confermata, e `401 REFRESH_TOKEN_INVALID`. La revoca è un `UPDATE` condizionale **senza** `FOR SHARE` precedente: due riusi simultanei con `FOR SHARE` e poi `UPDATE` vanno in deadlock (provato con una mutazione: `parallelReusesRevokeTheSessionWithoutDeadlocking` fallisce).
  - Client (`ApiClient`): rinnovo dentro `navigator.locks.request('bankingsim-session-renewal')`; senza Web Locks esegue il rinnovo direttamente. Su `REFRESH_TOKEN_ROTATED` attende e riprova una volta; un secondo `ROTATED` chiude la sessione, senza cicli.
  - Verificato: `RefreshReuseIT` (tolleranza a 9 s, riuso a 11 s, RC-11 con sei rinnovi paralleli, ordine forzato con il lock della riga, riusi paralleli); Vitest; Playwright in Chromium, **senza nginx**: due schede con Web Locks (rinnovi in sequenza, provato con una mutazione che toglie il lock) e due schede senza Web Locks (una risposta `ROTATED`, nuovo tentativo, entrambe restano collegate).
  - **Mancano:** nginx; risposte in ordine invertito e risposta vincente ritardata o persa in Playwright; notifica di sicurezza e voce di audit (`audit` e `notifications` non sono implementati). Per questo la questione resta aperta.

### DI-19 — Verifica corrente delle autorizzazioni

- **Gate:** M5. La claim `av` viene già emessa da M2.
- **Problema.** Un access token emesso resta valido fino a 10 minuti. Il blocco dei conti non copre un operatore privato del ruolo o disabilitato, perché l'operatore può agire anche sui conti `FROZEN`; e disabilitare un cliente non blocca i suoi conti.
- **Rischio.** Depositi, prelievi, storni o modifiche ai ruoli eseguiti da chi non ne ha più il diritto.
- **Direzione approvata.** Un filtro su `/ops/**` e sui `POST` che muovono denaro o aprono conti confronta la claim `av` con la `security_version` corrente dell'utente (una lettura per chiave primaria) e risponde `401` se il token è superato. Per le letture dei propri dati resta la finestra di 10 minuti, documentata insieme ai suoi effetti sul back-office.
- **Alternative scartate.** Controllo su ogni richiesta: costo su ogni lettura senza un beneficio proporzionato. Finestra accettata ovunque: rischio sulle operazioni privilegiate.
- **Da decidere entro il gate.** In quale modulo vive il filtro (in `identity`, registrato nella catena di sicurezza, così `ledger` resta indipendente da `identity`). Il rischio residuo, cioè una revoca confermata tra il controllo e il commit dell'operazione, una finestra di millisecondi, va dichiarato.
- **Documenti da aggiornare.** ADR-0008; API §7 (codice dell'errore); [Architettura §9.2](SOFTWARE_ARCHITECTURE.md#92-autorizzazione) e il requisito NFR-S8 sono già allineati.
- **Test di accettazione.** Si conserva il JWT di un operatore; dopo revoca del ruolo, disabilitazione o cambio password, deposito, prelievo, storno e gestione ruoli rispondono `401`.
- **Stato attuale: implementata per gli endpoint esistenti; resta aperta per la sezione operativa, che non esiste ancora.**
  - **Dove vive.** `platform.security` dichiara la porta `SecurityVersions` e l'annotazione `@RequiresCurrentAuthorization`; `identity` implementa la porta (`CurrentSecurityVersions`: una lettura per chiave primaria; l'utente deve esistere, essere `ACTIVE` e avere la stessa versione del token). Il controllo è un `HandlerInterceptor` di `platform` (`CurrentAuthorizationInterceptor`), eseguito dopo l'autenticazione e prima del metodo del controller. `ledger` resta indipendente da `identity`: è lo stesso schema di inversione di DI-33.
  - **Che cosa copre.** I metodi annotati (`POST /transfers`, `POST /accounts`, `PATCH /me`, `POST /me/password`) e tutto ciò che sta sotto `/api/v1/ops/`, annotato o no. Le letture dei propri dati non sono controllate: resta la finestra di 10 minuti.
  - **Codice dell'errore.** `401 ACCESS_TOKEN_OUTDATED`. Il client prova il rinnovo, che fallisce perché la famiglia ha la versione vecchia, e torna alla pagina di accesso.
  - **Regola verificata da un test.** `EndpointMatrixIT`: ogni endpoint che non è una `GET`, fuori da `/auth`, deve avere l'annotazione; un endpoint nuovo non classificato fa fallire il test.
  - **Test.** `BankingApiIT.anOutdatedAccessTokenReadsButNoLongerMovesMoney` (versione alzata, poi utente disabilitato: bonifico e apertura conto rifiutati, saldo invariato, lettura ancora possibile); `ProfileIT` (token precedente al cambio password); `CurrentAuthorizationInterceptorTest` (anche `/ops/**`). Mutazione: tolta l'annotazione da `POST /transfers`, falliscono `EndpointMatrixIT` e `BankingApiIT`.
  - **Rischio residuo dichiarato.** Il controllo è una lettura prima dell'operazione, non un lock tenuto fino al commit: una revoca confermata nei millisecondi tra il controllo e il commit dell'operazione non viene vista.
  - **Manca.** Il test di accettazione con il token di un operatore (deposito, prelievo, storno, gestione ruoli): quegli endpoint arrivano in M7.

### DI-20 — Audit degli accessi mascherati da `404`

- **Gate:** M5.
- **Problema.** [ADR-0012](adr/0012-audit-sincrono-e-immutabilita.md) escludeva i `404` dall'audit, ma gli accessi a risorse altrui diventano proprio `404`: contraddizione con US-14.
- **Rischio.** Tentativi ripetuti di accesso incrociato senza alcuna traccia.
- **Direzione approvata.** Sulle letture per identificativo di conti e trasferimenti, ogni `404` produce una voce `RESOURCE_NOT_FOUND_OR_DENIED` con attore, tipo e identificativo richiesti e request id, senza dati del titolare. Il lavoro è identico nei due casi (stessa verifica di esistenza, stessa scrittura), così il tempo di risposta non distingue una risorsa inesistente da una altrui. La voce si scrive in una transazione propria, perché la lettura è in sola lettura.
- **Alternative scartate.** Audit solo quando la risorsa esiste: più preciso, ma crea un oracolo temporale. Aggregazione dei tentativi: più complessa; si valuta solo se il volume risulta un problema.
- **Da decidere entro il gate.** Se registrare l'esistenza della risorsa nel dettaglio interno della voce, visibile solo agli operatori.
- **Documenti da aggiornare.** ADR-0012 (già rivisto); [API §2.2](API_SPECIFICATION.md#22-autorizzazione) e US-14 sono già allineati.
- **Test di accettazione.** Conto altrui e conto inesistente producono la stessa risposta e la stessa voce; la voce non contiene dati del titolare.
- **Chiusa.** `AccountsController.owned` e `TransfersController.get` fanno lo stesso lavoro nei due casi (una lettura, una voce `RESOURCE_NOT_FOUND_OR_DENIED` in transazione propria) e rispondono con lo stesso `404`. La voce contiene attore, tipo, identificativo richiesto e identificativo di richiesta; il dettaglio è vuoto. **Decisione sul punto aperto:** l'esistenza della risorsa **non** viene registrata, nemmeno nel dettaglio interno: così le due voci sono identiche per costruzione e nessun dato del titolare entra nell'audit. Verificato da `AuditIT.someoneElsesAccountAndAMissingOneGetTheSameAnswerAndTheSameTrace` (conto, estratto e trasferimento). Il tempo di risposta è uguale per costruzione, non misurato.

### DI-21 — Protocollo del worker dell'outbox

- **Gate:** M6.
- **Problema.** Un prelievo a gruppi in una transazione, seguito da elaborazioni in transazioni separate, libera i lock prima del lavoro (RC-15). Un fallimento registrato dopo che un altro worker ha completato la consegna può riportarla da `DONE` a `PENDING` (RC-27).
- **Rischio.** Consegne elaborate due volte; stato delle consegne incoerente.
- **Direzione approvata.**
  - Una transazione per consegna: `SELECT … WHERE status = 'PENDING' AND next_attempt_at <= now() ORDER BY next_attempt_at LIMIT 1 FOR UPDATE SKIP LOCKED`, poi il consumatore, poi `UPDATE … SET status = 'DONE'`, poi commit.
  - In caso di errore: rollback; poi, in una nuova transazione, `UPDATE … SET attempts = attempts + 1, next_attempt_at = …, last_error = … WHERE id = ? AND status = 'PENDING' AND attempts = :visti`. Zero righe aggiornate significano che un altro worker l'ha già gestita.
  - Un "gruppo" è un ciclo di queste transazioni. Il worker usa al più 2 connessioni.
- **Alternative scartate.** Savepoint: il persistence context di Hibernate non torna allo stato del savepoint, e un consumatore JPA lascerebbe in memoria entità già persistite. Prelievo in blocco con *lease* (`locked_until`): valido, ma con più stati da gestire.
- **Da decidere entro il gate.** Dimensione del ciclo, intervallo di polling, tempo massimo per consegna.
- **Documenti da aggiornare.** ADR-0007; [Dominio §4.3](DOMAIN_MODEL.md#43-schema-platform); [Architettura §11](SOFTWARE_ARCHITECTURE.md#11-elaborazione-asincrona) è già allineata.
- **Test di accettazione.** RC-15 con due worker; RC-16 con arresto reale del processo; RC-27 con il worker A fermo su un latch dopo il rollback, B che completa e A che riprende senza cambiare lo stato `DONE`; NFR-R2.
- **Stato attuale: protocollo implementato, resta aperta per RC-16.** Parametri decisi: polling 1 s; al più 500 consegne tentate per esecuzione; `lock_timeout` 5 s e `statement_timeout` 30 s in ogni transazione del worker; attesa 2, 4, 8… s fino a 5 minuti; `DEAD` al 10° fallimento. Verificati da `OutboxIT`: RC-15 (due worker su 40 eventi, e lock di riga tenuto dal test), RC-27 (registrazione del fallimento dopo il completamento altrui: nessuna riga aggiornata), NFR-R2. **Non verificato:** RC-16, l'arresto reale del processo a metà consegna. Dettagli e prove di mutazione in [ADR-0007](adr/0007-transactional-outbox.md#note-di-implementazione).

### DI-22 — Contratto degli eventi interni

- **Gate:** M6.
- **Problema.** Payload ed evoluzione degli eventi non sono definiti: i consumatori dipenderebbero da una forma non scritta.
- **Rischio.** Un cambiamento nel ledger rompe in silenzio notifiche e analytics.
- **Direzione approvata.** Una sezione "Eventi" nel modello di dominio, con il payload v1 di `TransferPosted`: identificativo e tipo del trasferimento; conti ordinante e beneficiario con i relativi intestatari (nulli per i conti di sistema); importo in unità minori e valuta; categoria e causale; `reversesTransferId`; `postedAt`; canale e utente che l'ha disposto; per ogni registrazione identificativo, conto, direzione e progressivo. Regole di evoluzione: dentro una versione solo aggiunte compatibili; una modifica incompatibile pubblica una nuova versione in parallelo; i consumatori ignorano i campi sconosciuti.
- **Da decidere entro il gate.** Nome e formato esatti dei campi; dove vive la classe dell'evento (API pubblica del ledger).
- **Documenti da aggiornare.** Modello di dominio (nuova sezione); ADR-0007.
- **Test di accettazione.** Test di contratto della serializzazione v1; un consumatore riceve un evento con un campo sconosciuto e lo elabora.
- **Chiusa.** Sezione [Eventi](DOMAIN_MODEL.md#15-eventi) nel modello di dominio, con il payload v1 e le regole di evoluzione. La classe dell'evento è `io.github.gurmilansdev.bankingsim.ledger.TransferPosted`, API pubblica del ledger. Verificata da `LedgerEventsIT` (JSON esatto della versione 1, conto di sistema senza intestatario, nessun evento dopo un rollback o un rifiuto) e da `OutboxIT.aConsumerIgnoresPayloadFieldsItDoesNotKnow`.

### DI-23 — Contesa sul pool e limiti di concorrenza

- **Gate:** M6 (connessioni del worker), M9 (metriche), M10 (misura).
- **Problema.** Il pool di connessioni è condiviso. Le richieste in attesa su un conto caldo occupano connessioni e fanno fallire richieste su conti liberi; worker e lavori in background competono con le richieste interattive. La parte sugli hash Argon2 è chiusa da DI-15.
- **Rischio.** Un problema locale (un conto molto usato) diventa un problema generale.
- **Direzione approvata.** Limite di concorrenza dei comandi di scrittura inferiore alla dimensione del pool (un semaforo), così le letture conservano capacità; worker con al più 2 connessioni; lavori in background con connessioni e tempi propri; metriche del pool e dei limiti; scenario di saturazione in M10.
- **Da decidere entro il gate.** I valori, dopo le misure; se serve un secondo pool per i lavori in background.
- **Documenti da aggiornare.** ADR-0009; Architettura §10.
- **Test di accettazione.** Scenario k6 con conto caldo, accessi e worker saturati insieme: latenza e tasso di errore delle richieste su conti indipendenti; recupero dopo la saturazione.
- **Stato attuale (M9).** Le metriche del pool sono esposte e nella dashboard tecnica: connessioni attive, libere e in attesa, attesa massima di una connessione e timeout; con esse `bankingsim.ledger.lock.wait` e i rifiuti `ACCOUNT_BUSY` mostrano la contesa su un conto caldo. Il semaforo dei comandi di scrittura non esiste ancora, quindi nemmeno la sua metrica. Resta aperta.
- **Misurato in M10 ([rapporto §5.4–5.5](PERFORMANCE_REPORT.md#54-scenario-c--contesa)).** Il rischio è reale.
  - Scenario k6 C, pool 10: a 50 bonifici al secondo verso un conto caldo, le richieste su conti indipendenti hanno un p95 di 1,6 s, perché ogni transazione in coda sul lock della riga tiene una connessione.
  - In una raffica a 200 al secondo il pool si esaurisce: il 64 % dei bonifici e il 12 % delle letture dei passanti ricevono `503`.
  - Nessun `ACCOUNT_BUSY`: il timeout del pool (2 s) scatta prima di quello del lock (3 s).
  - Con il pool a 20 è tutto peggio: passanti p95 3,6 s, attesa del lock p95 1,06 s invece di 0,37. Il pool resta a 10.
  - Anche il worker dell'outbox aspetta il pool: a pool saturo la proiezione accumula 39 s di ritardo.
  - Il recupero dopo la raffica è completo: 5.110 consegne smaltite in 44 s.
  - Da decidere ora con i numeri: il semaforo delle scritture protegge le letture ma non i bonifici dei passanti, quindi va valutato insieme a un limite di attesa per conto (rifiuto immediato `ACCOUNT_BUSY` oltre N richieste in coda sullo stesso conto) e a connessioni proprie per il worker. Resta aperta.

### DI-24 — Lavori in background durevoli

- **Gate:** M7.
- **Problema.** Gli endpoint che rispondono `202` non hanno uno stato durevole. Se il processo termina dopo il `202`, il lavoro si perde o resta `RUNNING` per sempre; ricostruzione e seed non hanno nemmeno una risorsa di stato.
- **Rischio.** Lavori fantasma; risultati non recuperabili; doppie esecuzioni dopo un riavvio.
- **Direzione approvata.**
  - Una tabella `platform.background_job` (tipo, parametri, stato `QUEUED`, `RUNNING`, `SUCCEEDED` o `FAILED`, tentativi, `heartbeat_at`, esito, errore, autore, istanti), inserita nella transazione che risponde `202`.
  - Un esecutore che acquisisce i lavori con `SKIP LOCKED` e aggiorna l'heartbeat.
  - All'avvio e periodicamente, un lavoro `RUNNING` con heartbeat scaduto torna `QUEUED` se il suo tipo è rieseguibile (riconciliazione, ricostruzione e seed sono progettati per esserlo), altrimenti diventa `FAILED`.
  - `GET /ops/jobs/{jobId}`; la `Location` dei `202` punta lì.
  - Nessun framework di workflow.
- **Alternative scartate.** Riuso dell'outbox: i lavori lunghi e la transazione `REPEATABLE READ` della riconciliazione non stanno dentro la transazione di una consegna. Spring Batch, Quartz o JobRunr: più infrastruttura del necessario.
- **Da decidere entro il gate.** Schema esatto della risorsa; durata dell'heartbeat; limiti di tempo per tipo di lavoro.
- **Documenti da aggiornare.** API §11.9; Architettura §11; nuovo ADR se la soluzione si discosta da questa direzione.
- **Test di accettazione.** Arresto del processo subito dopo il `202` e durante il lavoro: al riavvio il lavoro riprende o fallisce in modo esplicito, senza effetti duplicati; due esecutori non eseguono lo stesso lavoro.

### DI-25 — Contratti della sezione operativa

- **Gate:** M7.
- **Problema.** Mancano gli schemi delle risposte operative (dettaglio utente e conto per operatori, consegne dell'outbox, esecuzioni di riconciliazione, lavori). Il dettaglio operativo dei trasferimenti mancava: è stato aggiunto (`GET /ops/transfers/{id}`), insieme alla regola sulle `Location`.
- **Rischio.** Frontend e backend divergono proprio sulle operazioni privilegiate; un documento OpenAPI generato allinea i tipi ma non dimostra che il requisito sia soddisfatto.
- **Direzione approvata.** Completare nella specifica API la matrice endpoint × ruolo × richiesta × risposta × errori per la sezione operativa.
- **Documenti da aggiornare.** [API §11.9 e §12](API_SPECIFICATION.md#119-sezione-operativa).
- **Test di accettazione.** Per ogni `201` e `202`, la `Location` risponde `200` all'attore che ha creato la risorsa; test di contratto per le operazioni privilegiate; matrice dei ruoli completa.

### DI-26 — Avvisi di budget mancanti

- **Gate:** M8, livello 2.
- **Problema.** Con spesa 70, soglia 80 e due movimenti concorrenti da 6, ciascuna transazione vede 76 e nessuna crea l'avviso; alla fine la spesa è 82. La chiave primaria di `budget_alert` impedisce i duplicati, non le omissioni (RC-17).
- **Direzione approvata.** Il consumatore analytics, se esiste un budget per utente, categoria e valuta, blocca la riga del budget (`FOR UPDATE`) prima di ricalcolare la spesa del mese. In `READ COMMITTED` l'istruzione che segue il lock vede i movimenti già confermati dall'altra transazione. L'avviso si inserisce con `ON CONFLICT DO NOTHING`. Le soglie si rivalutano anche alla creazione e alla modifica del budget, sotto lo stesso lock. Un avviso già emesso non si ritira se la spesa scende per uno storno.
- **Documenti da aggiornare.** Dominio RC-17 (già allineato); Dominio §4.4.
- **Test di accettazione.** Sequenza forzata 70 + 6 + 6 con soglia 80: esattamente un avviso. Budget creato quando la spesa ha già superato la soglia: avviso alla creazione.

### DI-27 — Ricostruzione e backfill della proiezione

- **Gate:** M8.
- **Problema.** `ON CONFLICT DO NOTHING` realizza un backfill: inserisce le righe mancanti, ma lascia valori errati e righe estranee. Una ricostruzione che prima cancella deve coordinarsi con i consumatori attivi. Inoltre analytics deve leggere i dati del ledger senza violare i confini tra moduli.
- **Direzione approvata.**
  - Due operazioni distinte. Il **backfill** inserisce le righe mancanti ed è eseguibile in linea.
  - La **ricostruzione** è un lavoro durevole (DI-24). Mette in pausa il consumatore analytics (il worker ne salta le consegne senza contare tentativi), attende le consegne in corso, cancella e ricalcola in un'unica transazione da una fotografia coerente, poi riprende. Le consegne in sospeso si applicano in modo idempotente.
- **Da decidere entro il gate.** Come analytics legge il ledger:
  - (a) un'API interna del ledger che restituisce i movimenti a blocchi: rispetta i confini, ma è più lenta;
  - (b) una vista di sola lettura pubblicata dal ledger come parte della sua API, con privilegio di sola lettura per analytics: è un'eccezione documentata alla regola "un modulo non legge le tabelle di un altro".
  - Raccomandazione iniziale: (a), da misurare.
- **Documenti da aggiornare.** Dominio RC-22 (già allineato) e §4.4; Architettura §8.2 se si sceglie (b); ADR-0001 se si sceglie (b).
- **Test di accettazione.** Con una riga mancante, una errata, una estranea ed eventi in sospeso, dopo la ricostruzione la proiezione coincide con quella calcolata dal ledger nel test.
- **Stato attuale: decisione presa, ricostruzione implementata come transazione, non ancora come lavoro durevole.**
  - **Lettura del ledger: opzione (a).** `LedgerEntriesApi.entriesAfter(id, limite)`, API pubblica del ledger, restituisce le registrazioni a blocchi in ordine di identificativo, con i proprietari dei due lati e nessun nome. Nessun modulo legge le tabelle del ledger; nessuna eccezione al confine. Da misurare in M10.
  - **Ricostruzione** (`ProjectionRebuild`): una transazione `REPEATABLE READ` che mette in pausa il consumatore (lock consultivo esclusivo, che attende la consegna in corso), cancella la proiezione e la ricalcola dai blocchi del ledger con **lo stesso proiettore** degli eventi. Le consegne in sospeso, al termine, non inseriscono nulla di doppio: la chiave della riga è l'identificativo della registrazione.
  - **Verificato** da `AnalyticsIT.aRebuildGivesBackTheProjectionTheEventsBuiltWhateverWasWrongWithIt` (riga mancante, riga sostituita da una errata, riga estranea: dopo la ricostruzione la proiezione dell'utente è identica a quella costruita dagli eventi) e da `OutboxIT.aPausedConsumerIsSkippedWithoutCountingAttemptsAndResumesAfterwards`.
  - **Backfill** (`ProjectionRebuild.backfill`, eseguito a ogni avvio da `BackfillOnStartup`): inserisce soltanto le righe mancanti, a blocchi, una transazione breve per blocco, in parallelo al consumatore. Serve alle registrazioni precedenti alla proiezione, che non hanno un evento. Scoperto nel browser: senza, le analisi di Alice mostravano solo i movimenti successivi all'outbox. Al primo avvio sul database di sviluppo ha inserito 52 righe; dopo, i totali di novembre delle analisi coincidono con la somma degli addebiti dell'estratto (30 movimenti, 1.312,54 €). Verificato da `AnalyticsIT.aBackfillAddsTheMovementsThatHaveNoEventAndNothingTwice`. Legge tutto il ledger a ogni avvio: da sostituire con un punto di ripresa in M10. **Misurato in M10:** circa 1.190 registrazioni al secondo, quindi circa 71 minuti di avvio a 5 milioni di registrazioni, con la readiness ferma fino alla fine ([rapporto §5.8](PERFORMANCE_REPORT.md#58-virtual-threads-memoria-e-avvio)). Il punto di ripresa non è ancora implementato; sul volume il backend si avvia con `bankingsim.analytics.backfill-on-startup=false`.
  - **Manca:** il lavoro durevole (DI-24, M7) con la risorsa `202`; oggi, se il processo si ferma a metà, la transazione viene annullata e la proiezione resta com'era. Nessun endpoint espone la ricostruzione (la sezione operativa è di M7).

### DI-28 — Storni nelle analisi

- **Gate:** M8.
- **Problema.** Il ledger tratta lo storno correttamente, ma se le spese sommano tutti gli addebiti, chi ha pagato e poi è stato rimborsato mantiene la spesa e registra anche un'entrata. Manca una semantica analitica degli storni.
- **Direzione approvata.** Lo storno è proiettato come il movimento originale con segno opposto, nel mese dello storno e nella categoria dell'originale. Un pagamento stornato riduce la spesa netta della sua categoria; un deposito stornato riduce le entrate. Spese e consumo del budget sono netti; l'andamento mensile (livello 2) mostra entrate e uscite nette. Gli avvisi già emessi restano. La proiezione ricava categoria e direzione dal movimento originale, che si trova nello stesso modulo.
- **Documenti da aggiornare.** Dominio §6.4 e §4.4; API §11.7.
- **Test di accettazione.** Pagamento e storno nello stesso mese; in mesi diversi; storno di un giroconto (nessun effetto sulle analisi); storno di un deposito. Saldo, spese e budget verificati separatamente.
- **Stato attuale: semantica implementata nel proiettore, ma il ledger non produce ancora storni** (il comando di storno è di M7). `MovementProjector` proietta uno storno come il movimento originale con segno opposto, nella categoria e con il flag di giroconto dell'originale, nel mese dello storno; se lo storno arriva prima dell'originale, il proiettore fallisce e l'outbox ritenta. Verificato solo con fatti costruiti dal test (`AnalyticsIT.aReversalNetsTheSpendingOfTheOriginalCategoryInTheMonthOfTheReversal`: pagamento a luglio, storno ad agosto, storno arrivato per primo). I test di accettazione completi restano da fare quando esisteranno gli storni.
- **Da fare con gli storni (M7).** `movementCount` del report di spesa conta anche le righe di storno, e il KPI "Pagamenti" della pagina Analisi lo somma (`paymentCount`). Oggi coincide con i pagamenti perché gli storni non esistono; quando esisteranno, il report dovrà contare solo le righe positive, o esporre i pagamenti a parte.

### DI-29 — Generatore di storico idempotente

- **Gate:** M8.
- **Problema.** Un seme casuale fisso non basta a rendere idempotente il generatore tra riavvii, esecuzioni concorrenti o riprese parziali.
- **Direzione approvata.**
  - Il generatore produce per ogni conto cliente una sequenza deterministica di movimenti verso o da controparti.
  - Ogni movimento porta la precondizione sul progressivo atteso del conto cliente, controllata sotto lock.
  - Un riavvio riprende dal progressivo raggiunto; un'esecuzione concorrente fallisce la precondizione e si ferma.
  - Si lavora solo su conti senza movimenti propri dell'utente e in ordine cronologico, così progressivo e data restano allineati.
- **Documenti da aggiornare.** Piano M8; Dominio §12.
- **Test di accettazione.** Due esecuzioni consecutive producono lo stesso stato; un arresto a metà seguito da una ripresa produce lo stesso stato di un'esecuzione senza interruzioni; due esecuzioni concorrenti producono lo stesso stato.
- **Chiusa.** `HistoryGenerator` (modulo `simulation`) e `LedgerPostingApi.postHistorical(comando, data, progressivoAtteso)`: il ledger accetta una registrazione retrodatata solo se il conto cliente ha esattamente il progressivo atteso (sotto lock), se la data non precede l'ultima registrazione del conto e non è nel futuro, e se l'altro lato è un conto di sistema. Il piano è funzione pura di seme e data di apertura del conto; una ripresa parte dal progressivo raggiunto, che è anche il modo in cui un arresto a metà viene ripreso. Verificato da `HistoryGeneratorIT` (piano deterministico, seconda esecuzione senza effetti, due esecuzioni simultanee = una, conto già usato mai toccato) e da `DemoSeedConcurrencyIT` (tre seed, uno storico). **Stranezza dichiarata:** lo storico termina prima della data di apertura del conto, che il ledger fissa al momento della creazione.

### DI-30 — Prestazioni dell'estratto filtrato

- **Gate:** M10. Il testo dei documenti è già stato corretto.
- **Problema.** L'indice `(account_id, account_seq)` serve bene l'estratto ordinato, ma con filtri per periodo o per direzione può dover scartare moltissime righe, per esempio pochi addebiti storici in mezzo a milioni di accrediti recenti.
- **Direzione approvata.** La garanzia sul costo vale solo per l'estratto senza filtri. Per i filtri è un obiettivo da misurare con distribuzioni sbilanciate. Indici candidati: `(account_id, direction, account_seq)` per la direzione; per il periodo, la corrispondenza tra intervallo di date e intervallo di progressivi, possibile perché data e progressivo sono allineati.
- **Documenti da aggiornare.** Dominio §14; ADR-0011; [API §5](API_SPECIFICATION.md#5-paginazione-e-filtri) e NFR-P1 sono già allineati.
- **Test di accettazione.** Piani e buffer letti con filtri rari, intervalli vuoti, periodi remoti e profondità diverse, su dati sbilanciati.
- **Misurato in M10 ([rapporto §5.7](PERFORMANCE_REPORT.md#57-volume-piani-di-esecuzione-e-costo-del-trigger)).** Su 5,08 milioni di registrazioni, un conto ha 2 milioni di accrediti e 20 addebiti.
  - Senza filtri la pagina costa 0,6–0,9 ms a ogni profondità (NFR-P1 confermato).
  - Il filtro raro costa 587 ms (89 mila blocchi), il periodo remoto 632 ms, il periodo vuoto 448 ms.
  - L'indice candidato `(account_id, direction, account_seq)`, provato solo sul database di carico e poi rimosso, porta il filtro raro a 0,57 ms senza cambiare il piano senza filtri. Costa 241 MB, e un inserimento in più per registrazione il cui costo non è misurato.
  - Prossimo passo: misurare quel costo con lo scenario B, poi decidere; per il periodo, la traduzione in progressivi. Resta aperta.

### DI-31 — Caricamento massivo isolato

- **Gate:** M10.
- **Problema.** Un percorso di scrittura massivo separato da quello ordinario può interferire con le scritture normali o produrre dati senza gli effetti previsti.
- **Direzione approvata.**
  - Il caricatore gira solo su un database dedicato, marcato esplicitamente come tale, e rifiuta di partire altrimenti.
  - Inserisce i dati rispettando tutti i vincoli, trigger differito compreso, e ne misura il costo.
  - Al termine esegue la riconciliazione e controlla i totali attesi.
  - Non gira mai insieme a istanze dell'applicazione che scrivono.
- **Da decidere entro il gate.** Come si marca il database; come si verifica l'assenza di altre istanze.
- **Documenti da aggiornare.** Piano M10; Architettura §13.
- **Test di accettazione.** Su un database non marcato il caricatore rifiuta di partire; dopo il caricamento la riconciliazione dà `PASSED` e i totali coincidono con quelli attesi.
- **Chiusa.**
  - **Marcatura:** `ALTER DATABASE bankingsim SET bankingsim.environment = 'perf'`, scritta dal superutente alla creazione del container di [`infra/perf`](../infra/perf/compose.yaml), un progetto Compose separato da quello di sviluppo. Ogni sessione la legge con `current_setting`; l'applicazione, che non è proprietaria del database, non può scriverla.
  - **Assenza di altre istanze:** il caricatore rifiuta di partire se in `pg_stat_activity` c'è una connessione con `application_name = bankingsim-backend`.
  - **Verifiche:**
    - `PerfDatabaseGuardIT`: database non marcato rifiutato, marcato accettato, l'applicazione non può marcare;
    - [`volume-load.sql`](../infra/perf/sql/volume-load.sql) eseguito su un database temporaneo non marcato: rifiuto prima di ogni scrittura;
    - dopo il caricamento di 5,08 milioni di registrazioni, tutte le verifiche contabili a 0 e la riconciliazione dell'applicazione `PASSED` in 35 s.
  - **Costo del trigger differito:** circa l'11–13 % del caricamento.
  - **Differenza dal piano:** il caricatore è SQL, non una classe del modulo `simulation`. Non scrive eventi, audit né chiavi di idempotenza, e riempie da sé la proiezione.
