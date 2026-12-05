# ADR-0013 — Test di integrazione su PostgreSQL reale

- **Stato:** Accettata
- **Data:** novembre 2026
- **Revisione:** dopo la revisione indipendente della Fase 0 (vedi "Revisioni")

## Contesto

Le proprietà più importanti del sistema dipendono dal comportamento esatto del database: lock di riga, livelli di isolamento, vincoli (anche differiti), `ON CONFLICT`, `SKIP LOCKED`, lock consultivi, privilegi. Un test che non le esercita sul database reale non dimostra nulla su di esse.

Le race condition, inoltre, si manifestano solo con certi ordini degli eventi. Un test che lancia thread in parallelo e spera di incontrare l'ordine sbagliato può passare per caso.

## Decisione

**Ambiente.**

- I test di integrazione, di concorrenza e dell'API girano su **PostgreSQL reale avviato da Testcontainers**, della stessa versione usata in sviluppo.
- **Un container condiviso** per l'intera esecuzione della suite, per contenere i tempi.
- **Isolamento tra test con la pulizia dei dati**, eseguita dall'utente proprietario, oppure con dati unici per test. Non con `@Transactional` sui test.
- L'applicazione di test si collega come **`bankingsim_app`**, Flyway come **`bankingsim_owner`**: gli stessi utenti e privilegi dell'esecuzione reale, con credenziali configurate esplicitamente.

**Tecniche.**

- **Interleaving forzati.** Il test tiene un lock con una propria connessione (una riga, un lock consultivo), avvia la transazione da verificare, attende di vederla bloccata in `pg_stat_activity` (`wait_event_type = 'Lock'`) e poi rilascia il lock nell'ordine voluto. L'ordine pericoloso si ottiene a ogni esecuzione, senza ganci nel codice di produzione. Le partenze simultanee ripetute restano come verifica aggiuntiva.
- **Consumatori di test bloccanti** (latch) per i worker, per fermarli in un punto preciso.
- **Vincoli del database** provati con scritture deliberatamente errate eseguite dall'utente applicativo, fino al commit.
- **Risposta persa:** un filtro presente solo nei test che scarta la risposta dopo il commit.
- **Arresti reali del processo** per worker e lavori in background (da M6).
- **Browser attraverso il proxy:** Playwright con nginx per cookie e rinnovo tra schede (da M5).

**Perché niente `@Transactional` sui test di integrazione.** Annullare la transazione alla fine del test è comodo, ma:

- i thread di un test di concorrenza non vedono i dati non confermati del thread principale;
- il codice sotto test non arriva mai al commit, quindi vincoli differiti, lock rilasciati al commit e comportamento dopo il commit non vengono esercitati: il trigger della partita doppia non scatterebbe mai;
- la transazione del test avvolge quella del codice, alterandone la propagazione.

## Alternative considerate

| Alternativa | Motivo dello scarto |
|---|---|
| H2 in memoria, anche in modalità di compatibilità PostgreSQL | Lock, isolamento e dialetto diversi: un test di concorrenza verde su H2 non dice nulla sul comportamento reale. |
| PostgreSQL incorporato (librerie che avviano i binari senza Docker) | Evita Docker, ma con meno controllo su versione e configurazione. |
| Database di sviluppo condiviso | Test non isolati e non riproducibili. |
| Mock dei repository | Utili per i test di unità della logica; non verificano niente di ciò che conta qui. |
| Ganci nel codice di produzione per fermare le transazioni in punti precisi | Codice di test dentro il codice di produzione; i lock tenuti dal test ottengono lo stesso risultato dall'esterno. |
| Solo partenze simultanee ripetute | Possono passare per caso: l'ordine pericoloso non è garantito. |

## Conseguenze

**Positive**

- I test verificano il comportamento che conta, con gli stessi privilegi della produzione.
- Le race condition si riproducono a ogni esecuzione, non per fortuna.
- Stesso ambiente in locale e in CI.

**Negative**

- Docker è necessario per eseguire la suite.
- Suite più lenta dei test in memoria; va tenuto d'occhio il tempo totale.
- La pulizia dei dati tra test va progettata con cura per non introdurre dipendenze tra test.
- Gli interleaving forzati richiedono di conoscere quali lock prende il codice: il test è più legato all'implementazione.
- Con `@ServiceConnection` l'applicazione si collegherebbe come superutente del container, e i test sui privilegi passerebbero per il motivo sbagliato.

## Verifica

- Il test sui privilegi fallisce se l'applicazione si collega con un utente con troppi permessi: è anche la prova che la configurazione dei test è corretta.
- Ogni race condition del catalogo ha un test con interleaving forzato, o una motivazione scritta se non è possibile.
- Tempo della suite registrato in CI; se supera una soglia ragionevole si interviene (container riutilizzato, test paralleli).

## Note di implementazione

**M0, incremento 3.**

- **Container come bean.** Il container PostgreSQL è un bean del contesto Spring di test (`PostgresTestConfiguration`): nasce con il contesto e si ferma quando il contesto viene chiuso, per espulsione dalla cache o alla fine della JVM. Un contesto in cache non può quindi puntare a un container già fermato. Verificato con un esperimento: con la cache ridotta a un solo contesto, ogni espulsione chiude insieme contesto e container.
- **Stessa immagine e stessa inizializzazione.** L'immagine è la stessa di `infra/compose.yaml`, e un test unitario controlla che lo resti. Lo script di inizializzazione è lo stesso dell'ambiente di sviluppo. Le proprietà che dipendono dal container (URL e password) le registra un `DynamicPropertyRegistrar`; gli utenti restano quelli di `application.yml`.
- **Una sola configurazione.** `@IntegrationTest` fissa un'unica configurazione di contesto, così tutti i test di integrazione condividono un contesto e un container. Le annotazioni che cambiano la configurazione (`@MockitoBean`, `@DirtiesContext`, `@TestPropertySource`, un altro `@Import`) creano un nuovo contesto e un nuovo container: vanno motivate.
- **Regole dei test:**
  - niente `@Transactional` sui test;
  - dati unici per ogni test, nessuna dipendenza dall'ordine di esecuzione;
  - fixture strutturali (DDL) eseguite dal proprietario, in uno dei due modi seguenti a seconda di chi le usa:
    - **usate dalla stessa transazione che le crea:** la fixture si crea e si verifica prima di un `ROLLBACK`. Il DDL di PostgreSQL è transazionale, quindi per le altre sessioni la fixture non è mai esistita;
    - **usate da un'altra connessione** (per esempio dall'applicazione): DDL ed eventuali `GRANT` confermati insieme in un'unica transazione. Una modifica non confermata, anche al catalogo, è invisibile alle altre sessioni, che non troverebbero la tabella (`42P01`). Nomi unici per ogni test; rimozione da parte del proprietario in un blocco `finally`, con `lock_timeout` così che la rimozione fallisca invece di restare in attesa;
  - istruzioni che devono fallire eseguite su connessioni dedicate (`TestDatabase`), mai sul pool dell'applicazione.
- **Pulizia dei dati.** La pulizia delle tabelle, eseguita dal proprietario, si aggiunge in M1 insieme alle prime tabelle.
- **Prova che il controllo funziona.** Il test che verifica che il pool si colleghi come `bankingsim_app` fallisce se l'applicazione usa un utente con più poteri. Verificato collegando di proposito il pool come `bankingsim_owner`.

## Revisioni

- **Fase 0** — Aggiunte le tecniche di interleaving forzato, il filtro per la risposta persa, gli arresti reali e i test nel browser attraverso il proxy (DI-32). Vedi il [registro delle questioni](../DESIGN_ISSUES.md).
