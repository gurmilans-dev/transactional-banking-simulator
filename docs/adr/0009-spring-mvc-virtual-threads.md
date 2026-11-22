# ADR-0009 — Spring MVC con virtual threads

- **Stato:** Accettata
- **Data:** novembre 2026
- **Revisione:** dopo la revisione indipendente della Fase 0 (vedi "Revisioni")

## Contesto

L'applicazione esegue transazioni JDBC, per natura bloccanti: ogni richiesta passa gran parte del tempo ad aspettare il database. Il modello di esecuzione deve servire molte richieste contemporanee, restare semplice da scrivere e da diagnosticare, ed essere compatibile con JPA.

## Decisione

Spring MVC, con i virtual threads abilitati (`spring.threads.virtual.enabled=true`), su Java 21 LTS.

- Ogni richiesta gira su un virtual thread; il codice è sequenziale e bloccante.
- Quando un virtual thread si blocca sull'I/O, la JVM libera il thread di sistema sottostante.
- Il limite effettivo alla concorrenza diventa il **pool di connessioni** (HikariCP). Si parte dal valore predefinito (10 connessioni) e lo si tara con le misure di M10, insieme ai tempi massimi di attesa.
- Il pool è condiviso tra richieste interattive, worker e lavori in background. Il worker usa al più 2 connessioni, e un limite di concorrenza sui comandi di scrittura, inferiore alla dimensione del pool, conserva capacità per le letture ([DI-23](../DESIGN_ISSUES.md#di-23--contesa-sul-pool-e-limiti-di-concorrenza)).
- Ogni attesa ha un tempo massimo, secondo la gerarchia della sezione 10.3 dell'[architettura](../SOFTWARE_ARCHITECTURE.md#103-tempi-massimi).
- I lavori costosi in CPU e memoria che non usano il pool, come gli hash Argon2, hanno un limite proprio: un semaforo ([ADR-0008](0008-autenticazione-jwt-refresh-rotation.md)).

## Alternative considerate

| Alternativa | Motivo dello scarto |
|---|---|
| Spring WebFlux con R2DBC | Il modello reattivo rende più difficili transazioni, debug e lettura degli stack trace, e non è compatibile con JPA. Il vantaggio riguarda carichi con moltissime connessioni lente e lunghe, non questo. |
| Spring MVC con thread di piattaforma | Funziona; la concorrenza è limitata dalla dimensione del pool di thread del server, e ogni thread costa memoria. |
| Java 25 LTS invece di 21 | Da JDK 24 un virtual thread bloccato dentro `synchronized` non tiene più occupato il thread di sistema. Java 21 è già installato ed è più rappresentativo degli ambienti aziendali attuali; il passaggio a 25 è la contromisura se le misure mostrassero *pinning* rilevante. |

## Conseguenze

**Positive**

- Codice sequenziale, stack trace leggibili, transazioni e `ThreadLocal` che funzionano come ci si aspetta.
- Costo basso per richiesta in attesa: il collo di bottiglia si sposta sul database, dove deve stare.

**Negative**

- Su Java 21 un virtual thread che si blocca dentro un blocco `synchronized` tiene occupato il thread di sistema (*pinning*). Va evitato nel codice del progetto e osservato nelle librerie.
- Molte richieste possono restare in attesa di una connessione: senza tempi massimi, un rallentamento del database diventerebbe una coda infinita.
- `ThreadLocal` costosi o grandi, moltiplicati per molti virtual threads, pesano sulla memoria.

**Confronto con ciò che già conosci**

- In Node.js c'è un solo thread con I/O asincrono, e bloccare ferma tutto. In Spring MVC bloccare è il modo normale di lavorare, perché ogni richiesta ha il suo thread.
- In ASP.NET Core `async`/`await` fa sì che il compilatore spezzi il metodo in continuazioni. Con i virtual threads il risultato è simile, ma lo ottiene la JVM a runtime e il codice resta sincrono.

## Verifica

- Registrazione con Java Flight Recorder durante i test di carico (M10), cercando gli eventi `jdk.VirtualThreadPinned`.
- Metriche del pool di connessioni (connessioni attive, richieste in attesa, tempo di attesa) durante gli scenari k6.
- Esperimenti con dimensioni diverse del pool, documentati nel rapporto di misura.
- Scenario di saturazione contemporanea di conto caldo, accessi e worker, misurando le richieste su conti indipendenti.

## Revisioni

- **Fase 0** — Aggiunti la ripartizione del pool tra richieste, worker e lavori in background, il legame con la gerarchia dei tempi e il limite agli hash (DI-05, DI-15, DI-23). Vedi il [registro delle questioni](../DESIGN_ISSUES.md).
