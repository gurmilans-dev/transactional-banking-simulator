# ADR-0005 — Lock pessimistico ordinato sui conti

- **Stato:** Accettata
- **Data:** novembre 2026
- **Revisione:** dopo la revisione indipendente della Fase 0 (vedi "Revisioni")

## Contesto

Più transazioni possono movimentare lo stesso conto nello stesso istante. Senza protezione:

- due bonifici leggono lo stesso saldo e lo spendono entrambi (doppia spesa, RC-01);
- un bonifico controlla lo stato "attivo" di un conto che viene bloccato un istante dopo (RC-06);
- due bonifici incrociati A→B e B→A si attendono a vicenda (deadlock, RC-02).

Ogni registrazione deve inoltre ricevere un progressivo e un saldo risultante, che richiedono di leggere lo stato aggiornato del conto.

## Decisione

1. Le transazioni di scrittura usano `READ COMMITTED`.
2. **Prima del lock solo letture scalari.** Le letture preliminari (risoluzione del beneficiario, verifica della proprietà) usano proiezioni su colonne immutabili, mai entità `Account`. Se l'entità entrasse nel persistence context prima del lock, la query con lock restituirebbe l'istanza già presente **senza ricaricarne lo stato**: la riga sarebbe bloccata, ma i controlli userebbero i valori letti prima.
3. Chi modifica un conto ne blocca la riga con `SELECT … FOR UPDATE`, attraverso la query che carica l'entità.
4. Chi blocca più conti lo fa **in un ordine deterministico**, deciso da un solo componente usato da tutti i percorsi di codice, con un'istruzione distinta per ogni conto, nell'ordine stabilito.
5. Tutti i controlli che dipendono da stato mutabile (stato del conto, fondi) avvengono dopo il lock.
6. L'attesa di un lock ha un tempo massimo, coerente con la gerarchia dei tempi della sezione 10.3 dell'[architettura](../SOFTWARE_ARCHITECTURE.md#103-tempi-massimi); al superamento la richiesta fallisce con `503 ACCOUNT_BUSY`, ritentabile con la stessa chiave di idempotenza.
7. Un vincolo `CHECK` sul saldo minimo resta come ultima difesa.
8. Un deadlock rilevato da PostgreSQL viene ritentato una volta e registrato come errore, perché indica un percorso che viola il protocollo.

Per le entità a bassa contesa (budget) si usa il lock ottimistico (`@Version`); per i contatori un `UPDATE` atomico; per le regole su insiemi di righe un lock consultivo.

**Perché `READ COMMITTED` funziona.** In PostgreSQL una `SELECT … FOR UPDATE` che trova la riga bloccata attende; quando il lock si libera, rilegge la versione confermata più recente. Chi ottiene il lock vede il saldo aggiornato dalla transazione precedente.

**Una trappola sull'ordinamento.** `java.util.UUID.compareTo` confronta i bit come `long` con segno, quindi ordina diversamente da PostgreSQL. Non è un problema finché l'ordine viene deciso sempre in Java dallo stesso comparatore. Lo sarebbe se un percorso ordinasse in Java e un altro con `ORDER BY` in SQL.

## Alternative considerate

| Alternativa | Motivo dello scarto |
|---|---|
| Lock ottimistico con retry | Adatto quando i conflitti sono rari. Su un conto molto usato quasi tutte le transazioni concorrenti falliscono e ripartono, sprecando lavoro e rendendo la latenza imprevedibile. |
| `SERIALIZABLE` con retry | Il database rileva da solo i conflitti, anche quelli difficili da prevedere. Ma ogni transazione deve poter essere ripetuta dall'inizio, e il numero di retry sotto contesa è poco prevedibile. Resta l'alternativa da conoscere. |
| Solo `UPDATE` condizionale (`… SET balance = balance - :x WHERE balance - :x >= min`) | Valido per il saldo, ma il progressivo e il saldo risultante della registrazione richiedono comunque di serializzare. |
| Lock applicativi (`synchronized`, `ReentrantLock`) | Valgono solo dentro un processo: con due istanze non proteggono nulla. |
| Lock distribuito (Redis) | Un componente in più, non transazionale con il database. |
| Un solo scrittore per conto (coda per conto) | Elimina la contesa sui lock, ma richiede un'infrastruttura di instradamento e rende asincrono il bonifico. |
| Caricare l'entità prima e poi bloccarla (`refresh` con lock) | Funziona, ma è facile dimenticare il `refresh`; le proiezioni rendono l'errore impossibile per costruzione. |

## Conseguenze

**Positive**

- Correttezza semplice da ragionare: un conto, un lock, una transazione alla volta.
- Nessun retry nel caso normale.
- Assenza di deadlock per costruzione, se il protocollo è rispettato.

**Negative**

- Le operazioni sullo stesso conto sono serializzate: la capacità di un conto molto usato è limitata dalla durata della transazione. Le richieste in attesa occupano connessioni del pool condiviso ([DI-23](../DESIGN_ISSUES.md#di-23--contesa-sul-pool-e-limiti-di-concorrenza)).
- Le transazioni devono restare brevi: nessuna operazione lenta tra il lock e il commit.
- Il protocollo è una disciplina del codice: un nuovo percorso che blocca conti senza passare dal componente di ordinamento, o che carica entità prima del lock, può reintrodurre i problemi.

## Verifica

- Test di concorrenza su PostgreSQL reale con interleaving forzato: RC-01, RC-02, RC-03, RC-06, con riconciliazione finale.
- RC-03 esteso: dopo le letture preliminari il persistence context non contiene alcun `Account`.
- Test del tempo massimo: lock tenuto dal test oltre il limite → `ACCOUNT_BUSY` entro il tempo previsto.
- Metrica dell'attesa dei lock (`bankingsim.ledger.lock.wait`) e scenario k6 su un conto molto usato (M10).
- Revisione: le query con lock sui conti sono definite solo nel repository dei conti e usate solo dal componente di ordinamento.

## Note di implementazione

**M1.**

- **SQL del lock.** Hibernate 7 traduce `@Lock(PESSIMISTIC_WRITE)` su PostgreSQL in `SELECT … FOR NO KEY UPDATE OF a1_0` (osservato nel log SQL). Due `FOR NO KEY UPDATE` sulla stessa riga si escludono, quindi la protezione del saldo è quella voluta; a differenza di `FOR UPDATE`, non blocca i `FOR KEY SHARE` presi dai controlli delle chiavi esterne quando si inseriscono registrazioni che puntano al conto.
- **Ordine.** `AccountLockOrder` è l'unico componente che decide l'ordine (`UUID.compareTo`); `PostingService` blocca i due conti con due istruzioni distinte in quell'ordine.
- **Tempi massimi.** All'inizio di ogni transazione di registrazione `TransactionLimits` esegue `set_config('lock_timeout', '3000ms', true)` e `set_config('statement_timeout', '5000ms', true)`, cioè `SET LOCAL`. Un lock non ottenuto in 3 s produce SQLState `55P03`, tradotto in `ACCOUNT_BUSY`; un'istruzione oltre 5 s produce `57014`, tradotto in `SERVICE_UNAVAILABLE`. Entrambi annullano l'intera transazione. Verificato da `LedgerConcurrencyIT` (attesa misurata tra 2,9 e 5 s, nessuna modifica).
- **Non adottati.** Il suggerimento JPA di timeout del lock (dipende dal dialetto, meno visibile); il timeout di `@Transactional`, che Spring applica alle singole istruzioni JDBC; `transaction_timeout` (PostgreSQL 17+), che alla scadenza termina l'intera sessione, cioè una connessione del pool. Ne segue che la **durata totale** della transazione non è imposta da un'unica impostazione del database, ma limitata da `lock_timeout` per ciascun lock e da `statement_timeout` per ciascuna istruzione: è uno scostamento da [architettura §10.3](../SOFTWARE_ARCHITECTURE.md#103-tempi-massimi), tenuto aperto in [DI-05](../DESIGN_ISSUES.md).
- **Deadlock.** Con il lock ordinato non se ne sono osservati (25 coppie di bonifici incrociati in parallelo, più l'ordine forzato). Se capitasse, `PostingService` ritenta una volta, solo quando la transazione è sua, e registra un errore.
- **Prova che il lock serve.** Sostituendo la query con lock con una lettura semplice, falliscono 3 dei 5 test di `LedgerConcurrencyIT`: le registrazioni concorrenti leggono lo stesso progressivo e collidono sull'unicità `(account_id, account_seq)`.

## Revisioni

- **Fase 0** — Aggiunta la regola delle letture scalari prima del lock (DI-04) e il legame con la gerarchia dei tempi massimi (DI-05). Vedi il [registro delle questioni](../DESIGN_ISSUES.md).
