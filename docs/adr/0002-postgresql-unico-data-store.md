# ADR-0002 — PostgreSQL come unico archivio dati

- **Stato:** Accettata
- **Data:** novembre 2026

## Contesto

Il sistema ha bisogno di:

- transazioni ACID;
- lock di riga con tempi di attesa controllabili;
- vincoli dichiarativi (`CHECK`, unicità, chiavi esterne);
- una coda affidabile per l'elaborazione asincrona;
- un archivio per chiavi di idempotenza, refresh token e lock dei lavori pianificati;
- campi semi-strutturati (payload degli eventi, dettagli dell'audit).

Tutto deve girare su una sola macchina e restare semplice da operare.

## Decisione

PostgreSQL è l'unico archivio dati: dominio, outbox, idempotenza, audit, refresh token e lock dei lavori pianificati. Un solo database, con uno schema per modulo ([ADR-0001](0001-modular-monolith.md)) e due utenti: `bankingsim_owner` per le migrazioni e `bankingsim_app` per l'applicazione, con privilegi ridotti.

Si usa la major stabile più recente disponibile al momento di M0.

## Alternative considerate

| Alternativa | Motivo dello scarto |
|---|---|
| SQL Server | Tecnicamente valido. È già noto, quindi insegna meno; l'immagine è più pesante; il modello di concorrenza predefinito usa lock in lettura, salvo attivare la snapshot isolation. |
| MySQL | Valido, ma con supporto più limitato a vincoli `CHECK`, indici parziali e alcune forme di lock. |
| Un database per modulo | Renderebbe distribuita la transazione del trasferimento. |
| Redis accanto a PostgreSQL (cache, idempotenza, lock) | Un secondo archivio non transazionale con il primo: la chiave di idempotenza e l'effetto non potrebbero essere confermati insieme. |
| Message broker accanto a PostgreSQL | Vedi [ADR-0007](0007-transactional-outbox.md). |
| Database documentale (MongoDB) | Le transazioni su più documenti esistono, ma vincoli e lock di riga, centrali per un ledger, sono più naturali in un database relazionale. |

## Conseguenze

**Positive**

- Un solo confine transazionale: outbox, idempotenza e audit sono atomici con i dati di business.
- Un solo componente con stato da avviare, salvare e osservare.
- Funzioni mature per i problemi del progetto: `SELECT … FOR UPDATE [SKIP LOCKED]`, `ON CONFLICT`, indici parziali, lock consultivi, `jsonb`.

**Negative**

- Un solo punto di contesa e di guasto.
- Una coda su database ha una capacità inferiore a un broker dedicato.
- Il database scala soprattutto in verticale.
- Si usano funzioni specifiche di PostgreSQL. Il legame è accettato: cambiare database non è un obiettivo.

## Verifica

- Tutti i test di integrazione girano su PostgreSQL reale ([ADR-0013](0013-test-con-postgresql-reale.md)).
- Le misure di M10 mostrano dove il database si satura; il rapporto le documenta.
