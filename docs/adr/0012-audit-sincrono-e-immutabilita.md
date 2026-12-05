# ADR-0012 — Audit sincrono e immutabilità garantita dal database

- **Stato:** Accettata
- **Data:** novembre 2026
- **Revisione:** dopo la revisione indipendente della Fase 0 (vedi "Revisioni")

## Contesto

Le azioni di business e di sicurezza devono lasciare una traccia affidabile: chi, che cosa, su quale risorsa, con quale esito, quando. Due proprietà contano:

- **completezza:** un'azione confermata ha sempre la sua voce di audit, e una voce di successo non esiste per un'azione annullata;
- **integrità:** le voci non si possono modificare né cancellare, nemmeno per errore del codice applicativo.

Vanno registrati anche gli esiti negativi: accesso fallito o negato, operazione sensibile respinta, tentativo di leggere dati altrui. Alcuni di questi non hanno una transazione di business confermata; altri invece modificano lo stato (un tentativo fallito incrementa un contatore, un riuso revoca una sessione).

## Decisione

1. **Esiti positivi:** la voce di audit si scrive in modo sincrono **nella stessa transazione** dell'azione, tramite l'API del modulo `audit`, che richiede una transazione attiva (propagazione `MANDATORY`).
2. **Esiti negativi delle operazioni di business** (bonifico respinto, storno rifiutato): si registrano **dopo il rollback**, in una transazione separata, dal livello che invoca il caso d'uso. Non si usa `REQUIRES_NEW` dentro la transazione che sta fallendo, perché sospenderebbe una transazione che tiene lock e connessione e ne aprirebbe un'altra.
3. **Esiti negativi che modificano lo stato** (tentativo di accesso fallito, blocco, revoca per riuso): il caso d'uso restituisce un risultato invece di lanciare un'eccezione, e **conferma nella stessa transazione** la modifica di sicurezza e la sua voce di audit ([ADR-0008](0008-autenticazione-jwt-refresh-rotation.md)).
4. **Accessi negati dalla catena di sicurezza** (`401`, `403`): si registrano dai gestori di Spring Security, in una transazione propria.
5. **Accessi mascherati da `404`:** sulle letture per identificativo di conti e trasferimenti, ogni `404` produce una voce `RESOURCE_NOT_FOUND_OR_DENIED`, con lo stesso lavoro nei due casi, così il tempo di risposta non rivela se la risorsa esiste ([DI-20](../DESIGN_ISSUES.md#di-20--audit-degli-accessi-mascherati-da-404), M5).
6. **Immutabilità:** l'utente database dell'applicazione ha solo `SELECT` e `INSERT` sulla tabella dell'audit.
7. **Indipendenza:** nessuna chiave esterna verso altre tabelle; l'evento conserva identificativi e dettagli necessari.

Non si registrano gli errori di validazione: produrrebbero rumore senza valore investigativo.

## Alternative considerate

| Alternativa | Motivo dello scarto |
|---|---|
| Audit tramite outbox | Atomico anch'esso, ma ritardato, e gli esiti negativi richiederebbero comunque un percorso diverso. L'inserimento di una riga è economico: non c'è motivo di renderlo asincrono. |
| Audit come righe di log | I log servono alla diagnosi tecnica: non sono interrogabili per attore e risorsa, e la loro conservazione non è garantita. |
| Audit tramite trigger del database | Completo e indipendente dal codice, ma il database non conosce l'attore né l'identificativo di richiesta senza passaggi di contesto artificiosi. |
| Envers (storico delle entità di Hibernate) | Registra come cambiano le righe, non quali azioni sono state compiute e perché. |
| Immutabilità solo per disciplina del codice | Un difetto o una query sbagliata potrebbero alterare la traccia. |
| Nessun audit dei `404` | Lascerebbe senza traccia proprio i tentativi di accesso incrociato, che l'API trasforma in `404`. |
| Audit dei `404` solo se la risorsa esiste | Più preciso, ma il lavoro in più sul percorso "esiste" renderebbe il tempo di risposta un indizio. |

## Conseguenze

**Positive**

- Nessuna azione confermata senza traccia, nessuna traccia di successo senza azione.
- Le modifiche di sicurezza non si perdono con il rollback di un'eccezione.
- Integrità difesa dal database, non dalla buona volontà del codice.
- Indagini possibili per attore, risorsa, azione e identificativo di richiesta, compresi i tentativi su dati altrui.

**Negative**

- Ogni azione di business scrive una riga in più nella sua transazione.
- Se l'audit fallisce, fallisce l'azione. È voluto: un'azione senza traccia non è accettabile.
- La tabella cresce quanto i trasferimenti, più i `404` registrati; il volume va misurato (M10) e contenuto dai limiti di frequenza.
- L'immutabilità protegge da difetti dell'applicazione e da credenziali applicative compromesse, non da chi ha accesso amministrativo al database.

## Verifica

- Un'azione confermata ha la sua voce; un'azione annullata non ha una voce di successo ma ha, se sensibile, una voce di fallimento.
- Dopo un accesso fallito, contatore e voce di audit sono visibili da una nuova connessione, nonostante la risposta `401`.
- Accesso fallito e accesso negato compaiono nell'audit.
- Conto altrui e conto inesistente: stessa risposta `404`, stessa voce, nessun dato del titolare.
- Test sui privilegi: `UPDATE` e `DELETE` sull'audit falliscono con l'utente applicativo (INV-16).
- Revisione: ogni comando della sezione operativa che modifica lo stato produce una voce.

## Note di implementazione

**M5 (migrazione `V5`; la decisione non cambia, con uno scostamento dichiarato al punto 4).**

- **API del modulo** (`io.github.gurmilansdev.bankingsim.audit`): `AuditLog.record(evento)` scrive nella transazione di chi chiama, con propagazione `MANDATORY` (senza transazione attiva fallisce); `AuditLog.recordOnItsOwn(evento)` apre una transazione propria e **rifiuta** di essere chiamato dentro una transazione attiva, invece di usare `REQUIRES_NEW`: l'errore d'uso diventa visibile in un test invece di costare una seconda connessione mentre la prima tiene i lock.
- **Che cosa aggiunge il modulo da solo:** istante, identificativo di richiesta (dal contesto di log), indirizzo e *user agent* (troncato a 256 caratteri) dalla richiesta corrente, ruoli dall'autenticazione della richiesta, solo se l'autenticato è l'attore. Fuori da una richiesta (seed, lavori) restano nulli.
- **Voci nella stessa transazione dell'azione:** `TRANSFER_POSTED` (passo 7 della registrazione), `ACCOUNT_OPENED`, `USER_REGISTERED`, `LOGIN_SUCCEEDED`, `LOGOUT`, `PROFILE_UPDATED`, `PASSWORD_CHANGED`; ed esiti negativi che modificano lo stato: `LOGIN_FAILED` (con `lockedNow`), `PASSWORD_CHANGE_FAILED`, `REFRESH_TOKEN_REUSED` (nella transazione che revoca la famiglia).
- **Voci in transazione propria:** `TRANSFER_REJECTED` (dal controller, dopo il rollback, solo per i rifiuti `422`), `LOGIN_REFUSED` per un accesso bloccato, `LOGIN_FAILED` per un'email sconosciuta, `RESOURCE_NOT_FOUND_OR_DENIED` (DI-20), `ACCESS_UNAUTHENTICATED` e `ACCESS_DENIED`.
- **Chi tenta un accesso non è l'utente:** nelle voci `LOGIN_FAILED` e `LOGIN_REFUSED` l'utente è il bersaglio (`target`), l'attore è nullo.
- **Nessun dato personale:** identificativi e fatti (importo, codice dell'errore, campo modificato). L'email di un accesso fallito non viene registrata, nemmeno se sconosciuta; del percorso di una richiesta negata si registra il percorso senza la stringa di query.
- **Punto 4, scostamento dichiarato.** Le richieste negate arrivano all'audit come eventi di Spring Security (`AuthorizationDeniedEvent`, pubblicati da un `AuthorizationEventPublisher` dichiarato in `platform`): così `platform` non dipende da `audit`. Sono coperti la richiesta senza token (`401`) e il ruolo insufficiente (`403`). **Non** è registrato il `401` di un token scaduto o malformato, che viene respinto prima, dal filtro di autenticazione: la SPA ne produce uno ogni dieci minuti per client, per costruzione. Da rivedere se il client passerà al rinnovo anticipato.
- **Verifica** (`AuditIT`, 14 test): `UPDATE`, `DELETE` e `TRUNCATE` rifiutati con `42501`; una voce per bonifico con attore, ruoli e identificativo di richiesta; registrazione annullata senza voce di successo; bonifico rifiutato con voce di fallimento; accessi falliti e blocco visibili da una nuova connessione; riuso del refresh token; conto altrui e conto inesistente con la stessa risposta e la stessa voce; richieste negate. Mutazione: con `REQUIRES_NEW` al posto di `MANDATORY` falliscono due test.
- **Non ancora:** consultazione dell'audit da parte degli operatori (M7); misura del volume (M10).

## Revisioni

- **Fase 0** — Distinti gli esiti negativi che modificano lo stato, ora confermati con il risultato del caso d'uso (DI-13). Sostituita l'esclusione dei `404` con la loro registrazione indistinguibile (DI-20), che risolve la contraddizione con US-14. Vedi il [registro delle questioni](../DESIGN_ISSUES.md).
