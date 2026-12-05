# Transactional Banking Simulator — API Specification

> **Stato:** bozza 1.1 · Rivista dopo la revisione indipendente della Fase 0.
>
> **Documenti collegati:** [Requisiti](PRODUCT_REQUIREMENTS.md) · [Architettura](SOFTWARE_ARCHITECTURE.md) · [Modello di dominio](DOMAIN_MODEL.md) · [Piano di implementazione](IMPLEMENTATION_PLAN.md) · [Questioni di progettazione](DESIGN_ISSUES.md) · [ADR](adr/README.md)

Questo documento fissa le convenzioni e il perimetro dell'API. Il contratto eseguibile è il documento OpenAPI generato dal backend: in caso di differenze sui dettagli dei campi fa fede quello, e questo documento va aggiornato.

## 1. Convenzioni REST

| Aspetto | Convenzione |
|---|---|
| Percorso base | `/api/v1` |
| Formato | JSON, UTF-8. `Content-Type: application/json`; errori in `application/problem+json`. |
| Nomi delle risorse | Sostantivi plurali in minuscolo con trattini: `/accounts`, `/audit-events`. |
| Nomi dei campi | `camelCase`. |
| Identificatori | UUID come stringa. Il numero di conto (`FB…`) è un dato, non l'identificatore della risorsa conto. |
| Enumerazioni | `UPPER_SNAKE_CASE`. |
| Date e ore | ISO 8601 in UTC con millisecondi: `2026-11-14T10:15:30.123Z`. |
| Giorni e mesi | `2026-11-14` e `2026-11`, interpretati nel fuso `Europe/Rome`. |
| Importi | Oggetto `Money` (sezione 10.1). Mai numeri JSON. |
| Campi assenti | Un campo facoltativo senza valore è omesso o `null`; i client trattano i due casi allo stesso modo. |
| Proprietà sconosciute in ingresso | Rifiutate con `400`: intercettano errori di battitura e tentativi di impostare campi non previsti. |

**Metodi.**

| Metodo | Uso | Idempotente per natura |
|---|---|---|
| `GET` | Lettura. Non modifica mai lo stato. | Sì |
| `POST` | Creazione di una risorsa o esecuzione di un comando. | No: serve `Idempotency-Key` dove indicato. |
| `PUT` | Sostituzione completa di una risorsa esistente. | Sì |
| `PATCH` | Modifica parziale. | Dipende; qui sempre sì. |
| `DELETE` | Eliminazione. | Sì |

**Comandi.** I cambi di stato con un significato di business sono sotto-risorse `POST` con un nome esplicito (`/ops/accounts/{id}/freeze`), non modifiche del campo `status`. L'intenzione resta leggibile, ha la propria autorizzazione e la propria voce di audit.

**Risorse derivate dall'utente corrente.** `/accounts`, `/budgets`, `/notifications` restituiscono sempre e solo i dati dell'utente autenticato. Non esiste un parametro per chiedere quelli di un altro; gli operatori usano i percorsi `/ops/…`.

## 2. Autenticazione e autorizzazione

### 2.1 Autenticazione

- Tutti gli endpoint richiedono `Authorization: Bearer <access token>`, tranne registrazione, accesso, rinnovo e uscita.
- L'access token è un JWT firmato RS256 che dura 10 minuti. Il client lo tiene in memoria.
- Il refresh token viaggia solo nel cookie `fb_refresh` (`HttpOnly`, `Secure`, `SameSite=Strict`, `Path=/api/v1/auth`). Il client JavaScript non lo vede mai.
- Token mancante, scaduto o non valido: `401` con header `WWW-Authenticate: Bearer`.

Flusso del client:

1. Alla ricezione di un `401` su una richiesta autenticata chiama `POST /auth/refresh`, una sola volta anche se più richieste falliscono insieme, sostituisce l'access token e ripete la richiesta originale.
2. Se il rinnovo risponde `401 REFRESH_TOKEN_ROTATED`, un'altra scheda ha appena rinnovato la stessa sessione: il client attende brevemente (circa 500 ms) e riprova il rinnovo una sola volta.
3. Con qualunque altro `401` sul rinnovo riporta l'utente alla pagina di accesso.

Il client non interpreta il contenuto dell'access token: lo tratta come una stringa opaca. Il profilo del token (emittente, destinatario, claim, algoritmo) è in [ADR-0008](adr/0008-autenticazione-jwt-refresh-rotation.md). Il coordinamento tra schede, perché ne rinnovi una sola alla volta, è in [DI-18](DESIGN_ISSUES.md#di-18--rinnovo-della-sessione-tra-più-schede) (M5).

### 2.2 Autorizzazione

- Ruoli: `CUSTOMER`, `OPERATOR`, `ADMIN`. La matrice completa è nella sezione 12.
- Ruolo insufficiente: `403 ACCESS_DENIED`.
- Risorsa esistente ma di un altro utente: **`404`**, identico a quello di una risorsa inesistente. L'API non conferma l'esistenza di dati altrui. Questi tentativi vengono comunque tracciati nell'audit, con lo stesso lavoro nei due casi così che nemmeno il tempo di risposta li distingua ([DI-20](DESIGN_ISSUES.md#di-20--audit-degli-accessi-mascherati-da-404), M5).
- Un riferimento a una risorsa altrui nel corpo di una richiesta (ad esempio `sourceAccountId`) produce un errore `422` uguale a quello di un riferimento inesistente.

## 3. Header comuni

| Header | Direzione | Significato |
|---|---|---|
| `Authorization` | Richiesta | `Bearer <access token>`. |
| `Idempotency-Key` | Richiesta | Obbligatorio dove indicato. Da 16 a 64 caratteri tra lettere, cifre, `-` e `_`. Il client genera un UUID casuale per ogni nuova intenzione; la chiave non contiene dati dell'operazione. |
| `X-Request-Id` | Richiesta e risposta | Se il client lo invia ed è valido (da 1 a 64 caratteri tra lettere ASCII, cifre, `.`, `_` e `-`), viene riusato. Altrimenti (assente, vuoto, troppo lungo o con altri caratteri) il server ne genera uno nuovo, senza errore, e il valore ricevuto non compare mai nei log. Sempre presente nella risposta, anche di errore, nei log e nell'audit. È un valore opaco: il client non deve interpretarne il formato (oggi il server genera UUID casuali). |
| `Idempotent-Replayed` | Risposta | `true` quando la risposta è la risposta salvata di una richiesta precedente con la stessa chiave. |
| `Location` | Risposta | URL della risorsa creata (`201`) o da interrogare (`202`). |
| `Retry-After` | Risposta | Secondi da attendere, con `429` e `503`. |
| `Cache-Control` | Risposta | `no-store` su tutte le risposte autenticate. |

## 4. Validazione

La validazione avviene in due momenti.

1. **Al confine** (`400 VALIDATION_FAILED`): struttura del JSON, tipi, campi obbligatori, lunghezze, formati. Tutti gli errori trovati vengono restituiti insieme, uno per campo.
2. **Nel dominio** (`422` con codice specifico): regole che richiedono lo stato del sistema, come fondi sufficienti o conto attivo. Viene restituito il primo errore incontrato.

Regole ricorrenti:

| Campo | Regola |
|---|---|
| `email` | Formato email, al più 254 caratteri. Confrontata senza distinzione tra maiuscole e minuscole. |
| `password` | Da 12 a 128 caratteri. Nessuna regola di composizione. |
| `fullName`, `displayName` | Da 1 a 120 caratteri, senza caratteri di controllo. |
| `description` | Al più 140 caratteri. |
| `amount.amount` | Stringa decimale con punto, senza segno né separatori delle migliaia, con non più decimali di quelli della valuta. Maggiore di zero nelle richieste. |
| `amount.currency` | Codice ISO 4217 abilitato (nella v1 solo `EUR`). |
| `accountNumber` | 16 caratteri, formato `FB` + 14 cifre, cifre di controllo valide. Spazi ignorati. |
| `category` | Uno dei valori della sezione 10.3. |
| `limit` | Intero da 1 a 100. Predefinito 20. |

Nessun importo viene arrotondato: `"10.005"` in euro è un errore, non `10.01`.

## 5. Paginazione e filtri

**Tutti gli elenchi usano la paginazione a cursore.**

Richiesta: `GET /accounts/{id}/movements?limit=50&cursor=eyJzIjoxMDQyfQ`

Risposta:

```json
{
  "items": [ ],
  "nextCursor": "eyJzIjo5OTJ9"
}
```

- `nextCursor` è `null` quando non ci sono altri elementi.
- Il cursore è **opaco**: il client lo rimanda così com'è e non ne interpreta il contenuto. Un cursore malformato o usato con filtri diversi produce `400 INVALID_CURSOR`.
- Gli elenchi non restituiscono il numero totale di elementi. Contare le righe di una tabella grande costa quanto leggerle tutte, e l'interfaccia a scorrimento non ne ha bisogno.
- L'ordinamento è fisso per ogni elenco (dal più recente) e non è configurabile nella v1.

**Perché non l'offset.** Con `OFFSET 100000` il database deve leggere e scartare centomila righe, quindi il costo cresce con la profondità. Inoltre, se arrivano nuovi movimenti tra una pagina e l'altra, le righe slittano e l'utente vede duplicati o salti. Con il cursore la pagina successiva è "gli elementi che vengono dopo questo": un intervallo sull'indice, stabile anche quando arrivano nuovi dati.

**Garanzia sul costo.** Per l'estratto **senza filtri** il costo di una pagina non dipende dalla profondità, perché l'indice `(account_id, account_seq)` serve esattamente quella lettura. Con filtri di periodo o di direzione la garanzia **non vale** finché non è misurata: un filtro raro su un conto con milioni di movimenti può costringere il database a scartare molte righe prima di riempire una pagina. Gli indici per questi casi si decidono in M10 con distribuzioni sbilanciate ([DI-30](DESIGN_ISSUES.md#di-30--prestazioni-dellestratto-filtrato)).

**Filtri.** Sono parametri di query in `camelCase`. Più filtri si combinano in AND. Un filtro sconosciuto produce `400`.

| Elenco | Filtri |
|---|---|
| Movimenti | `from`, `to` (giorni, estremi inclusi), `direction` (`DEBIT`, `CREDIT`). Implementati: i giorni sono quelli del calendario italiano (`Europe/Rome`), nel formato `2026-11-30`; `from` successivo a `to`, un valore non valido o un parametro sconosciuto producono `400 VALIDATION_FAILED`; il cursore è legato ai filtri con cui è stato emesso. |
| Notifiche | `unreadOnly` (`true`, `false`). |
| Audit (ops) | `actorId`, `action`, `targetType`, `targetId`, `from`, `to`. |
| Utenti (ops) | `q` (prefisso di email o nome). |
| Conti (ops) | `ownerId`, `accountNumber`. |
| Consegne outbox (ops) | `status`. |

## 6. Codici HTTP

| Codice | Quando |
|---|---|
| `200 OK` | Lettura o modifica riuscita con corpo. |
| `201 Created` | Risorsa creata. Include `Location`. |
| `202 Accepted` | Lavoro avviato in modo asincrono (riconciliazione, ricostruzione). `Location` indica dove seguirlo. |
| `204 No Content` | Operazione riuscita senza corpo. |
| `400 Bad Request` | Richiesta malformata o non valida al confine; chiave di idempotenza mancante; cursore non valido. |
| `401 Unauthorized` | Autenticazione mancante o non valida; credenziali errate. |
| `403 Forbidden` | Autenticato ma senza il ruolo richiesto. |
| `404 Not Found` | Risorsa del percorso inesistente o non accessibile a chi la chiede. |
| `405 Method Not Allowed` | Metodo non supportato dalla risorsa. Include `Allow`. |
| `409 Conflict` | Conflitto con lo stato corrente: duplicato, modifica concorrente, richiesta identica ancora in corso. |
| `413 Content Too Large` | Corpo della richiesta oltre il limite di 64 KB. |
| `422 Unprocessable Content` | Richiesta ben formata ma respinta da una regola di business. |
| `429 Too Many Requests` | Limite di frequenza superato o accesso temporaneamente bloccato. |
| `500 Internal Server Error` | Errore imprevisto. Nessun dettaglio interno nella risposta. |
| `503 Service Unavailable` | Risorsa momentaneamente occupata (lock, pool di connessioni). Ritentabile dopo `Retry-After`. |

Distinzione tra `409` e `422`: `409` quando la richiesta sarebbe valida ma si scontra con qualcosa che esiste già o sta accadendo; `422` quando una regola di business la respinge.

## 7. Formato degli errori

Ogni errore usa il formato *Problem Details* (RFC 9457).

```json
{
  "type": "urn:bankingsim:problem:insufficient-funds",
  "title": "Insufficient funds",
  "status": 422,
  "detail": "The source account balance does not cover the requested amount.",
  "instance": "/api/v1/transfers",
  "code": "INSUFFICIENT_FUNDS",
  "requestId": "0191f3a2-7c1e-7a44-9b5d-2f6f0c1e8a11",
  "timestamp": "2026-11-14T10:15:30.123Z"
}
```

| Campo | Significato |
|---|---|
| `type` | URI stabile del tipo di problema. |
| `title` | Descrizione breve del tipo, uguale per tutte le occorrenze. |
| `status` | Codice HTTP. |
| `detail` | Spiegazione di questa occorrenza. Non contiene mai dati riservati né dettagli interni. |
| `instance` | Percorso della richiesta. |
| `code` | **Codice applicativo stabile.** È l'unico campo su cui il client basa la logica. |
| `requestId` | Lo stesso di `X-Request-Id`: permette di ritrovare la richiesta nei log. |
| `timestamp` | Momento dell'errore. |
| `errors` | Solo per `VALIDATION_FAILED`: elenco di errori per campo. |

`title` e `detail` sono testo diagnostico in inglese, per chi sviluppa. I messaggi mostrati all'utente li produce il frontend, in italiano, a partire da `code`.

Errore di validazione:

```json
{
  "type": "urn:bankingsim:problem:validation-failed",
  "title": "Request validation failed",
  "status": 400,
  "instance": "/api/v1/transfers",
  "code": "VALIDATION_FAILED",
  "requestId": "0191f3a2-7c1e-7a44-9b5d-2f6f0c1e8a12",
  "timestamp": "2026-11-14T10:15:31.004Z",
  "errors": [
    { "field": "amount.amount", "code": "INVALID_SCALE", "message": "EUR allows at most 2 decimal places." },
    { "field": "description", "code": "TOO_LONG", "message": "Must be at most 140 characters." }
  ]
}
```

### 7.1 Catalogo dei codici

| Codice | HTTP | Significato |
|---|---|---|
| `VALIDATION_FAILED` | 400 | Uno o più campi non validi. |
| `MALFORMED_REQUEST` | 400 | JSON non interpretabile o tipo di contenuto errato. |
| `INVALID_CURSOR` | 400 | Cursore non valido o incoerente con i filtri. |
| `IDEMPOTENCY_KEY_MISSING` | 400 | Header obbligatorio assente o malformato. |
| `UNAUTHENTICATED` | 401 | Access token mancante, scaduto o non valido. |
| `INVALID_CREDENTIALS` | 401 | Email o password errate (senza dire quale). |
| `REFRESH_TOKEN_INVALID` | 401 | Refresh token mancante, scaduto, revocato, superato o già usato. |
| `REFRESH_TOKEN_ROTATED` | 401 | Il refresh token è stato appena ruotato da un'altra richiesta della stessa sessione: riprovare una volta. |
| `ACCESS_TOKEN_OUTDATED` | 401 | Access token emesso prima di un cambio di password, ruoli o stato, presentato a un'operazione sensibile ([DI-19](DESIGN_ISSUES.md#di-19--verifica-corrente-delle-autorizzazioni)): accedere di nuovo. |
| `ACCESS_DENIED` | 403 | Ruolo insufficiente. |
| `ORIGIN_NOT_ALLOWED` | 403 | Header `Origin` assente, `null` o non ammesso su rinnovo o uscita. |
| `RESOURCE_NOT_FOUND` | 404 | Risorsa inesistente o non accessibile. |
| `IDEMPOTENCY_KEY_NOT_FOUND` | 404 | Nessuna esecuzione riuscita né in corso per quella chiave. |
| `METHOD_NOT_ALLOWED` | 405 | Metodo HTTP non supportato dalla risorsa; l'header `Allow` elenca quelli ammessi. |
| `EMAIL_ALREADY_REGISTERED` | 409 | Email già in uso. |
| `BUDGET_ALREADY_EXISTS` | 409 | Esiste già un budget per quella categoria. |
| `CONCURRENT_MODIFICATION` | 409 | La risorsa è cambiata dopo la lettura del client. |
| `IDEMPOTENCY_IN_PROGRESS` | 409 | Una richiesta con la stessa chiave è ancora in corso. |
| `TRANSFER_ALREADY_REVERSED` | 409 | Il trasferimento è già stato stornato. |
| `PAYLOAD_TOO_LARGE` | 413 | Corpo della richiesta oltre il limite di 64 KB ([§13](#13-limiti-di-frequenza)). |
| `IDEMPOTENCY_KEY_REUSED` | 422 | Chiave già usata con un contenuto diverso. |
| `SOURCE_ACCOUNT_NOT_FOUND` | 422 | Conto ordinante inesistente o non dell'utente. |
| `DESTINATION_ACCOUNT_NOT_FOUND` | 422 | Nessun conto con quel numero. |
| `DESTINATION_ACCOUNT_UNAVAILABLE` | 422 | Il conto beneficiario non può ricevere. |
| `ACCOUNT_NOT_ACTIVE` | 422 | Il conto ordinante è bloccato o chiuso. |
| `SAME_ACCOUNT_TRANSFER` | 422 | Ordinante e beneficiario coincidono. |
| `CURRENCY_MISMATCH` | 422 | Valute diverse tra conti o tra conto e importo. |
| `UNSUPPORTED_CURRENCY` | 422 | Valuta non abilitata. |
| `INSUFFICIENT_FUNDS` | 422 | Il saldo non copre l'importo. |
| `AMOUNT_LIMIT_EXCEEDED` | 422 | Importo oltre il massimo per operazione. |
| `ACCOUNT_LIMIT_REACHED` | 422 | L'utente ha già 5 conti. |
| `TRANSFER_NOT_REVERSIBLE` | 422 | Il trasferimento è esso stesso uno storno. |
| `CURRENT_PASSWORD_INCORRECT` | 422 | Password attuale errata nel cambio password. |
| `RATE_LIMITED` | 429 | Troppe richieste. |
| `LOGIN_TEMPORARILY_LOCKED` | 429 | Troppi tentativi falliti: accesso sospeso. |
| `INTERNAL_ERROR` | 500 | Errore imprevisto. |
| `ACCOUNT_BUSY` | 503 | Conto occupato da altre operazioni. Ritentabile. |
| `SERVICE_UNAVAILABLE` | 503 | Servizio momentaneamente non disponibile. |

Aggiungere un codice non è una modifica incompatibile: i client devono trattare un codice sconosciuto come errore generico della sua classe HTTP.

## 8. Idempotenza ed esiti incerti

### 8.1 Operazioni con chiave obbligatoria

`Idempotency-Key` è **obbligatorio** su:

- `POST /transfers`
- `POST /accounts`
- `POST /ops/deposits`, `POST /ops/withdrawals`
- `POST /ops/transfers/{id}/reversal`

Gli altri metodi che modificano lo stato sono idempotenti per costruzione: `PUT` e `DELETE` per definizione; i comandi `freeze`, `unfreeze`, `read` portano la risorsa in uno stato e ripeterli non cambia nulla.

### 8.2 Semantica

Regole normative. Il funzionamento interno è descritto nel [modello di dominio](DOMAIN_MODEL.md#10-richieste-duplicate-retry-ed-esiti-incerti).

1. **Ambito.** Le chiavi sono distinte per utente.
2. **Finestra.** Il server onora una chiave per **almeno 24 ore** dalla prima esecuzione riuscita. Dopo, la pulizia può rimuoverla in qualunque momento; finché non è rimossa resta onorata.
3. **Replay.** Si riproducono solo le esecuzioni riuscite (`2xx`). Il replay ha lo stesso codice, gli stessi header salvati (oggi `Location`) e **lo stesso corpo, byte per byte**, più `Idempotent-Replayed: true`. `X-Request-Id` e `Date` sono quelli della nuova richiesta. Il corpo descrive la risorsa **al momento della prima esecuzione**, non il suo stato attuale.
4. **Errori.** Un errore (`4xx` o `5xx`) non consuma la chiave: riprovare con la stessa chiave esegue di nuovo l'operazione.
5. **Corrispondenza.** La richiesta deve essere la stessa nella forma canonica (vedi modello di dominio); spazi e ordine dei campi JSON non contano.

| Situazione | Risposta |
|---|---|
| Prima richiesta con la chiave. | Esecuzione; per esempio `201`. |
| Stessa chiave e stesso contenuto, già eseguita con successo. | Risposta salvata, identica, con `Idempotent-Replayed: true`. |
| Stessa chiave, contenuto o operazione diversi. | `422 IDEMPOTENCY_KEY_REUSED`. |
| Stessa chiave, richiesta precedente ancora in corso. | Attesa; oltre il limite `409 IDEMPOTENCY_IN_PROGRESS` con `Retry-After`. |
| Stessa chiave, richiesta precedente fallita. | Nuova esecuzione. |
| Chiave già rimossa dalla pulizia (oltre le 24 ore). | Nuova esecuzione. |

### 8.3 Verifica dell'esito: `GET /idempotency-keys/{key}`

Permette di sapere che cosa è successo a un'operazione senza ripeterla. L'utente vede solo le proprie chiavi; un operatore vede quelle delle operazioni che ha disposto lui.

Esecuzione riuscita:

```json
{
  "idempotencyKey": "6f1c2b8e-4d3a-4c55-9e0b-1a2b3c4d5e6f",
  "status": "COMPLETED",
  "operation": "transfers.create",
  "completedAt": "2026-11-14T10:15:30.123Z",
  "response": {
    "status": 201,
    "location": "/api/v1/transfers/0191f3a3-1b2c-7d4e-8f90-a1b2c3d4e5f6",
    "body": { "id": "0191f3a3-1b2c-7d4e-8f90-a1b2c3d4e5f6", "type": "TRANSFER" }
  }
}
```

`response.body` è la risposta salvata (qui abbreviata). Esecuzione in corso, con `Retry-After: 1`:

```json
{ "idempotencyKey": "6f1c2b8e-4d3a-4c55-9e0b-1a2b3c4d5e6f", "status": "IN_PROGRESS" }
```

Nessuna esecuzione riuscita né in corso: `404` con codice `IDEMPOTENCY_KEY_NOT_FOUND`. **Questo esito descrive il momento della verifica**: una richiesta ancora in viaggio verso il server potrebbe essere eseguita poco dopo. Per questo il client lo considera conclusivo solo dopo la finestra di assestamento (sezione 8.4).

### 8.4 Obblighi del client

1. **Chiave.** Genera una chiave nuova quando l'utente conferma un'operazione; la riusa per ogni tentativo di quella stessa operazione; se l'utente cambia anche solo un campo, è una nuova operazione con una nuova chiave.
2. **Record minimo.** Prima dell'invio salva in `localStorage`, sotto una voce dedicata all'utente, solo `{ key, operation, createdAt }`: nessun importo, conto, beneficiario o causale. I dettagli, se l'operazione è avvenuta, si recuperano dal backend con la verifica.
3. **Rimozione.** Rimuove il record solo a esito definitivo: `2xx`, oppure un `4xx` diverso da `401`, `409` e `429`.
4. **Tentativi nella stessa pagina.** Finché la pagina è aperta e la richiesta è in memoria, ritenta con la stessa chiave (al più 3 volte) su errori di rete, timeout, `503` e `409 IDEMPOTENCY_IN_PROGRESS`.
5. **Esito da verificare.** Dopo i tentativi, oppure quando trova un record al caricamento della pagina, mostra l'operazione come **"Esito da verificare"**, mai come "fallita", e la verifica:

| Esito della verifica | Condizione | Stato mostrato | Che cosa è ammesso |
|---|---|---|---|
| `200 COMPLETED` | — | "Eseguito", con i dettagli della risposta salvata. | Il record viene rimosso. |
| `200 IN_PROGRESS` | — | "In elaborazione". | Nuova verifica automatica dopo `Retry-After`. Nessuna nuova operazione. |
| `404 IDEMPOTENCY_KEY_NOT_FOUND` | Meno di 60 secondi da `createdAt`. | "Verifica in corso". | Nuova verifica automatica. Nessuna nuova operazione. |
| `404 IDEMPOTENCY_KEY_NOT_FOUND` | Almeno 60 secondi da `createdAt`. | "Non eseguito". | Il record viene rimosso. L'utente può disporre di nuovo l'operazione: è una nuova intenzione, con una nuova chiave. |
| Errore di rete, `5xx`, `429`, `401` non risolto dal rinnovo. | — | "Verifica non disponibile". | Nuova verifica più tardi. Nessuna nuova operazione. |
| Record più vecchio di 23 ore. | — | "Non più verificabile: controlla l'estratto conto". | Il record viene rimosso dopo la presa visione. |

6. **Nessuna esecuzione implicita.** Un esito incerto non diventa mai una nuova operazione in modo automatico. Finché esiste un record non risolto, il modulo di bonifico mostra un avviso e chiede una conferma esplicita prima di inviare un nuovo bonifico.

**Perché la finestra di 60 secondi.** Il server conclude ogni richiesta interattiva entro circa 7 secondi dal suo arrivo e, da M5, nginx inoltra una richiesta solo quando il suo corpo è arrivato per intero. Sessanta secondi dopo l'invio, una richiesta che non risulta né completata né in corso non verrà più eseguita. Se la gerarchia dei tempi dell'[architettura](SOFTWARE_ARCHITECTURE.md#103-tempi-massimi) cambia, questa finestra va ricontrollata.

**Perché il browser non conserva i dati dell'operazione.** La chiave è casuale e non rivela nulla. Il prezzo è che dopo un ricaricamento il client non può reinviare la stessa richiesta con la stessa chiave: se l'operazione non è avvenuta, l'utente la ripete. Ripeterla è sicuro, perché "Non eseguito" compare solo quando l'originale non può più essere eseguito.

## 9. Versionamento

- La versione maggiore sta nel percorso: `/api/v1`.
- Dentro una versione maggiore sono ammesse solo modifiche compatibili.

| Compatibile (resta `v1`) | Incompatibile (richiede `v2`) |
|---|---|
| Nuovo endpoint. | Rimozione o rinomina di un endpoint o di un campo. |
| Nuovo campo facoltativo in una richiesta. | Nuovo campo obbligatorio in una richiesta. |
| Nuovo campo in una risposta. | Cambio di tipo o di significato di un campo. |
| Nuovo valore di un'enumerazione in una risposta. | Cambio di un codice HTTP o di un codice di errore esistente. |
| Nuovo codice di errore. | Regola di validazione più restrittiva. |

**Obblighi per i client.** Ignorare i campi sconosciuti nelle risposte; gestire valori sconosciuti di enumerazioni e codici di errore senza interrompersi.

**Introduzione di una `v2`.** Le due versioni convivono; gli endpoint `v1` rispondono con gli header `Deprecation` e `Sunset` fino alla rimozione.

Spring Framework 7 offre un supporto nativo al versionamento delle API. Se convenga usarlo o basti il prefisso nel percorso si valuta nella milestone M0; il contratto verso i client non cambia.

## 10. Tipi comuni

### 10.1 `Money`

```json
{ "amount": "125.50", "currency": "EUR" }
```

Nelle richieste `amount` è sempre positivo. Nelle risposte di analytics può essere negativo (ad esempio un saldo netto).

### 10.2 `PartyRef`

Una delle due parti di un trasferimento.

```json
{ "accountNumber": "FB42000000123456", "displayName": "Mario R.", "ownedByCaller": false }
```

Il nome di un intestatario diverso da chi chiama è mascherato: nome e iniziale del cognome. I conti di sistema mostrano il nome per intero.

Regole (DI-33, implementate e verificate da `HolderNamesIT` e `HolderNameMaskingTest`):

- `displayName` è il nome dell'**intestatario**, mai il nome del conto; un conto di sistema non ha intestatario e mostra il proprio nome (per esempio `World`).
- **Per intero** solo se il conto è di chi chiama; chi chiama è l'utente del token, mai un parametro, un header o un campo del corpo.
- **Mascheramento** su `full_name`, l'unico campo disponibile: spazi iniziali e finali rimossi, spazi multipli ridotti a uno, prima parola, poi iniziale dell'ultima parola e punto. `Mario Rossi` → `Mario R.`; `Maria Grazia De Luca` → `Maria L.`; `Anna Maria Bianchi` → `Anna B.`.
- Un campo unico non dice quali parole siano il cognome: la regola è una convenzione e non distingue nome e cognome con certezza. Campi strutturati in `identity` sono una possibile evoluzione.
- **Casi incompleti**, senza mai rivelare il nome intero di un altro: una sola parola → solo l'iniziale (`Cher` → `C.`); nessun carattere visibile, valore nullo o intestatario sconosciuto → `***`.
- **Unicode:** normalizzazione NFC; l'iniziale è il primo carattere come lo vede chi legge (lettera accentata, coppia surrogata, emoji); anche lo spazio non separabile separa le parole. Dai nomi mascherati si tolgono i caratteri di formato invisibili, comprese le forzature della direzione del testo, che potrebbero far sembrare un nome un altro nella verifica del beneficiario.
- Un **replay** restituisce i nomi del momento della prima esecuzione (§8.2); una `GET` successiva mostra i nomi attuali, con le stesse regole.

### 10.3 Enumerazioni

| Nome | Valori |
|---|---|
| `Role` | `CUSTOMER`, `OPERATOR`, `ADMIN` |
| `AccountProduct` | `CHECKING`, `SAVINGS` |
| `AccountStatus` | `ACTIVE`, `FROZEN`, `CLOSED` |
| `TransferType` | `TRANSFER`, `DEPOSIT`, `WITHDRAWAL`, `REVERSAL` |
| `Direction` | `DEBIT`, `CREDIT` |
| `Category` | `SALARY`, `HOUSING`, `UTILITIES`, `GROCERIES`, `DINING`, `TRANSPORT`, `HEALTH`, `LEISURE`, `SHOPPING`, `TRANSFER`, `OTHER` |
| `BudgetStatus` | `OK`, `WARNING` (dall'80%), `EXCEEDED` (dal 100%) |
| `DeliveryStatus` | `PENDING`, `DONE`, `DEAD` |
| `ReconciliationStatus` | `RUNNING`, `PASSED`, `FAILED` |

## 11. Endpoint

### 11.1 Autenticazione

| Metodo e percorso | Descrizione | Successo | Errori principali |
|---|---|---|---|
| `POST /auth/register` | Registra un nuovo utente con ruolo `CUSTOMER`. | `201` `UserResponse` | `400`, `409 EMAIL_ALREADY_REGISTERED`, `429` |
| `POST /auth/login` | Verifica le credenziali, emette i token. | `200` `TokenResponse` + cookie | `401 INVALID_CREDENTIALS`, `429 LOGIN_TEMPORARILY_LOCKED`, `503 SERVICE_UNAVAILABLE` |
| `POST /auth/refresh` | Ruota il refresh token ed emette un nuovo access token. | `200` `TokenResponse` + cookie | `401 REFRESH_TOKEN_INVALID`, `401 REFRESH_TOKEN_ROTATED`, `403 ORIGIN_NOT_ALLOWED` |
| `POST /auth/logout` | Revoca la sessione e cancella il cookie. | `204` | `403 ORIGIN_NOT_ALLOWED` |

`RegisterRequest`

```json
{ "email": "mario.rossi@example.com", "password": "una-frase-lunga-e-segreta", "fullName": "Mario Rossi" }
```

`LoginRequest`

```json
{ "email": "mario.rossi@example.com", "password": "una-frase-lunga-e-segreta" }
```

`TokenResponse`

```json
{
  "accessToken": "eyJhbGciOiJSUzI1NiIs…",
  "tokenType": "Bearer",
  "expiresIn": 600,
  "user": {
    "id": "0191f3a2-7c1e-7a44-9b5d-2f6f0c1e8a01",
    "email": "mario.rossi@example.com",
    "fullName": "Mario Rossi",
    "roles": ["CUSTOMER"],
    "createdAt": "2026-11-14T09:00:00.000Z"
  }
}
```

Note:

- `login` risponde allo stesso modo per email inesistente e password errata, ed esegue comunque un calcolo di hash, così il tempo di risposta non rivela se l'email esiste.
- `refresh` e `logout` non hanno corpo: leggono il cookie. Entrambi richiedono un header `Origin` uguale all'origine dell'applicazione; `Origin` assente, `null` o diverso produce `403 ORIGIN_NOT_ALLOWED`.
- `logout` risponde `204` anche se il cookie manca o non è valido.
- Le risposte di `login` e `refresh` hanno `Cache-Control: no-store`, come tutte quelle che contengono token.
- Una risposta `401 REFRESH_TOKEN_ROTATED` non contiene `Set-Cookie`: il cookie appena ruotato dalla richiesta vincente non viene toccato.
- Un refresh token già consumato riceve `401 REFRESH_TOKEN_ROTATED` entro 10 secondi dal consumo; oltre, la sessione intera viene revocata e la risposta è `401 REFRESH_TOKEN_INVALID`, indistinguibile da un token non valido.
- Dopo 5 accessi falliti consecutivi `login` risponde `429 LOGIN_TEMPORARILY_LOCKED` per 15 minuti, anche con la password giusta, e non verifica la password. `Retry-After` indica i secondi che mancano alla fine del blocco, arrotondati per eccesso. Il blocco non revoca le sessioni già aperte. Un'email sconosciuta non viene mai bloccata: il `429` rivela quindi che l'account esiste ([DI-34](DESIGN_ISSUES.md#di-34--blocco-deliberato-ed-enumerazione-tramite-il-blocco)).
- Se il limite di calcoli di hash simultanei è raggiunto, `login` e `register` rispondono subito `503 SERVICE_UNAVAILABLE` con `Retry-After`, invece di accodare il lavoro.
- La registrazione rivela se un'email è già registrata. È un compromesso accettato a favore dell'usabilità; la limitazione di frequenza ne riduce l'abuso.

### 11.2 Profilo

| Metodo e percorso | Descrizione | Successo | Errori principali |
|---|---|---|---|
| `GET /me` | Profilo dell'utente corrente. | `200` `UserResponse` | — |
| `PATCH /me` | Modifica il nome. | `200` `UserResponse` | `400`, `401 ACCESS_TOKEN_OUTDATED` |
| `POST /me/password` | Cambia la password e revoca tutte le sessioni. | `204` | `400`, `401 ACCESS_TOKEN_OUTDATED`, `422 CURRENT_PASSWORD_INCORRECT`, `429 LOGIN_TEMPORARILY_LOCKED`, `503` |

`UpdateProfileRequest`

```json
{ "fullName": "Mario Rossi" }
```

`ChangePasswordRequest`

```json
{ "currentPassword": "una-frase-lunga-e-segreta", "newPassword": "un-altra-frase-ancora-piu-lunga" }
```

Note sull'implementazione (`ProfileIT`):

- L'utente è sempre quello dell'access token: nessun endpoint del profilo accetta un identificativo. Email, ruoli e identificativo non sono modificabili da qui: un campo in più nel corpo produce `400`.
- `fullName`: stesse regole della registrazione (non vuoto, al massimo 120 caratteri, nessun carattere di controllo); gli spazi multipli diventano uno.
- `newPassword`: almeno 12 caratteri, diversa da quella attuale.
- Il cambio password incrementa la versione di sicurezza dell'utente nella stessa istruzione che sostituisce l'hash: **tutte** le sessioni, su ogni dispositivo, smettono di rinnovarsi, compresa quella che ha fatto la richiesta. Il client torna alla pagina di accesso.
- Una password attuale errata conta come un accesso fallito: dopo 5 errori consecutivi sia il cambio password sia l'accesso rispondono `429` per 15 minuti. Senza questo limite una sessione rubata potrebbe provare password senza fine.
- Due cambi simultanei: l'aggiornamento è condizionato all'hash appena verificato, quindi ne riesce uno solo; l'altro riceve `422`.

### 11.3 Conti

| Metodo e percorso | Descrizione | Successo | Errori principali |
|---|---|---|---|
| `GET /accounts` | Conti dell'utente (al più 5, senza paginazione). | `200` `{ "items": [AccountResponse] }` | — |
| `POST /accounts` | Apre un conto. Richiede `Idempotency-Key`. | `201` `AccountResponse` | `400`, `422 ACCOUNT_LIMIT_REACHED`, `422 UNSUPPORTED_CURRENCY` |
| `GET /accounts/{accountId}` | Dettaglio di un conto dell'utente. | `200` `AccountResponse` | `404` |
| `GET /accounts/{accountId}/movements` | Estratto, dal più recente. | `200` pagina di `MovementResponse` | `400`, `404` |

`OpenAccountRequest`

```json
{ "product": "CHECKING", "displayName": "Conto principale", "currency": "EUR" }
```

`displayName` e `currency` sono facoltativi (predefiniti: nome del prodotto, `EUR`).

`AccountResponse`

```json
{
  "id": "0191f3a2-8a10-7c3e-b1a2-5d6e7f809102",
  "accountNumber": "FB42000000123456",
  "displayName": "Conto principale",
  "product": "CHECKING",
  "currency": "EUR",
  "balance": { "amount": "70.00", "currency": "EUR" },
  "status": "ACTIVE",
  "openedAt": "2026-11-14T09:05:00.000Z"
}
```

In un replay di `POST /accounts` il corpo è quello della prima risposta: `balance` e `status` sono quelli al momento dell'apertura. Lo stato corrente si legge con `GET /accounts/{accountId}`.

`MovementResponse`

```json
{
  "sequence": 8,
  "transferId": "0191f3a3-1b2c-7d4e-8f90-a1b2c3d4e5f6",
  "type": "TRANSFER",
  "direction": "DEBIT",
  "amount": { "amount": "30.00", "currency": "EUR" },
  "balanceAfter": { "amount": "70.00", "currency": "EUR" },
  "counterparty": { "accountNumber": "FB17000000654321", "displayName": "Luca B.", "ownedByCaller": false },
  "description": "Cena di sabato",
  "category": "DINING",
  "postedAt": "2026-11-14T10:15:30.123Z"
}
```

`sequence` è il progressivo del movimento nel conto: cresce di uno a ogni movimento e identifica il movimento all'interno del conto.

### 11.4 Verifica del beneficiario

| Metodo e percorso | Descrizione | Successo | Errori principali |
|---|---|---|---|
| `GET /payees/{accountNumber}` | Dati minimi del conto con quel numero. | `200` `PayeeResponse` | `400` (cifre di controllo errate), `404`, `429` |

`PayeeResponse`

```json
{ "accountNumber": "FB17000000654321", "holderName": "Luca B.", "currency": "EUR", "canReceive": true }
```

L'endpoint è soggetto a limitazione di frequenza, perché permetterebbe altrimenti di elencare i numeri di conto esistenti. Per un conto di sistema che non riceve bonifici dai clienti (`WORLD`) risponde con `canReceive: false`.

`holderName` segue le regole di §10.2: mascherato, salvo per un conto di chi chiama; per un conto di sistema, il suo nome. Finché la limitazione di frequenza su nginx non c'è (M5), provare numeri di conto validi in sequenza restituisce i nomi mascherati degli intestatari ([DI-33](DESIGN_ISSUES.md#di-33--nome-dellintestatario-nelle-risposte-del-ledger)).

### 11.5 Trasferimenti

| Metodo e percorso | Descrizione | Successo | Errori principali |
|---|---|---|---|
| `POST /transfers` | Dispone un bonifico da un conto dell'utente. Richiede `Idempotency-Key`. | `201` `TransferResponse` + `Location` | Vedi sotto. |
| `GET /transfers/{transferId}` | Dettaglio. Visibile se l'utente è intestatario dell'ordinante o del beneficiario. | `200` `TransferResponse` | `404` |

`CreateTransferRequest`

```json
{
  "sourceAccountId": "0191f3a2-8a10-7c3e-b1a2-5d6e7f809102",
  "destinationAccountNumber": "FB17000000654321",
  "amount": { "amount": "30.00", "currency": "EUR" },
  "description": "Cena di sabato",
  "category": "DINING"
}
```

`description` e `category` sono facoltativi.

`TransferResponse`

```json
{
  "id": "0191f3a3-1b2c-7d4e-8f90-a1b2c3d4e5f6",
  "type": "TRANSFER",
  "source": { "accountNumber": "FB42000000123456", "displayName": "Mario Rossi", "ownedByCaller": true },
  "destination": { "accountNumber": "FB17000000654321", "displayName": "Luca B.", "ownedByCaller": false },
  "amount": { "amount": "30.00", "currency": "EUR" },
  "description": "Cena di sabato",
  "category": "DINING",
  "postedAt": "2026-11-14T10:15:30.123Z",
  "reversesTransferId": null
}
```

La risposta non contiene saldi: la vedono entrambe le parti, e il saldo di una non riguarda l'altra. Dopo un bonifico il client rilegge il conto.

Errori di `POST /transfers`:

| HTTP | Codici |
|---|---|
| 400 | `VALIDATION_FAILED`, `MALFORMED_REQUEST`, `IDEMPOTENCY_KEY_MISSING` |
| 409 | `IDEMPOTENCY_IN_PROGRESS` |
| 422 | `IDEMPOTENCY_KEY_REUSED`, `SOURCE_ACCOUNT_NOT_FOUND`, `DESTINATION_ACCOUNT_NOT_FOUND`, `DESTINATION_ACCOUNT_UNAVAILABLE`, `ACCOUNT_NOT_ACTIVE`, `SAME_ACCOUNT_TRANSFER`, `CURRENCY_MISMATCH`, `UNSUPPORTED_CURRENCY`, `INSUFFICIENT_FUNDS`, `AMOUNT_LIMIT_EXCEEDED` |
| 429 | `RATE_LIMITED` |
| 503 | `ACCOUNT_BUSY`, `SERVICE_UNAVAILABLE` |

Il bonifico è **sincrono**: un `201` significa che il denaro è già stato spostato. Notifiche e analytics si aggiornano pochi secondi dopo.

`DESTINATION_ACCOUNT_UNAVAILABLE` copre sia un conto beneficiario bloccato o chiuso sia un conto di sistema che non riceve bonifici dai clienti.

In un replay il corpo è quello della prima risposta, compresi i nomi delle parti in quel momento. Se la risposta si perde, il client segue la sezione 8.4.

### 11.6 Verifica delle operazioni

| Metodo e percorso | Descrizione | Successo | Errori principali |
|---|---|---|---|
| `GET /idempotency-keys/{key}` | Esito di un'operazione disposta dall'utente con quella chiave. | `200` con stato `COMPLETED` o `IN_PROGRESS` | `404 IDEMPOTENCY_KEY_NOT_FOUND`, `429` |

Formato delle risposte e comportamento obbligatorio del client nella sezione 8.

### 11.7 Analytics e budget

I dati di analytics sono aggiornati in modo asincrono: un movimento appena registrato può comparire con qualche secondo di ritardo.

| Metodo e percorso | Descrizione | Successo | Errori principali |
|---|---|---|---|
| `GET /analytics/spending?month=2026-11` | Uscite del mese per categoria. `accountId` facoltativo. | `200` `SpendingReportResponse` | `400`, `404` |
| `GET /analytics/cashflow?months=6` | Entrate, uscite e netto per mese (da 1 a 24 mesi). | `200` `CashflowResponse` | `400` |
| `GET /budgets?month=2026-11` | Budget dell'utente con l'avanzamento nel mese. | `200` `{ "items": [BudgetResponse] }` | `400` |
| `POST /budgets` | Crea un budget. | `201` `BudgetResponse` | `400`, `409 BUDGET_ALREADY_EXISTS` |
| `PUT /budgets/{budgetId}` | Modifica il limite. | `200` `BudgetResponse` | `400`, `404`, `409 CONCURRENT_MODIFICATION` |
| `DELETE /budgets/{budgetId}` | Elimina il budget. | `204` | `404` |

`SpendingReportResponse`

```json
{
  "month": "2026-11",
  "currency": "EUR",
  "total": { "amount": "1240.00", "currency": "EUR" },
  "categories": [
    { "category": "HOUSING", "amount": { "amount": "700.00", "currency": "EUR" }, "share": "0.5645", "movementCount": 1 },
    { "category": "GROCERIES", "amount": { "amount": "340.00", "currency": "EUR" }, "share": "0.2742", "movementCount": 9 }
  ]
}
```

`share` è una frazione tra 0 e 1, come stringa con 4 decimali. I giroconti tra conti dello stesso utente sono esclusi.

Note (implementate per `spending` e `cashflow`; budget **non** implementati):

- `month` assente = mese corrente; il mese è quello del calendario italiano (`Europe/Rome`): un movimento delle 23:30 UTC del 31 ottobre è di novembre.
- I movimenti senza categoria sono raggruppati in `OTHER`. Le categorie sono ordinate per importo decrescente.
- Gli importi sono netti: uno storno riduce la spesa della categoria del movimento stornato, nel mese dello storno ([DI-28](DESIGN_ISSUES.md#di-28--storni-nelle-analisi)); una categoria può quindi avere un totale negativo.
- `cashflow` restituisce tutti i mesi della finestra, anche quelli senza movimenti (valori `0.00`), dal più vecchio al corrente.
- `accountId` di un altro utente: `404`, come un conto inesistente. Un parametro sconosciuto: `400`.
- Valuta: solo `EUR`, l'unica abilitata.

`CashflowResponse`

```json
{
  "currency": "EUR",
  "months": [
    {
      "month": "2026-10",
      "inflow": { "amount": "1850.00", "currency": "EUR" },
      "outflow": { "amount": "1420.50", "currency": "EUR" },
      "net": { "amount": "429.50", "currency": "EUR" }
    }
  ]
}
```

`CreateBudgetRequest`

```json
{ "category": "GROCERIES", "limit": { "amount": "400.00", "currency": "EUR" } }
```

`UpdateBudgetRequest`

```json
{ "limit": { "amount": "450.00", "currency": "EUR" }, "version": 3 }
```

`version` è il valore ricevuto nell'ultima lettura. Se nel frattempo il budget è cambiato, la modifica è respinta con `409 CONCURRENT_MODIFICATION` e il client rilegge.

`BudgetResponse`

```json
{
  "id": "0191f3a4-2c3d-7e5f-9a01-b2c3d4e5f607",
  "category": "GROCERIES",
  "limit": { "amount": "400.00", "currency": "EUR" },
  "spent": { "amount": "340.00", "currency": "EUR" },
  "remaining": { "amount": "60.00", "currency": "EUR" },
  "usage": "0.8500",
  "status": "WARNING",
  "version": 3
}
```

### 11.8 Notifiche

| Metodo e percorso | Descrizione | Successo |
|---|---|---|
| `GET /notifications` | Notifiche dell'utente, dalla più recente. | `200` pagina di `NotificationResponse` |
| `GET /notifications/unread-count` | Numero di notifiche non lette. | `200` `{ "count": 3 }` |
| `POST /notifications/{notificationId}/read` | Segna come letta. | `204` |
| `POST /notifications/read-all` | Segna tutte come lette. | `204` |

`NotificationResponse`

```json
{
  "id": "0191f3a5-3d4e-7f60-8b12-c3d4e5f60718",
  "type": "TRANSFER_RECEIVED",
  "title": "Hai ricevuto 30,00 €",
  "body": "Da Mario R. — Cena di sabato",
  "data": { "transferId": "0191f3a3-1b2c-7d4e-8f90-a1b2c3d4e5f6", "accountId": "0191f3a2-8a10-7c3e-b1a2-5d6e7f809103" },
  "createdAt": "2026-11-14T10:15:31.800Z",
  "readAt": null
}
```

Tipi previsti: `TRANSFER_RECEIVED`, `TRANSFER_SENT`, `BUDGET_WARNING`, `BUDGET_EXCEEDED`, `SECURITY_ALERT`. Il testo delle notifiche è contenuto del prodotto, quindi è in italiano.

### 11.9 Sezione operativa

Tutti i percorsi iniziano con `/ops` e richiedono `OPERATOR` o `ADMIN`, salvo dove è indicato solo `ADMIN`.

**Utenti**

| Metodo e percorso | Ruolo | Descrizione |
|---|---|---|
| `GET /ops/users` | Operatore | Ricerca utenti. |
| `GET /ops/users/{userId}` | Operatore | Dettaglio con ruoli, stato e conti. |
| `PUT /ops/users/{userId}/roles` | Admin | Sostituisce i ruoli: `{ "roles": ["CUSTOMER", "OPERATOR"] }`. |
| `POST /ops/users/{userId}/disable` | Admin | Disabilita l'utente e ne revoca le sessioni. |
| `POST /ops/users/{userId}/enable` | Admin | Riabilita l'utente. |

**Conti e operazioni di sportello**

| Metodo e percorso | Ruolo | Descrizione |
|---|---|---|
| `GET /ops/accounts` | Operatore | Ricerca conti, inclusi quelli di sistema. |
| `GET /ops/accounts/{accountId}` | Operatore | Dettaglio di qualunque conto. |
| `GET /ops/accounts/{accountId}/movements` | Operatore | Estratto di qualunque conto. |
| `POST /ops/accounts/{accountId}/freeze` | Operatore | Blocca il conto: `{ "reason": "…" }`. |
| `POST /ops/accounts/{accountId}/unfreeze` | Operatore | Sblocca il conto: `{ "reason": "…" }`. |
| `POST /ops/deposits` | Operatore | Deposito da `WORLD`. Richiede `Idempotency-Key`. |
| `POST /ops/withdrawals` | Operatore | Prelievo verso `WORLD`. Richiede `Idempotency-Key`. |
| `POST /ops/transfers/{transferId}/reversal` | Operatore | Storno: `{ "reason": "…" }`. Richiede `Idempotency-Key`. |
| `GET /ops/transfers/{transferId}` | Operatore | Dettaglio di qualunque trasferimento. |

Corpo di deposito e prelievo:

```json
{
  "accountId": "0191f3a2-8a10-7c3e-b1a2-5d6e7f809102",
  "amount": { "amount": "500.00", "currency": "EUR" },
  "description": "Versamento allo sportello"
}
```

Tutti rispondono `201` con un `TransferResponse`. Errori specifici dello storno: `409 TRANSFER_ALREADY_REVERSED`, `422 TRANSFER_NOT_REVERSIBLE`, `422 INSUFFICIENT_FUNDS`.

**Regola sulle `Location`.** Ogni `Location` restituita deve essere leggibile da chi ha creato la risorsa. Per questo la `Location` delle risposte `201` della sezione operativa punta a `GET /ops/transfers/{transferId}` e non a `GET /transfers/{transferId}`, che richiede di essere intestatari di uno dei due conti.

**Audit, elaborazione asincrona, riconciliazione**

| Metodo e percorso | Ruolo | Descrizione |
|---|---|---|
| `GET /ops/audit-events` | Operatore | Registro di audit filtrato. |
| `GET /ops/outbox/summary` | Operatore | Conteggi per stato ed età della consegna più vecchia in attesa. |
| `GET /ops/outbox/deliveries` | Operatore | Elenco delle consegne, filtrabile per stato. |
| `POST /ops/outbox/deliveries/{deliveryId}/retry` | Admin | Rimette in attesa una consegna `DEAD`. `204`. |
| `POST /ops/reconciliations` | Operatore | Avvia una riconciliazione. `202` con `Location` verso lo stato del lavoro. |
| `GET /ops/reconciliations` | Operatore | Storico delle esecuzioni. |
| `GET /ops/reconciliations/{runId}` | Operatore | Esito e scostamenti. |
| `POST /ops/analytics/rebuild` | Admin | Ricostruisce la proiezione analytics. `202` con `Location` verso lo stato del lavoro. |
| `POST /ops/simulation/demo-seed` | Admin | Genera i dati demo. Disponibile solo con il profilo `demo`. `202` con `Location` verso lo stato del lavoro. |

**Da completare prima di M7.** I lavori accettati con `202` avranno una risorsa di stato durevole, interrogabile anche dopo un riavvio dell'applicazione; il contratto (`GET /ops/jobs/{jobId}`) si chiude in [DI-24](DESIGN_ISSUES.md#di-24--lavori-in-background-durevoli). Gli schemi delle risposte operative non ancora riportati qui si completano in [DI-25](DESIGN_ISSUES.md#di-25--contratti-della-sezione-operativa).

`AuditEventResponse`

```json
{
  "id": 48213,
  "occurredAt": "2026-11-14T10:20:00.000Z",
  "actorUserId": "0191f3a2-7c1e-7a44-9b5d-2f6f0c1e8a09",
  "action": "ACCOUNT_FROZEN",
  "targetType": "ACCOUNT",
  "targetId": "0191f3a2-8a10-7c3e-b1a2-5d6e7f809102",
  "outcome": "SUCCESS",
  "requestId": "0191f3a6-4e5f-7061-9c23-d4e5f6071829",
  "details": { "reason": "Segnalazione di attività sospetta" }
}
```

`OutboxSummaryResponse`

```json
{ "pending": 4, "dead": 0, "oldestPendingAgeSeconds": 1, "doneLast24h": 15230 }
```

## 12. Matrice dei ruoli

| Gruppo di endpoint | Anonimo | `CUSTOMER` | `OPERATOR` | `ADMIN` |
|---|---|---|---|---|
| `/auth/*` | Sì | Sì | Sì | Sì |
| `/me` | No | Sì | Sì | Sì |
| `/accounts`, `/transfers`, `/payees` | No | Solo propri dati | Solo propri dati | Solo propri dati |
| `/idempotency-keys/*` | No | Solo proprie chiavi | Solo proprie chiavi | Solo proprie chiavi |
| `/analytics`, `/budgets`, `/notifications` | No | Solo propri dati | Solo propri dati | Solo propri dati |
| `/ops/*` in lettura | No | No | Sì | Sì |
| `/ops/accounts/*/freeze`, `unfreeze`, depositi, prelievi, storni | No | No | Sì | Sì |
| `/ops/reconciliations` (avvio) | No | No | Sì | Sì |
| `/ops/users/*/roles`, `disable`, `enable` | No | No | No | Sì |
| `/ops/outbox/deliveries/*/retry`, `/ops/analytics/rebuild`, `/ops/simulation/*` | No | No | No | Sì |

Un operatore che è anche cliente usa gli endpoint dei clienti solo sui propri conti: il ruolo di operatore non allarga ciò che vede tramite `/accounts`.

Ogni endpoint non elencato è negato. La matrice è anche la specifica di un test: per ogni riga e ogni colonna, una richiesta e il codice atteso.

## 13. Limiti di frequenza

I limiti sono applicati dal reverse proxy, per indirizzo IP. I valori sono iniziali e si rivedono con l'uso. Il reverse proxy entra in M5: nella demo, che usa il proxy di sviluppo di Vite, questi limiti non sono attivi.

| Endpoint | Limite iniziale |
|---|---|
| `POST /auth/login`, `POST /auth/register` | 5 richieste al secondo, con raffica di 10. |
| `POST /auth/refresh` | 10 richieste al secondo. |
| `GET /payees/*` | 5 richieste al secondo. |
| `GET /idempotency-keys/*` | 5 richieste al secondo. |
| Tutti gli altri | 50 richieste al secondo. |

Al superamento: `429 RATE_LIMITED` con `Retry-After`. Il blocco dopo 5 accessi falliti è un meccanismo distinto, per utente, gestito dall'applicazione.

Limite alla dimensione del corpo delle richieste: 64 KB. Lo applica anche l'applicazione, indipendentemente dal proxy: oltre il limite risponde `413 PAYLOAD_TOO_LARGE`, sia con `Content-Length` dichiarato sia con un corpo a lunghezza indefinita (`chunked`).

## 14. Contratto OpenAPI

- Il backend genera il documento OpenAPI dai controller e dai DTO e lo espone a `/v3/api-docs`, con l'interfaccia Swagger UI, nei profili `local` e `demo`. In produzione entrambi sono disattivati.
- Il documento generato è salvato nel repository. Da esso si generano i tipi TypeScript usati dal frontend.
- Da M5 la CI rigenera documento e tipi e fallisce se differiscono da quelli salvati: una modifica al contratto è sempre visibile nella revisione del codice. Fino ad allora il controllo si esegue in locale.
- Ogni DTO è un `record` Java con annotazioni di validazione; le entità non vengono mai serializzate direttamente.
