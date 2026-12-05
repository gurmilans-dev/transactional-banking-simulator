# Transactional Banking Simulator — Product Requirements

> **Stato:** bozza 1.1 · Rivista dopo la revisione indipendente della Fase 0.
>
> **Documenti collegati:** [Architettura](SOFTWARE_ARCHITECTURE.md) · [Modello di dominio](DOMAIN_MODEL.md) · [Specifica API](API_SPECIFICATION.md) · [Piano di implementazione](IMPLEMENTATION_PLAN.md) · [Questioni di progettazione](DESIGN_ISSUES.md) · [ADR](adr/README.md)

## 1. Che cos'è Transactional Banking Simulator

Transactional Banking Simulator è una piattaforma di digital banking **simulata**. Gestisce utenti, conti, trasferimenti di denaro fittizio, analisi delle spese, budget, notifiche e una sezione operativa per il back-office.

Il prodotto ha due committenti con esigenze diverse:

- **L'utente finale simulato**, che vuole consultare i propri conti e muovere denaro in modo affidabile.
- **Lo sviluppatore del progetto**, che vuole un sistema su cui affrontare problemi reali di concorrenza, consistenza, sicurezza e manutenzione in Java e Spring.

Quando le due esigenze sono in conflitto, vince la correttezza del nucleo contabile: una funzione in meno è accettabile, un saldo sbagliato no.

### 1.1 Che cosa Transactional Banking Simulator non è

- Non è una banca reale. Non muove denaro vero e non si collega a circuiti di pagamento (SEPA, carte, PagoPA).
- Non soddisfa né dichiara di soddisfare requisiti normativi (PSD2, antiriciclaggio, GDPR, vigilanza). Dove il progetto imita una pratica bancaria reale, lo fa a scopo didattico.
- Non dichiara capacità prestazionali. Ogni numero su prestazioni e scalabilità compare solo dopo essere stato misurato, con l'ambiente di misura indicato.

## 2. Obiettivi del prodotto

| ID | Obiettivo | Come si riconosce che è raggiunto |
|---|---|---|
| O1 | **Correttezza contabile dimostrabile.** Il denaro simulato non si crea e non si distrugge. | La riconciliazione automatica non trova scostamenti, anche dopo i test di concorrenza. |
| O2 | **Robustezza a concorrenza e retry.** Richieste simultanee o ripetute non producono doppie spese né duplicati. | Test automatici con richieste parallele e ripetute lasciano il sistema in uno stato coerente. |
| O3 | **Sicurezza per ruolo e per proprietà.** Ognuno vede e modifica solo ciò che gli spetta, e le azioni rilevanti lasciano traccia. | Matrice di test ruolo × endpoint, test di accesso a risorse altrui, registro di audit consultabile. |
| O4 | **Esperienza utente utile.** Saldi, movimenti, bonifici, analisi delle spese, budget e notifiche in un'interfaccia moderna. | I casi d'uso della sezione 4 sono eseguibili end-to-end dall'interfaccia. |
| O5 | **Operabilità.** Chi gestisce il sistema può capire che cosa sta succedendo e intervenire. | Sezione operativa, metriche e dashboard disponibili; consegne asincrone fallite visibili e ritentabili. |
| O6 | **Prestazioni misurate.** Il comportamento con volumi elevati è verificato, non presunto. | Rapporto di misura con dataset, hardware, scenari e risultati (milestone M10). |
| O7 | **Apprendimento.** Ogni scelta tecnica è motivata e collegata ai meccanismi di Java e Spring. | ADR per le decisioni principali; ogni milestone elenca i concetti affrontati. |

## 3. Utenti e ruoli

### 3.1 Ruoli umani

| Ruolo | Chi è | Che cosa può fare |
|---|---|---|
| **Cliente** (`CUSTOMER`) | Titolare di uno o più conti. | Gestire il proprio profilo, aprire conti, consultare saldi e movimenti, disporre bonifici dai propri conti, vedere le proprie analisi, gestire i propri budget e le proprie notifiche. |
| **Operatore** (`OPERATOR`) | Personale di back-office. | Cercare utenti e conti, consultarne i movimenti, bloccare e sbloccare conti, registrare depositi e prelievi, stornare trasferimenti, consultare l'audit e lo stato dell'elaborazione asincrona. Non può disporre bonifici a nome di un cliente. |
| **Amministratore** (`ADMIN`) | Responsabile tecnico della piattaforma. | Tutto ciò che può fare l'operatore, più gestione dei ruoli, abilitazione e disabilitazione utenti, retry manuale delle consegne fallite, ricostruzione delle proiezioni, avvio del simulatore. |

Un utente può avere più ruoli. Chi si registra da solo riceve il ruolo `CUSTOMER`; gli altri ruoli li assegna un amministratore.

### 3.2 Attori non umani

| Attore | Ruolo nel sistema |
|---|---|
| **Simulatore** | Genera controparti fittizie e movimenti realistici (stipendi, affitti, spese), perché analisi e budget abbiano dati su cui lavorare. |
| **Worker asincrono** | Consegna gli eventi di dominio ai moduli interessati (notifiche, proiezione analytics). |
| **Scheduler** | Avvia i lavori periodici: riconciliazione, pulizia dei dati scaduti. |

## 4. Casi d'uso principali

| ID | Caso d'uso | Attore | Esito atteso |
|---|---|---|---|
| UC-01 | Registrarsi e accedere | Cliente | L'utente ottiene una sessione e la mantiene senza reinserire la password a ogni ricarica. |
| UC-02 | Aprire un conto | Cliente | Viene creato un conto con numero univoco e saldo zero. |
| UC-03 | Consultare saldo e movimenti | Cliente | L'utente vede il saldo e scorre lo storico, anche molto lungo, senza rallentamenti legati alla profondità. |
| UC-04 | Disporre un bonifico interno | Cliente | Il denaro passa dal conto ordinante al conto beneficiario in modo atomico. |
| UC-05 | Verificare il beneficiario | Cliente | Prima di confermare, l'utente vede a chi appartiene il numero di conto inserito. |
| UC-06 | Analizzare le spese | Cliente | L'utente vede le uscite per categoria e l'andamento di entrate e uscite nel tempo. |
| UC-07 | Gestire i budget | Cliente | L'utente fissa un limite mensile per categoria e vede quanto ne ha consumato. |
| UC-08 | Ricevere notifiche | Cliente | L'utente viene informato di accrediti, bonifici eseguiti e soglie di budget superate. |
| UC-09 | Registrare un deposito o un prelievo | Operatore | Il conto viene accreditato o addebitato con contropartita su un conto di sistema. |
| UC-10 | Bloccare o sbloccare un conto | Operatore | Il conto bloccato non può più essere movimentato dai clienti. |
| UC-11 | Stornare un trasferimento | Operatore | Viene registrato un movimento uguale e contrario; l'originale resta immutato. |
| UC-12 | Consultare l'audit | Operatore | L'operatore ricostruisce chi ha fatto che cosa e quando. |
| UC-13 | Monitorare il sistema | Amministratore | L'amministratore vede eventi in coda, consegne fallite ed esito delle riconciliazioni. |
| UC-14 | Generare dati simulati | Amministratore | Il sistema viene popolato con utenti demo e storico realistico. |

## 5. Decisioni di prodotto nate dall'analisi critica

L'idea iniziale lasciava aperti quattro punti. Le risposte seguenti condizionano tutti i requisiti.

1. **Il cuore è il motore di ledger e trasferimenti.** Le altre aree (analytics, budget, notifiche, sezione operativa) si costruiscono sopra il ledger e hanno priorità più bassa. Senza questa gerarchia il progetto diventerebbe un CRUD largo e superficiale.
2. **Il denaro entra ed esce solo tramite conti di sistema.** Un deposito non è un incremento del saldo: è un trasferimento da un conto di sistema che rappresenta il mondo esterno. Così vale sempre un'invariante verificabile: la somma di tutti i saldi, per valuta, è zero.
3. **Il simulatore è una funzionalità, non un accessorio.** Con pochi bonifici manuali tra utenti demo, analisi e budget sarebbero vuoti. Il simulatore fornisce controparti (datore di lavoro, supermercato, padrone di casa) e uno storico plausibile.
4. **"Volumi elevati" significa "misurato su volumi elevati".** Il prodotto include un caricatore di volume e un rapporto di misura; non include promesse.

## 6. Requisiti funzionali

Priorità secondo MoSCoW: **M** (Must) indispensabile per la v1, **S** (Should) previsto nella v1 e sacrificabile solo se il tempo non basta, **C** (Could) da fare se avanza tempo. La colonna *Milestone* rimanda al [piano](IMPLEMENTATION_PLAN.md).

### 6.1 Identità e accesso

| ID | Requisito | Priorità | Milestone |
|---|---|---|---|
| FR-ID-01 | Registrazione con email, password e nome completo. | M | M2 |
| FR-ID-02 | Accesso con email e password; emissione di un access token breve e di un refresh token. | M | M2 |
| FR-ID-03 | Rinnovo della sessione con rotazione del refresh token a ogni uso. | M | M2 |
| FR-ID-04 | Rilevamento del riuso di un refresh token già ruotato, con revoca dell'intera famiglia di token. | M | M5 |
| FR-ID-05 | Uscita con revoca del refresh token. | M | M2 |
| FR-ID-06 | Blocco temporaneo dell'accesso dopo 5 tentativi falliti consecutivi. | S | M5 |
| FR-ID-07 | Cambio password con revoca di tutte le sessioni attive. | S | M5 |
| FR-ID-08 | Lettura e modifica del proprio profilo (nome). | S | M5 |
| FR-ID-09 | Assegnazione dei ruoli e abilitazione o disabilitazione di un utente da parte dell'amministratore. | S | M7 |
| FR-ID-10 | Revoca atomica delle sessioni: uscita, riuso rilevato, cambio password, disabilitazione e cambio ruoli impediscono i rinnovi successivi, anche con richieste concorrenti. | M | M2 (meccanismo), M5 |

### 6.2 Conti

| ID | Requisito | Priorità | Milestone |
|---|---|---|---|
| FR-AC-01 | Apertura di un conto (`CHECKING` o `SAVINGS`), fino a 5 conti per utente. | M | M3 |
| FR-AC-02 | Elenco dei propri conti con saldo corrente. | M | M3 |
| FR-AC-03 | Dettaglio di un conto. | M | M3 |
| FR-AC-04 | Estratto dei movimenti con paginazione a cursore e filtri per periodo e direzione. | M | M3 |
| FR-AC-05 | Blocco e sblocco di un conto da parte dell'operatore, con motivazione. | S | M7 |
| FR-AC-06 | Chiusura di un conto a saldo zero. | C | — |

### 6.3 Trasferimenti

| ID | Requisito | Priorità | Milestone |
|---|---|---|---|
| FR-TR-01 | Bonifico interno tra due conti nella stessa valuta, identificando il beneficiario dal numero di conto. Il conto di sistema `WORLD` non può essere beneficiario di un bonifico disposto da un cliente. | M | M1, M3 |
| FR-TR-02 | Ogni bonifico genera due registrazioni contabili immutabili di pari importo (addebito e accredito). | M | M1 |
| FR-TR-03 | Rifiuto del bonifico se i fondi sono insufficienti, se un conto non è attivo o se le valute differiscono. | M | M1 |
| FR-TR-04 | Idempotenza: la stessa richiesta ripetuta con la stessa chiave produce un solo trasferimento e, per almeno 24 ore, la stessa risposta della prima esecuzione. | M | M3 |
| FR-TR-05 | Causale libera (fino a 140 caratteri) e categoria opzionale. | M | M3 |
| FR-TR-06 | Dettaglio di un trasferimento, visibile a ordinante, beneficiario e operatori. | M | M3 |
| FR-TR-07 | Verifica del beneficiario: dato un numero di conto, il sistema mostra il nome mascherato dell'intestatario. | S | M3 (API), M5 (interfaccia) |
| FR-TR-08 | Deposito e prelievo registrati dall'operatore con contropartita su conto di sistema. | M | M1 (motore), M7 (API) |
| FR-TR-09 | Storno di un trasferimento da parte dell'operatore, al più una volta per trasferimento. | S | M7 |
| FR-TR-10 | Verifica dell'esito di un'operazione sensibile tramite la sua chiave, senza ripeterla. L'interfaccia recupera le operazioni con esito incerto dopo un ricaricamento o una chiusura della pagina, senza conservare nel browser i dati finanziari. | M | M3 (API), M4 (interfaccia) |

### 6.4 Analisi e budget

| ID | Requisito | Priorità | Milestone |
|---|---|---|---|
| FR-AN-01 | Spese del mese suddivise per categoria, con quota percentuale. | S | M8 |
| FR-AN-02 | Andamento mensile di entrate, uscite e saldo netto sugli ultimi N mesi. | S | M8 (livello 2) |
| FR-AN-03 | I giroconti tra conti dello stesso utente non contano come spesa né come entrata. | S | M8 |
| FR-AN-04 | Budget mensile per categoria: creazione, modifica, eliminazione, stato di avanzamento. | S | M8 (livello 2) |
| FR-AN-05 | Avviso al superamento dell'80% e del 100% di un budget, esattamente una volta per soglia e per mese. | C | M8 (livello 2) |
| FR-AN-06 | Ricategorizzazione manuale di un movimento. | C | — |

### 6.5 Notifiche

| ID | Requisito | Priorità | Milestone |
|---|---|---|---|
| FR-NO-01 | Notifica in-app per accredito ricevuto e per bonifico eseguito. | S | M6 |
| FR-NO-02 | Elenco delle notifiche, conteggio delle non lette, marcatura come lette. | S | M6 |
| FR-NO-03 | Notifica di sicurezza quando viene rilevato il riuso di un refresh token. | C | M6 |

### 6.6 Operatività, audit e simulazione

| ID | Requisito | Priorità | Milestone |
|---|---|---|---|
| FR-AU-01 | Registro di audit in sola aggiunta per azioni di business e di sicurezza. | M | M5 |
| FR-OP-01 | Ricerca di utenti e conti, con consultazione dei movimenti di qualunque conto. | S | M7 |
| FR-OP-02 | Consultazione filtrata del registro di audit. | S | M7 |
| FR-OP-03 | Stato dell'elaborazione asincrona: eventi in attesa, consegne fallite, retry manuale. | S | M7 |
| FR-OP-04 | Riconciliazione contabile avviabile su richiesta e pianificata, con storico degli esiti. | M | M1 (verifica), M7 (API e UI) |
| FR-OP-05 | Ricostruzione della proiezione analytics a partire dal ledger. | S | M8 |
| FR-SI-01 | Dati demo minimi: utenti con ruoli diversi e conti con fondi iniziali. | M | M4 |
| FR-SI-02 | Generatore di storico realistico su più mesi tramite controparti simulate. | S | M8 |
| FR-SI-03 | Caricatore di volume per i test prestazionali. | S | M10 |

## 7. Requisiti non funzionali

### 7.1 Correttezza e consistenza

| ID | Requisito | Verifica |
|---|---|---|
| NFR-C1 | Un trasferimento è atomico: o sono registrati addebito, accredito e aggiornamento dei due saldi, o non è registrato nulla. | Test di integrazione con errore iniettato a metà transazione. |
| NFR-C2 | Il saldo di un conto cliente non scende mai sotto il minimo consentito, nemmeno con richieste concorrenti. | Test con N thread sullo stesso conto; vincolo `CHECK` sul database. |
| NFR-C3 | Dopo qualunque test di concorrenza la riconciliazione non trova scostamenti. | La riconciliazione gira alla fine di ogni test di concorrenza. |
| NFR-C4 | La stessa richiesta ripetuta con la stessa chiave di idempotenza produce un solo effetto e, entro la finestra di 24 ore, la stessa risposta byte per byte. | Test con 20 richieste identiche in parallelo; confronto dei corpi. |
| NFR-C5 | Registrazioni contabili, audit e colonne identificative dei conti non sono modificabili né cancellabili dall'applicazione. | L'utente database dell'applicazione non ha i privilegi necessari; un test lo prova. |
| NFR-C6 | La struttura della partita doppia (un addebito sull'ordinante e un accredito sul beneficiario, con importo e valuta del trasferimento) è imposta dal database, anche in presenza di difetti del codice. | Scritture errate deliberate con l'utente applicativo falliscono al commit. |
| NFR-C7 | Quando il client rinuncia ad attendere, l'esito sul server è già deciso; un esito incerto non produce mai un secondo effetto. | Test sulla gerarchia dei tempi; test di risposta persa con verifica dell'esito. |

### 7.2 Sicurezza

| ID | Requisito | Verifica |
|---|---|---|
| NFR-S1 | Le password sono conservate solo come hash Argon2id. | Revisione dello schema; test sul formato dell'hash. |
| NFR-S2 | Access token di 10 minuti con profilo verificato (algoritmo, emittente, destinatario, claim obbligatorie); refresh token opaco, conservato come hash, ruotato a ogni uso; revoca atomica per sessione o per versione di sicurezza. | Test di profilo, scadenza, rotazione, riuso e revoca concorrente. |
| NFR-S3 | Un utente non può leggere né modificare risorse altrui; il sistema risponde come se la risorsa non esistesse. | Test di accesso incrociato su ogni endpoint con identificatore. |
| NFR-S4 | Ogni endpoint dichiara i ruoli ammessi; per impostazione predefinita tutto è negato. | Matrice di test ruolo × endpoint. |
| NFR-S5 | Nessun segreto nel repository né nei log (password, token, chiavi). | Revisione; test sui log degli endpoint di autenticazione. |
| NFR-S6 | Ogni input è validato al confine dell'API; le query usano solo parametri. | Test di validazione; revisione delle query native. |
| NFR-S7 | Gli endpoint di autenticazione sono protetti da limitazione di frequenza e da un limite agli hash simultanei. | Test del limite agli hash; test manuale documentato sul reverse proxy. |
| NFR-S8 | Le operazioni privilegiate e quelle che muovono denaro rifiutano un access token emesso prima di un cambio di ruoli, di un cambio password o di una disabilitazione. | Test con un token conservato e poi superato (M5). |

Il progetto non dichiara che il sistema sia "sicuro": dichiara quali controlli sono implementati e come sono verificati.

### 7.3 Prestazioni e scalabilità

Le soglie numeriche sono **provvisorie**: servono a far fallire un test, non a descrivere il sistema. Vanno confermate o riviste dopo la prima misura (M10).

| ID | Requisito | Verifica |
|---|---|---|
| NFR-P1 | Il costo di una pagina dell'estratto conto senza filtri non dipende dalla profondità della pagina. Per l'estratto filtrato è un obiettivo, non una garanzia, finché non è misurato. | `EXPLAIN (ANALYZE, BUFFERS)` a profondità diverse su un dataset di almeno 5 milioni di movimenti, anche con distribuzioni sbilanciate e filtri rari. |
| NFR-P2 | Le query di analytics per un utente leggono solo le righe di quell'utente nel periodo richiesto. | Piano di esecuzione sullo stesso dataset. |
| NFR-P3 | Test di carico con scenari dichiarati; soglia provvisoria: p95 di `POST /transfers` sotto 300 ms con 50 utenti virtuali. | Scenari k6; risultati nel rapporto di misura con hardware indicato. |
| NFR-P4 | Il ritardo dell'elaborazione asincrona è osservabile e, in condizioni normali, dell'ordine dei secondi. | Metrica dell'età dell'evento più vecchio in attesa. |
| NFR-SC1 | Le istanze applicative non conservano stato in memoria tra una richiesta e l'altra. | Due istanze dietro reverse proxy superano gli stessi test funzionali (M11, livello 2). Se il livello 2 non viene completato, il requisito resta "da verificare". |
| NFR-SC2 | Con più istanze, nessun evento asincrono viene elaborato due volte negli effetti e nessun lavoro pianificato produce risultati duplicati. | Test con due worker concorrenti (M6) e con due contesti applicativi (M7); con due istanze reali in M11 (livello 2). |

### 7.4 Affidabilità e osservabilità

| ID | Requisito | Verifica |
|---|---|---|
| NFR-R1 | Un evento di dominio registrato non va perso se il processo si interrompe. | Test che interrompe l'elaborazione e controlla la riconsegna. |
| NFR-R2 | Le consegne fallite vengono ritentate con attesa crescente e, dopo 10 tentativi, messe da parte e rese visibili. | Test con un consumatore che fallisce sempre. |
| NFR-R3 | L'arresto dell'applicazione completa le richieste in corso prima di chiudere. | Test manuale documentato. |
| NFR-O1 | Log strutturati in JSON con identificativo di richiesta e, se presente, identificativo utente. | Revisione dell'output; test su una richiesta campione. |
| NFR-O2 | Metriche tecniche e di business esposte in formato Prometheus, con dashboard versionate. | Dashboard Grafana avviate da Docker Compose. |
| NFR-O3 | Endpoint di salute distinti per "processo vivo" e "pronto a ricevere traffico". | Chiamata agli endpoint con database acceso e spento. |

### 7.5 Manutenibilità e usabilità

| ID | Requisito | Verifica |
|---|---|---|
| NFR-M1 | I confini tra moduli sono verificati automaticamente. | Test di architettura in CI. |
| NFR-M2 | Lo schema del database evolve solo tramite migrazioni versionate. | Avvio da database vuoto in CI. |
| NFR-M3 | Ogni invariante del dominio ha almeno un test che fallisce se l'invariante viene violata. | Tabella invarianti → test nel [modello di dominio](DOMAIN_MODEL.md). |
| NFR-M4 | I tipi usati dal frontend derivano dal contratto OpenAPI generato dal backend. | Controllo di allineamento tra tipi generati e versionati: in locale fino a M5, poi in CI. |
| NFR-M5 | L'intero sistema si avvia in locale con un solo comando. | `docker compose up` da repository appena clonato (da M5). La demo del nucleo si avvia seguendo il README. |
| NFR-U1 | Interfaccia in italiano, utilizzabile da tastiera e leggibile su schermi da 360 px in su. | Verifica manuale con lista di controllo; WCAG 2.1 AA come riferimento, senza certificazione. |
| NFR-U2 | Ogni errore mostrato all'utente dice che cosa è successo e che cosa può fare. | Revisione dei messaggi associati ai codici di errore. |

## 8. User stories e criteri di accettazione

I criteri sono scritti come esempi verificabili. I codici di errore sono definiti nella [specifica API](API_SPECIFICATION.md).

### US-01 — Registrazione
*Come visitatore voglio registrarmi con email e password, per poter aprire un conto.*

- Dato un indirizzo email non ancora registrato e una password di almeno 12 caratteri, quando invio la registrazione, allora ricevo conferma e posso accedere.
- Data un'email già registrata (anche con maiuscole diverse), quando invio la registrazione, allora ricevo l'errore `EMAIL_ALREADY_REGISTERED` e nessun utente viene creato.
- Data una password più corta di 12 caratteri, quando invio la registrazione, allora ricevo un errore di validazione che indica il campo.

### US-02 — Sessione
*Come cliente voglio restare autenticato mentre uso l'applicazione, senza reinserire la password a ogni ricarica.*

- Date credenziali corrette, quando accedo, allora ricevo un access token e il browser riceve un cookie di refresh non leggibile da JavaScript.
- Dato un access token scaduto e un refresh token valido, quando l'applicazione chiede il rinnovo, allora ricevo un nuovo access token e il refresh token precedente smette di valere.
- Dato un refresh token già usato, quando viene presentato di nuovo oltre la finestra di tolleranza, allora tutte le sessioni della stessa famiglia vengono revocate e l'evento finisce nell'audit.
- Date credenziali errate per 5 volte consecutive, quando riprovo, allora l'accesso resta bloccato per 15 minuti anche con la password giusta.
- Date due schede aperte che rinnovano la sessione nello stesso momento, quando entrambe ricevono la risposta, allora nessuna delle due viene disconnessa (M5).
- Data una sessione revocata mentre un'altra richiesta la sta rinnovando, quando la revoca è confermata, allora nessun token di quella sessione permette più di rinnovarla.

### US-03 — Apertura conto
*Come cliente voglio aprire un conto, per ricevere e inviare denaro.*

- Dato un cliente con meno di 5 conti, quando apre un conto, allora ottiene un conto attivo con saldo zero e numero univoco.
- Dato un cliente con 5 conti, quando ne apre un altro, allora riceve `ACCOUNT_LIMIT_REACHED`, anche se due richieste arrivano nello stesso istante.

### US-04 — Saldo e movimenti
*Come cliente voglio vedere saldo e movimenti dei miei conti, per sapere come sto usando il denaro.*

- Dato un conto con movimenti, quando apro l'estratto, allora vedo i movimenti dal più recente, ciascuno con importo, direzione, controparte, causale e saldo risultante.
- Dato un estratto lungo, quando scorro verso il basso, allora le pagine successive arrivano senza duplicati né salti, anche se nel frattempo arrivano nuovi movimenti.
- Dato l'identificativo di un conto non mio, quando ne chiedo i movimenti, allora ricevo "non trovato".

### US-05 — Bonifico
*Come cliente voglio trasferire denaro a un altro conto, sapendo che l'operazione o riesce del tutto o non avviene.*

- Dato un conto con 100,00 € e un beneficiario valido, quando dispongo 30,00 €, allora il mio saldo diventa 70,00 €, quello del beneficiario aumenta di 30,00 € e compaiono un addebito e un accredito collegati allo stesso trasferimento.
- Dato un conto con 100,00 €, quando dispongo 100,01 €, allora ricevo `INSUFFICIENT_FUNDS` e nessun saldo cambia.
- Dato un conto con 100,00 €, quando partono insieme due bonifici da 80,00 €, allora ne riesce esattamente uno.
- Dato un conto bloccato (mio o del beneficiario), quando dispongo un bonifico, allora viene rifiutato.
- Dato un importo con più decimali di quelli previsti dalla valuta, quando lo invio, allora viene rifiutato e non arrotondato.
- Dato il conto di sistema `WORLD` come beneficiario, quando dispongo un bonifico, allora viene rifiutato e nessun saldo cambia.

### US-06 — Retry sicuro
*Come cliente voglio poter ripetere un bonifico dopo un errore di rete, senza rischiare di pagare due volte.*

- Data una richiesta di bonifico andata a buon fine, quando la ripeto con la stessa chiave di idempotenza e lo stesso contenuto entro 24 ore, allora ricevo la stessa risposta, byte per byte, e non viene creato un secondo trasferimento.
- Data la stessa chiave con un contenuto diverso, quando invio la richiesta, allora ricevo `IDEMPOTENCY_KEY_REUSED`.
- Date 20 richieste identiche inviate in parallelo, quando terminano, allora esiste un solo trasferimento.
- Dato un bonifico la cui risposta si è persa, quando ricarico o riapro la pagina, allora l'applicazione lo mostra come "esito da verificare", ne chiede l'esito al server e non invia un nuovo bonifico senza la mia conferma esplicita.
- Dato un bonifico ancora in elaborazione, quando ne verifico l'esito, allora vedo "in elaborazione" e non mi viene proposto di ripeterlo.
- Dato un bonifico mai arrivato al server, quando sono passati almeno 60 secondi dall'invio, allora l'applicazione lo mostra come "non eseguito" e posso disporlo di nuovo.
- Dato un bonifico da verificare, quando ispeziono il `localStorage` del browser, allora trovo solo la chiave, il tipo di operazione e l'istante, senza importo né beneficiario.

### US-07 — Verifica del beneficiario
*Come cliente voglio vedere a chi appartiene un numero di conto prima di confermare, per non sbagliare destinatario.*

- Dato un numero di conto esistente, quando lo inserisco, allora vedo nome e iniziale del cognome dell'intestatario.
- Dato un numero con cifre di controllo errate, quando lo inserisco, allora l'errore viene segnalato prima dell'invio.

### US-08 — Analisi delle spese
*Come cliente voglio vedere dove vanno i miei soldi, per decidere dove risparmiare.*

- Dati movimenti in uscita in un mese, quando apro l'analisi del mese, allora vedo il totale per categoria e la quota di ciascuna.
- Dato un giroconto tra due miei conti, quando apro l'analisi, allora non compare né tra le spese né tra le entrate.
- Dato un bonifico appena eseguito, quando apro l'analisi, allora lo trovo entro pochi secondi (l'analisi è aggiornata in modo asincrono).

### US-09 — Budget
*Come cliente voglio fissare un limite mensile per categoria, per tenere sotto controllo le spese.*

- Dato un budget di 400,00 € per `GROCERIES` e spese per 340,00 € nel mese, quando apro i budget, allora vedo l'85% consumato e lo stato `WARNING`.
- Dato un budget già esistente per una categoria, quando ne creo un altro per la stessa categoria, allora ricevo `BUDGET_ALREADY_EXISTS`.
- Dato un budget modificato in due schede, quando salvo la seconda modifica, allora ricevo `CONCURRENT_MODIFICATION` invece di sovrascrivere la prima.

### US-10 — Notifiche
*Come cliente voglio essere avvisato quando ricevo denaro.*

- Dato un bonifico in arrivo, quando viene registrato, allora entro pochi secondi trovo una notifica con importo e ordinante.
- Data una consegna dell'evento ripetuta dal sistema, quando viene rielaborata, allora non compare una seconda notifica.

### US-11 — Deposito e prelievo allo sportello
*Come operatore voglio registrare un deposito o un prelievo su un conto cliente.*

- Dato un conto attivo, quando registro un deposito di 500,00 €, allora il saldo aumenta di 500,00 € e il conto di sistema `WORLD` diminuisce dello stesso importo.
- Dato un cliente senza ruolo operatore, quando chiama l'endpoint di deposito, allora riceve "accesso negato".

### US-12 — Blocco di un conto
*Come operatore voglio bloccare un conto sospetto.*

- Dato un conto attivo, quando lo blocco indicando il motivo, allora i bonifici in uscita e in entrata disposti dai clienti vengono rifiutati e l'azione compare nell'audit con il mio identificativo.
- Dato un bonifico in corso sullo stesso conto nello stesso istante, quando arriva il blocco, allora il bonifico o si completa prima del blocco o viene rifiutato: non esiste uno stato intermedio.

### US-13 — Storno
*Come operatore voglio annullare gli effetti di un trasferimento errato senza cancellarne la traccia.*

- Dato un trasferimento, quando lo storno, allora viene creato un nuovo trasferimento di tipo `REVERSAL` con conti invertiti e l'originale resta invariato.
- Dato un trasferimento già stornato, quando lo storno di nuovo (anche in parallelo), allora ricevo `TRANSFER_ALREADY_REVERSED`.

### US-14 — Audit
*Come operatore voglio ricostruire chi ha fatto che cosa.*

- Data un'azione di business andata a buon fine, quando cerco nell'audit, allora trovo attore, azione, risorsa, esito, data e identificativo di richiesta.
- Dato un accesso fallito o negato, quando cerco nell'audit, allora trovo l'evento anche se nessun dato è stato modificato.
- Dato un tentativo di leggere il conto di un altro utente, quando il sistema risponde `404`, allora il tentativo compare comunque nell'audit, con attore, risorsa richiesta e identificativo di richiesta, senza dati del titolare (M5).

### US-15 — Monitoraggio operativo
*Come amministratore voglio sapere se l'elaborazione asincrona e la contabilità sono in salute.*

- Data una consegna fallita 10 volte, quando apro il monitor, allora la vedo tra le consegne `DEAD` con l'ultimo errore e posso ritentarla.
- Data una riconciliazione eseguita, quando ne apro l'esito, allora vedo il numero di conti controllati e l'elenco degli eventuali scostamenti.

## 9. Ambito della prima release e roadmap

### 9.1 Demo del nucleo (fine della Fase 1)

È una milestone indipendente e verificabile, con criteri propri e un tag dedicato. Il piano ne descrive i criteri e i punti di controllo.

Fetta verticale che dimostra il nucleo:

- Registrazione, accesso e rinnovo della sessione.
- Apertura conto ed elenco conti con saldo.
- Bonifico con chiave di idempotenza, risposta salvata e replay identico.
- Recupero di un'operazione con esito incerto dopo un ricaricamento della pagina.
- Estratto movimenti con paginazione a cursore.
- Dati demo minimi (due clienti con fondi iniziali), creati da un seed idempotente.
- `./mvnw verify` verde in locale, compresi test di concorrenza, test dei vincoli del database e riconciliazione.

Fuori dalla demo, ma dentro la v1: verifica del beneficiario nell'interfaccia (l'API c'è già), nginx e limiti di frequenza, controllo del contratto OpenAPI in CI.

### 9.2 Release v1

La v1 ha due livelli.

**Livello 1, impegno della v1.** Tutti i requisiti **M**, più:

- sicurezza avanzata e audit (M5);
- outbox e notifiche (M6);
- sezione operativa con API complete e interfaccia essenziale (M7);
- proiezione analytics, spese per categoria, ricostruzione e simulatore (M8);
- osservabilità (M9);
- misure su volume e carico (M10);
- README e test end-to-end (M11).

**Livello 2, se la velocità osservata lo consente**, in quest'ordine: esecuzione con due istanze; andamento mensile (FR-AN-02); interfaccia operativa completa; budget e avvisi (FR-AN-04, FR-AN-05).

**Ordine di rinuncia**, inverso: budget e avvisi → ampiezza dell'interfaccia operativa → analytics oltre le spese per categoria → esecuzione con due istanze → caricatore di volume ridotto (1 milione di registrazioni invece di 5). Un requisito rinviato si segna come **"rinviato"**, con la motivazione, mai come "soddisfatto". Il nucleo contabile, l'idempotenza, la sicurezza e l'audit non si riducono.

### 9.3 Roadmap oltre la v1

Ogni voce entra in lavorazione solo quando si verifica la condizione indicata. Senza quella condizione sarebbe complessità non giustificata.

| Evoluzione | Condizione d'ingresso |
|---|---|
| Message broker (Kafka o RabbitMQ) alimentato dall'outbox | Un consumatore esterno al monolite, oppure un ritardo dell'outbox misurato e non riducibile via polling. |
| Cache o limitazione di frequenza distribuita (Redis) | Una lettura calda misurata che il database non regge, oppure limiti per utente da condividere tra istanze. |
| Notifiche in tempo reale (SSE o WebSocket) | Il polling risulta inadeguato per l'esperienza d'uso o troppo costoso per il carico misurato. |
| Multi-valuta con cambio | Decisione di prodotto; richiede tassi, arrotondamenti e conti di transito. |
| Bonifici programmati e ricorrenti | Decisione di prodotto; è una risorsa distinta dal trasferimento, che resta un fatto già avvenuto. |
| Limiti operativi giornalieri per conto | Decisione di prodotto; il lock sul conto ordinante li rende già serializzabili. |
| Autenticazione a due fattori, identity provider esterno (OIDC) | Necessità di single sign-on o di un secondo canale di verifica. |
| Partizionamento del ledger, repliche in lettura | Tabelle e piani di esecuzione misurati che mostrano un degrado reale. |
| Kubernetes e deploy su cloud | Necessità di alta disponibilità o di scalare oltre una singola macchina. |
| Estrazione di un modulo in servizio separato | Esigenze di scalabilità o rilascio indipendenti, dimostrate. |
| Elementi del livello 2 non completati nella v1 (due istanze, andamento mensile, interfaccia operativa completa, budget e avvisi) | Tempo residuo dopo la v1; restano segnati come "rinviati". |
| Ricategorizzazione dei movimenti, chiusura conto, export dell'estratto | Tempo residuo dopo la v1. |
