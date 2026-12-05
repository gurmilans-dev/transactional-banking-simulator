# ADR-0001 — Modular monolith con confini verificati

- **Stato:** Accettata
- **Data:** novembre 2026
- **Revisione:** dopo la revisione indipendente della Fase 0 (vedi "Revisioni")

## Contesto

Transactional Banking Simulator ha sette aree funzionali: identità, conti e ledger, analytics, notifiche, audit, operatività, simulazione. Devono restare separate per essere comprensibili e manutenibili.

L'operazione centrale, il trasferimento, deve però aggiornare in modo atomico saldi, registrazioni contabili, chiave di idempotenza, audit ed eventi. Il progetto ha un solo sviluppatore, tempo limitato e una sola macchina.

## Decisione

Un'unica applicazione Spring Boot con un unico database, divisa in moduli.

- Un package di primo livello per modulo sotto `io.github.gurmilansdev.bankingsim`. L'API pubblica sta nel package radice del modulo; l'implementazione nei sotto-package.
- Un sotto-package può essere usato da altri moduli solo se è dichiarato **interfaccia con nome** di Spring Modulith (`@NamedInterface` nel suo `package-info.java`). È il caso dei sotto-package di `platform` (`directory`, `idempotency`, `outbox`, `web`, `security`, `time`). Senza questa dichiarazione Spring Modulith considera interno ogni sotto-package.
- Uno schema PostgreSQL per modulo. Solo il modulo proprietario legge e scrive le sue tabelle.
- **Nessuna chiave esterna tra schemi.** I riferimenti a dati di un altro modulo sono identificativi senza vincolo. Così la migrazione di un modulo non tocca mai le tabelle di un altro e gli schemi si possono creare in qualunque ordine.
- Dipendenze tra moduli senza cicli. Le reazioni ai fatti di un altro modulo passano dagli eventi dell'outbox ([ADR-0007](0007-transactional-outbox.md)).
- Confini verificati da un test eseguito in CI, con Spring Modulith.

## Alternative considerate

| Alternativa | Vantaggi | Motivo dello scarto |
|---|---|---|
| Microservizi | Rilascio e scalabilità indipendenti; confini imposti dalla rete. | Il trasferimento diventerebbe una transazione distribuita, con saga, compensazioni e stati intermedi visibili. Il tempo andrebbe in infrastruttura invece che in Java e Spring. Nessun requisito chiede scalabilità indipendente. |
| Monolite a layer globali (`controller`, `service`, `repository`) | Il più semplice da avviare. | Nessun confine tra aree funzionali: l'accoppiamento cresce senza che nessuno se ne accorga. |
| Maven multi-module | Confini imposti dal compilatore. | Più configurazione di build e refactoring più lenti nella fase iniziale. Resta l'evoluzione naturale se il test non bastasse. |
| Architettura esagonale completa per modulo | Dominio indipendente dal framework. | Raddoppia le classi (modello di dominio, modello di persistenza, mapper) per proteggersi da un cambio di tecnologia non previsto. Vedi [ADR-0010](0010-jpa-hibernate-e-flyway.md). |
| `platform` come modulo aperto | Nessuna dichiarazione da mantenere. | Rende pubblico ogni dettaglio interno di `platform`, perdendo l'incapsulamento. |
| Chiavi esterne verso `identity.app_user` | Integrità referenziale anche tra moduli. | La migrazione di `identity` dovrebbe modificare tabelle di altri moduli, e l'ordine delle milestone dipenderebbe da un dettaglio di schema. Gli utenti non vengono mai cancellati, quindi il beneficio è minimo. |

## Conseguenze

**Positive**

- Un trasferimento è una transazione ACID locale.
- Un solo processo da avviare, osservare e testare.
- I confini restano espliciti. Un modulo potrà diventare un servizio separato, se le misure lo giustificheranno, perché comunica già tramite API ed eventi e non ha vincoli di schema verso altri moduli.

**Negative**

- I confini sono garantiti da un test, non dal compilatore: un import sbagliato compila e fallisce solo nella verifica.
- Rilascio e scalabilità riguardano l'intera applicazione.
- Un guasto grave in un modulo, come l'esaurimento del pool di connessioni, colpisce tutti gli altri.
- Un riferimento tra moduli non è protetto da un vincolo: un identificativo sbagliato verrebbe accettato. Il rischio è contenuto perché il riferimento viene dall'utente autenticato o da un evento.

## Verifica

- Test `ApplicationModules.of(BankingSimulatorApplication.class).verify()` in CI: fallisce per cicli tra moduli e per accessi a package interni di un altro modulo.
- Test su `pg_constraint`: nessuna chiave esterna punta a una tabella di un altro schema.
- Revisione: nessuna query SQL nativa nomina tabelle di uno schema che non appartiene al modulo.

## Note di implementazione

**M0, incremento 4.**

- **Versione, nessun ripiego.** Spring Modulith 2.1.2. Non è gestito dal BOM di Spring Boot, ma il suo build dichiara Spring Boot 4.1.2: è compilato proprio contro la versione in uso. ArchUnit diretto non serve. La versione va aggiornata insieme a Spring Boot (Boot 4.2 va con Modulith 2.2).
- **Solo due artefatti.** `spring-modulith-api`, cioè le annotazioni dei `package-info.java`, senza comportamento a runtime; `spring-modulith-core` nei soli test. Nessuno starter: niente registro eventi (l'outbox è del progetto, [ADR-0007](0007-transactional-outbox.md)), niente supporto a runtime, niente `moments`. I confini sono quindi verificati staticamente dai test, non imposti mentre l'applicazione gira.
- **Dichiarazioni.** Ogni modulo dichiara `@ApplicationModule` con `allowedDependencies` esplicite, tradotte dal grafo dell'[architettura §5.2](../SOFTWARE_ARCHITECTURE.md#52-dipendenze-ammesse). Nessun modulo è aperto.
- **Interfacce con nome di `platform`.** Oggi sono `web`, `security` e `time`. `idempotency` (M3) e `outbox` (M6) si dichiarano insieme al primo tipo che espongono. Gli altri moduli le usano dichiarando `"platform :: *"`, che consente tutti e soli i package marcati con `@NamedInterface`: non il package radice di `platform`, che non contiene API, né i suoi sotto-package interni. Una nuova interfaccia con nome amplia la superficie pubblica di `platform` per tutti i moduli, quindi richiede una revisione architetturale.
- **Classi di test fuori dal modello.** `ApplicationModules.of(BankingSimulatorApplication.class)` analizza solo le classi di produzione, quindi `io.github.gurmilansdev.bankingsim.support` non diventa un modulo. Verificato con un controesempio: includendo le classi di test, `support` compare come modulo.
- **Il limite dei moduli vuoti.** In M0 i moduli contengono solo `package-info.java`, quindi `verify()` non ha codice da controllare. Spring Modulith, inoltre, risolve `allowedDependencies` solo quando giudica una dipendenza reale: un nome di modulo sbagliato passerebbe. `ModularityTest` verifica per questo anche le dichiarazioni: moduli, interfacce con nome, dipendenze consentite esistenti e senza cicli. Ripete poi la verifica su una fixture (`io.github.gurmilansdev.bankingsim.support.modularity`) che viola le regole di proposito: uso di un tipo interno, dipendenza non dichiarata, ciclo.
- **Prova che il controllo funziona.** Con dipendenze vietate temporanee nel codice di produzione (`ledger` verso un interno di `platform` e verso `identity`), `verify()` le ha segnalate entrambe. Con un nome sbagliato in `allowedDependencies`, `verify()` è rimasto verde e ha fallito il test sulle dichiarazioni. Con un ciclo tra le dipendenze dichiarate, il test lo ha trovato. Tutte le modifiche sono state rimosse.

**M5, DI-33.**

- **Nuova interfaccia con nome `directory`,** dopo la revisione architetturale richiesta per ogni nuova interfaccia (approvata in M5). Contiene solo `AccountHolders`: da identificativi di utente a nomi da mostrare, interi per chi chiama e mascherati per gli altri. È un'inversione di dipendenza: `platform` dichiara la porta, `identity` la implementa (`AccountHoldersService`), `ledger.web` la usa. Il grafo non cambia: `ledger` e `identity` dipendevano già da `platform :: *`, e nessuna freccia `ledger → identity` è stata aggiunta (`ModularityTest`: le interfacce di `platform` sono ora `directory`, `idempotency`, `security`, `time`, `web`, e `verify()` è verde).
- **Alternativa scartata per ora:** proiezione dei nomi mascherati nello schema `ledger`, alimentata da eventi di `identity`. Richiederebbe l'outbox (M6), un contratto degli eventi in un modulo neutro (DI-22) e porterebbe un dato personale nello schema bancario.

## Revisioni

- **Fase 0** — Aggiunte le interfacce con nome per i sotto-package di `platform` (DI-07) ed eliminate le chiavi esterne tra schemi, prima ammesse verso `identity.app_user` (DI-06). Vedi il [registro delle questioni](../DESIGN_ISSUES.md).
- **M5** — Aggiunta l'interfaccia con nome `platform.directory` per i nomi degli intestatari (DI-33).
