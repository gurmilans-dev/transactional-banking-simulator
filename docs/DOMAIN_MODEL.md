# Transactional Banking Simulator — Domain Model

> **Stato:** bozza 1.1 · Rivista dopo la revisione indipendente della Fase 0.
>
> **Documenti collegati:** [Requisiti](PRODUCT_REQUIREMENTS.md) · [Architettura](SOFTWARE_ARCHITECTURE.md) · [Specifica API](API_SPECIFICATION.md) · [Piano di implementazione](IMPLEMENTATION_PLAN.md) · [Questioni di progettazione](DESIGN_ISSUES.md) · [ADR](adr/README.md)

## 1. Linguaggio del dominio

I termini seguenti hanno un solo significato in codice, API e documenti.

| Termine | Identificatore | Significato |
|---|---|---|
| Conto | `Account` | Contenitore di denaro in una sola valuta, con un saldo e una sequenza di movimenti. |
| Conto cliente | `type = CUSTOMER` | Conto intestato a un utente. Non può scendere sotto il saldo minimo. |
| Conto di sistema | `type = SYSTEM` | Conto senza intestatario che rappresenta ciò che sta fuori dalla banca. Può andare in negativo senza limite. |
| Mondo esterno | `system_code = WORLD` | Conto di sistema da cui provengono i depositi e a cui vanno i prelievi. Non riceve bonifici dai clienti. |
| Controparte | `system_code = CP:<nome>` | Conto di sistema che simula un soggetto esterno: datore di lavoro, supermercato, locatore. |
| Trasferimento | `Transfer` | Fatto contabile già avvenuto: un importo è passato da un conto a un altro. Immutabile. |
| Registrazione | `LedgerEntry` | Effetto di un trasferimento su un conto. Ogni trasferimento ne genera due. Immutabile. |
| Movimento | — | La registrazione vista dal titolare del conto nell'estratto. |
| Addebito | `DEBIT` | Registrazione che diminuisce il saldo del conto. |
| Accredito | `CREDIT` | Registrazione che aumenta il saldo del conto. |
| Ordinante, beneficiario | `source`, `destination` | Conto addebitato e conto accreditato. |
| Giroconto | — | Trasferimento tra due conti dello stesso utente. |
| Storno | `type = REVERSAL` | Nuovo trasferimento, uguale e contrario, che annulla gli effetti di un altro. |
| Chiave di idempotenza | `Idempotency-Key` | Identificativo casuale scelto dal client per un'intenzione; ripeterla non ripete l'effetto. |
| Risposta salvata | — | Codice, header rilevanti e corpo della prima risposta riuscita di un'operazione, conservati insieme alla chiave. |
| Esito incerto | — | Situazione in cui il client non sa se un'operazione sensibile è avvenuta (risposta persa, timeout, pagina chiusa). |
| Famiglia di sessione | `RefreshTokenFamily` | La sessione nata da un accesso: contiene la catena dei refresh token e si revoca come un'unica unità. |
| Versione di sicurezza | `security_version` | Contatore dell'utente che cambia con password, stato o ruoli e rende inutilizzabili le sessioni precedenti. |
| Evento | `outbox_event` | Fatto di dominio registrato per essere consegnato ad altri moduli. |
| Consegna | `outbox_delivery` | Elaborazione di un evento da parte di un consumatore. |
| Proiezione | `analytics.movement` | Copia derivata dei movimenti, ottimizzata per l'analisi e ricostruibile. |

**Convenzione sul segno.** Il saldo è espresso dal punto di vista del titolare, come in un estratto conto: un accredito lo aumenta, un addebito lo diminuisce. Non si usa la convenzione contabile attivo/passivo della banca.

## 2. Entità e responsabilità

### 2.1 Modulo `identity`

| Entità | Responsabilità |
|---|---|
| `User` | Identità di una persona: email, hash della password, nome, stato, ruoli. Tiene il conto dei tentativi di accesso falliti e la versione di sicurezza. |
| `RefreshTokenFamily` | Una sessione. Nasce all'accesso con la versione di sicurezza dell'utente in quel momento, scade dopo 30 giorni, si revoca aggiornando una sola riga. |
| `RefreshToken` | Un anello della catena di una famiglia. Vale una sola volta: rinnovare la sessione lo consuma e ne crea il successore. |

### 2.2 Modulo `ledger`

| Entità | Responsabilità |
|---|---|
| `Account` | Custodisce saldo, saldo minimo, stato e contatore dei movimenti. È l'unico punto in cui un saldo cambia, tramite le operazioni `debit` e `credit`, che applicano le invarianti. Per i conti di sistema dice se possono ricevere bonifici dai clienti. |
| `Transfer` | Registra chi ha mosso quanto, da dove a dove, perché e quando. Non ha stato: se esiste, è avvenuto. |
| `LedgerEntry` | Registra l'effetto su un conto: direzione, importo, numero progressivo nel conto e saldo risultante. |
| `ReconciliationRun` | Esito di una verifica delle invarianti contabili. |

`Transfer` non ha uno stato `PENDING`. Ciò che deve ancora avvenire (un bonifico programmato, una richiesta in attesa di approvazione) sarebbe un'entità diversa, che produce un `Transfer` quando si realizza. Questa scelta tiene il ledger semplice: contiene solo fatti.

### 2.3 Modulo `platform`

| Entità | Responsabilità |
|---|---|
| `IdempotencyRecord` | Associa una chiave di idempotenza alla risposta salvata della prima esecuzione riuscita e all'impronta della richiesta. |
| `OutboxEvent` | Un evento di dominio con il suo payload. |
| `OutboxDelivery` | Lo stato della consegna di un evento a un consumatore: tentativi, prossimo tentativo, ultimo errore. |

### 2.4 Moduli `analytics`, `notifications`, `audit`

| Entità | Responsabilità |
|---|---|
| `Movement` (analytics) | Un movimento visto da un utente: data contabile, direzione, importo, categoria, controparte, indicatore di giroconto. |
| `Budget` | Limite mensile di spesa di un utente per una categoria. |
| `BudgetAlert` | Ricorda che una soglia di un budget è già stata segnalata in un dato mese. |
| `Notification` | Messaggio in-app per un utente, con stato di lettura. |
| `AuditEvent` | Chi ha fatto che cosa, su quale risorsa, con quale esito. |

## 3. Relazioni e cardinalità

```mermaid
erDiagram
    APP_USER ||--o{ USER_ROLE : "ha"
    APP_USER ||--o{ REFRESH_TOKEN_FAMILY : "ha"
    REFRESH_TOKEN_FAMILY ||--|{ REFRESH_TOKEN : "contiene"
    APP_USER ||..o{ ACCOUNT : "intestatario di"
    ACCOUNT ||--o{ LEDGER_ENTRY : "registra"
    TRANSFER ||--|{ LEDGER_ENTRY : "genera (esattamente 2)"
    ACCOUNT ||--o{ TRANSFER : "ordinante"
    ACCOUNT ||--o{ TRANSFER : "beneficiario"
    TRANSFER |o--o| TRANSFER : "storna"
    OUTBOX_EVENT ||--o{ OUTBOX_DELIVERY : "consegnato tramite"
    LEDGER_ENTRY ||..o| MOVEMENT : "proiettata in"
    APP_USER ||..o{ BUDGET : "definisce"
    BUDGET ||--o{ BUDGET_ALERT : "ha segnalato"
    APP_USER ||..o{ NOTIFICATION : "riceve"
```

Le linee tratteggiate sono riferimenti tra schemi diversi: esistono nel modello, ma **non hanno una chiave esterna** (sezione 4).

| Relazione | Cardinalità | Note |
|---|---|---|
| Utente → famiglie di sessione | 1 a molti | Una per ogni accesso ancora valido o conservato. |
| Famiglia → refresh token | 1 a 1..molti | Una catena; al più un anello non consumato. |
| Utente → conti | 1 a 0..5 | I conti di sistema non hanno intestatario. Riferimento senza chiave esterna. |
| Trasferimento → registrazioni | 1 a esattamente 2 | Un addebito e un accredito. Verificato dal database al commit. |
| Conto → registrazioni | 1 a molti | Ordinate da `account_seq`, senza buchi. |
| Trasferimento → storno | 1 a 0..1 | Uno storno non può essere stornato. |
| Evento → consegne | 1 a 0..n | Una per ogni consumatore registrato al momento della pubblicazione. |
| Registrazione → movimento analytics | 1 a 0..1 | Solo le registrazioni su conti cliente vengono proiettate. Riferimento senza chiave esterna. |

## 4. Schema logico del database

Ogni modulo possiede uno schema. I tipi sono quelli di PostgreSQL. Gli script di migrazione definitivi si scrivono durante l'implementazione; questa sezione ne fissa il contenuto.

**Identificatori.**

- Risorse esposte dall'API (utenti, conti, trasferimenti, notifiche, budget, eventi): `uuid` in versione 7, generati dall'applicazione. Sono ordinati nel tempo, quindi gli inserimenti cadono in fondo all'indice invece che in punti casuali, e non sono enumerabili come un progressivo.
- Righe interne ad alto volume (`ledger_entry`, `outbox_delivery`, `audit_event`): `bigint` da sequenza. Sono più compatti, e per `ledger_entry` l'uso di una sequenza (non di una colonna identity) permette a Hibernate di raggruppare gli inserimenti.

**Riferimenti tra schemi.** Nessuna chiave esterna attraversa gli schemi. Un riferimento a un dato di un altro modulo (l'intestatario di un conto, il destinatario di una notifica, l'utente di un budget) è un identificativo senza vincolo: il modulo che lo scrive lo ricava dall'utente autenticato o da un evento. Gli utenti non vengono mai cancellati, quindi un riferimento non diventa orfano per cancellazione. Questa regola mantiene ogni schema di proprietà di un solo modulo e permette di creare gli schemi in qualunque ordine. Un test verifica che non esistano chiavi esterne tra schemi.

### 4.1 Schema `identity`

**`app_user`** (il nome `user` è riservato in PostgreSQL)

| Colonna | Tipo | Vincoli e note |
|---|---|---|
| `id` | `uuid` | Chiave primaria. |
| `email` | `varchar(254)` | Obbligatoria. Salvata in minuscolo. Indice univoco su `lower(email)`. |
| `password_hash` | `varchar(255)` | Obbligatoria. Formato `{argon2}…`. |
| `full_name` | `varchar(120)` | Obbligatorio. Campo unico: nome e cognome non si distinguono con certezza, quindi il mascheramento di [DI-33](DESIGN_ISSUES.md#di-33--nome-dellintestatario-nelle-risposte-del-ledger) è una convenzione (prima parola, iniziale dell'ultima). Campi strutturati sono un'evoluzione possibile. |
| `status` | `varchar(16)` | `ACTIVE` o `DISABLED`. |
| `failed_login_count` | `integer` | Predefinito 0, non negativo. |
| `locked_until` | `timestamptz` | Nullo se non bloccato. |
| `security_version` | `bigint` | Predefinito 0. Incrementata a ogni cambio di password, di stato o di ruoli. |
| `created_at`, `updated_at` | `timestamptz` | Obbligatorie. |

**`user_role`**: `user_id` (chiave esterna verso `app_user`), `role` (`CUSTOMER`, `OPERATOR`, `ADMIN`). Chiave primaria composta.

**`refresh_token_family`**

| Colonna | Tipo | Vincoli e note |
|---|---|---|
| `id` | `uuid` | Chiave primaria. |
| `user_id` | `uuid` | Chiave esterna verso `app_user`. Indicizzata. |
| `security_version` | `bigint` | Versione dell'utente al momento dell'accesso. La famiglia vale solo finché coincide con quella corrente. |
| `created_at` | `timestamptz` | Momento dell'accesso. |
| `expires_at` | `timestamptz` | Scadenza assoluta: 30 giorni dall'accesso. |
| `revoked_at`, `revoked_reason` | `timestamptz`, `varchar(32)` | `LOGOUT`, `REUSE_DETECTED`, `ADMIN`. |

**`refresh_token`**

| Colonna | Tipo | Vincoli e note |
|---|---|---|
| `id` | `uuid` | Chiave primaria. |
| `family_id` | `uuid` | Chiave esterna verso `refresh_token_family`. Indicizzata. |
| `token_hash` | `char(64)` | SHA-256 in esadecimale. Univoco. |
| `issued_at` | `timestamptz` | Emissione. |
| `expires_at` | `timestamptz` | Scadenza per inattività: 7 giorni dall'emissione. |
| `consumed_at` | `timestamptz` | Valorizzata quando il token viene usato per un rinnovo. |

**Quando un refresh token è valido.** Tutte le condizioni insieme: il token esiste e non è consumato; non è scaduto; la sua famiglia non è revocata né scaduta; la versione di sicurezza della famiglia coincide con quella corrente dell'utente; l'utente è attivo. Ne segue che **revocare non richiede di toccare i token**: basta aggiornare la riga della famiglia (uscita, riuso) oppure incrementare la versione dell'utente (cambio password, disabilitazione, cambio ruoli). Un successore creato mentre la revoca è in corso nasce in una famiglia già revocata o con una versione superata, quindi non è utilizzabile.

Il refresh token è un valore casuale di 256 bit: non serve un hash lento come per le password, perché non è indovinabile. SHA-256 permette inoltre di cercarlo per uguaglianza.

### 4.2 Schema `ledger`

**`account`**

| Colonna | Tipo | Vincoli e note |
|---|---|---|
| `id` | `uuid` | Chiave primaria. |
| `account_number` | `varchar(16)` | Obbligatorio, univoco. Formato nella sezione 4.6. |
| `type` | `varchar(16)` | `CUSTOMER` o `SYSTEM`. |
| `owner_user_id` | `uuid` | Intestatario. Riferimento senza chiave esterna (schema `identity`). Indicizzato. Nullo per i conti di sistema. |
| `system_code` | `varchar(64)` | Univoco. Nullo per i conti cliente. |
| `product` | `varchar(16)` | `CHECKING` o `SAVINGS`. Nullo per i conti di sistema. |
| `display_name` | `varchar(120)` | Obbligatorio. |
| `currency` | `char(3)` | Codice ISO 4217. |
| `accepts_customer_transfers` | `boolean` | Il conto può essere beneficiario di un bonifico disposto da un cliente. Sempre vero per i conti cliente; vero per le controparti; falso per `WORLD`. |
| `balance_minor` | `bigint` | Saldo in unità minori. Predefinito 0. |
| `min_balance_minor` | `bigint` | Saldo minimo. Nullo significa "nessun limite" ed è ammesso solo per i conti di sistema. |
| `entry_seq` | `bigint` | Numero dell'ultima registrazione. Predefinito 0. |
| `status` | `varchar(16)` | `ACTIVE`, `FROZEN`, `CLOSED`. |
| `opened_at`, `closed_at` | `timestamptz` | `closed_at` nullo finché il conto non è chiuso. |

Vincoli:

- Univocità di `(id, currency)`, che serve come destinazione delle chiavi esterne composte di `transfer` e `ledger_entry`.
- `CHECK`: un conto cliente ha intestatario, prodotto e saldo minimo, `system_code` nullo e `accepts_customer_transfers` vero; un conto di sistema ha `system_code` e nessun intestatario.
- `CHECK (min_balance_minor IS NULL OR balance_minor >= min_balance_minor)`.
- `CHECK (status <> 'CLOSED' OR balance_minor = 0)`.
- `CHECK (entry_seq >= 0)`.

**Colonne immutabili.** L'utente applicativo può aggiornare solo `balance_minor`, `entry_seq`, `status` e `closed_at` (privilegi per colonna). Tutte le altre colonne, comprese valuta, intestatario, numero e `accepts_customer_transfers`, non cambiano dopo l'inserimento. Nelle entità JPA sono marcate `updatable = false`, perché altrimenti Hibernate includerebbe nell'`UPDATE` anche le colonne non modificate e il database lo rifiuterebbe. È ciò che rende sicuro leggere queste colonne senza lock (sezione 6.3).

**`transfer`**

| Colonna | Tipo | Vincoli e note |
|---|---|---|
| `id` | `uuid` | Chiave primaria. |
| `type` | `varchar(16)` | `TRANSFER`, `DEPOSIT`, `WITHDRAWAL`, `REVERSAL`. |
| `source_account_id` | `uuid` | Con `currency`: chiave esterna composta verso `account (id, currency)`. |
| `destination_account_id` | `uuid` | Con `currency`: chiave esterna composta verso `account (id, currency)`. |
| `amount_minor` | `bigint` | Strettamente positivo. |
| `currency` | `char(3)` | Obbligatoria. Per le due chiavi esterne composte coincide con la valuta di entrambi i conti. |
| `description` | `varchar(140)` | Causale, facoltativa. |
| `category` | `varchar(24)` | Categoria dichiarata, facoltativa. |
| `channel` | `varchar(16)` | `WEB`, `OPERATOR`, `SIMULATOR`. |
| `initiated_by_user_id` | `uuid` | Chi ha disposto l'operazione. Riferimento senza chiave esterna. Nullo per il simulatore. |
| `reverses_transfer_id` | `uuid` | Chiave esterna verso `transfer`. Indice univoco parziale sui valori non nulli. |
| `posted_at` | `timestamptz` | Momento della registrazione. |

Vincoli `CHECK`: `source_account_id <> destination_account_id`; `amount_minor > 0`; `reverses_transfer_id` è valorizzato se e solo se `type = 'REVERSAL'`.

Non ci sono indici su `source_account_id` e `destination_account_id`: le ricerche per conto passano da `ledger_entry`. Ogni indice in più su una tabella ad alto volume rallenta le scritture.

**Controllo differito della partita doppia.** Un *constraint trigger* `transfer_balanced`, definito `AFTER INSERT ON ledger.transfer … DEFERRABLE INITIALLY DEFERRED`, viene eseguito **al commit** della transazione che ha inserito il trasferimento. Verifica che il trasferimento abbia esattamente due registrazioni:

- un `DEBIT` sul conto ordinante;
- un `CREDIT` sul conto beneficiario;
- entrambe con importo e valuta del trasferimento.

Se la verifica fallisce, il commit fallisce e l'intera transazione è annullata. Poiché il controllo avviene al commit, l'ordine degli `INSERT` dentro la transazione non conta. Dopo il commit nessuna registrazione può essere aggiunta (unicità per direzione), modificata o cancellata (privilegi), quindi la coppia resta valida per sempre.

**`ledger_entry`**

| Colonna | Tipo | Vincoli e note |
|---|---|---|
| `id` | `bigint` | Chiave primaria, da sequenza. |
| `transfer_id` | `uuid` | Chiave esterna verso `transfer`. |
| `account_id` | `uuid` | Con `currency`: chiave esterna composta verso `account (id, currency)`. |
| `account_seq` | `bigint` | Progressivo della registrazione nel conto, da 1, senza buchi. |
| `direction` | `varchar(6)` | `DEBIT` o `CREDIT`. |
| `amount_minor` | `bigint` | Strettamente positivo. |
| `currency` | `char(3)` | Uguale alla valuta del conto (chiave esterna composta) e a quella del trasferimento (trigger). |
| `balance_after_minor` | `bigint` | Saldo del conto dopo questa registrazione. |
| `posted_at` | `timestamptz` | Uguale a quello del trasferimento. |

Vincoli di unicità:

- `(account_id, account_seq)`: definisce l'ordine totale dei movimenti di un conto ed è l'indice che serve l'estratto.
- `(transfer_id, direction)`: un trasferimento ha al più un addebito e al più un accredito.

**`reconciliation_run`**: `id`, `started_at`, `finished_at`, `status` (`RUNNING`, `PASSED`, `FAILED`), `accounts_checked`, `mismatch_count`, `details` (`jsonb`), `triggered_by`.

### 4.3 Schema `platform`

**`idempotency_record`**

| Colonna | Tipo | Vincoli e note |
|---|---|---|
| `user_id` | `uuid` | Parte della chiave primaria. Le chiavi sono uniche per utente. Riferimento senza chiave esterna. |
| `idempotency_key` | `varchar(64)` | Parte della chiave primaria. |
| `operation` | `varchar(64)` | Ad esempio `transfers.create`. |
| `request_hash` | `char(64)` | SHA-256 della richiesta in forma canonica. |
| `resource_type`, `resource_id` | `varchar(32)`, `uuid` | La risorsa creata. |
| `response_status` | `smallint` | Codice HTTP della prima risposta. |
| `response_headers` | `jsonb` | Solo gli header rilevanti per il client, scelti da un elenco chiuso; oggi solo `Location`. |
| `response_body` | `text` | Corpo esatto inviato la prima volta. Testo e non `jsonb`, perché `jsonb` riordina le chiavi e perderebbe l'identità byte per byte. |
| `created_at` | `timestamptz` | Momento della prima esecuzione. |
| `expires_at` | `timestamptz` | `created_at` + 24 ore. Indice per la pulizia. |

Una riga di questa tabella **visibile ad altre transazioni rappresenta sempre un'operazione riuscita e confermata**: viene scritta nella stessa transazione dell'effetto, che, se fallisce, la annulla. Non esiste uno stato "in corso" salvato; l'esecuzione in corso si riconosce dal lock consultivo della chiave (sezione 10).

**`outbox_event`**: `id` (`uuid`), `event_type`, `schema_version`, `aggregate_type`, `aggregate_id`, `payload` (`jsonb`), `occurred_at`, `request_id`.

**`outbox_delivery`**

| Colonna | Tipo | Vincoli e note |
|---|---|---|
| `id` | `bigint` | Chiave primaria, da sequenza. |
| `event_id` | `uuid` | Chiave esterna verso `outbox_event`. |
| `handler` | `varchar(64)` | Nome stabile del consumatore. Univoco insieme a `event_id`. |
| `status` | `varchar(8)` | `PENDING`, `DONE`, `DEAD`. |
| `attempts` | `integer` | Tentativi falliti. |
| `next_attempt_at` | `timestamptz` | Non prima di questo istante. |
| `last_error` | `text` | Ultimo errore, troncato. |
| `processed_at` | `timestamptz` | Momento del completamento. |

Indice parziale su `next_attempt_at` limitato alle righe `PENDING`: resta piccolo anche quando le consegne completate si accumulano. Il protocollo del worker è in [DI-21](DESIGN_ISSUES.md#di-21--protocollo-del-worker-delloutbox), da chiudere prima di M6.

### 4.4 Schemi `analytics`, `notifications`, `audit`

**`analytics.movement`** (migrazione `V7`): `entry_id` (`bigint`, chiave primaria, uguale all'identificativo della registrazione), `user_id`, `account_id`, `transfer_id`, `direction`, `amount_minor` (negativo per uno storno), `currency`, `category`, `internal` (`boolean`, vero per i giroconti), `booked_at` (`timestamptz`), `booked_on` (`date`, giorno nel fuso di riferimento). Indici su `(user_id, booked_on)` e `transfer_id`. Nessuna chiave esterna. Rispetto al progetto iniziale manca `counterparty_name`: la proiezione non contiene nomi, che restano in `identity` (DI-33). L'applicazione può cancellarne le righe: è un dato derivato, ricostruibile.

**`analytics.budget`**: `id`, `user_id`, `category`, `currency`, `monthly_limit_minor` (positivo), `created_at`, `updated_at`, `version` (lock ottimistico). Univoco su `(user_id, category, currency)`.

**`analytics.budget_alert`**: chiave primaria `(budget_id, period_month, threshold_pct)`, più `created_at`.

**`notifications.notification`**: `id`, `user_id` (riferimento senza chiave esterna), `type`, `title`, `body`, `data` (`jsonb`), `source_event_id`, `created_at`, `read_at`. Univoco su `(source_event_id, user_id, type)`. Indice su `(user_id, id)`; indice parziale su `user_id` per le non lette.

**`audit.audit_event`**: `id` (`bigint`), `occurred_at`, `actor_user_id` (nullo per azioni anonime o di sistema), `actor_roles`, `action`, `target_type`, `target_id`, `outcome` (`SUCCESS`, `FAILURE`), `request_id`, `ip`, `user_agent`, `details` (`jsonb`). Indici su `(actor_user_id, id)` e `(target_type, target_id, id)`. Nessuna chiave esterna: l'audit non deve dipendere da altre tabelle.

### 4.5 Riepilogo dei vincoli di integrità

| Tipo | Dove | Scopo |
|---|---|---|
| Chiave primaria e univoca | Tutte le tabelle | Identità; unicità di email, numero di conto, hash del token, chiave di idempotenza. |
| Chiave esterna semplice | Solo dentro lo stesso schema | Nessuna registrazione senza trasferimento; nessun token senza famiglia. |
| Chiave esterna composta | `transfer` e `ledger_entry` verso `account (id, currency)` | Valuta di trasferimento, registrazioni e conti sempre coerente. |
| `CHECK` | `account`, `transfer`, `ledger_entry`, colonne di stato | Saldo minimo, importi positivi, conti diversi, forma dei conti, valori ammessi. |
| Trigger di vincolo differito | `transfer` | Esattamente un addebito sull'ordinante e un accredito sul beneficiario, con importo e valuta del trasferimento. |
| Unicità composta | `ledger_entry`, `outbox_delivery`, `notification`, `budget` | Ordine dei movimenti; al più una consegna, una notifica e un budget per chiave. |
| Indice univoco parziale | `transfer.reverses_transfer_id` | Al più uno storno per trasferimento. |
| Privilegi di tabella | `ledger_entry`, `transfer`, `audit_event` | Sola aggiunta: nessun `UPDATE` o `DELETE` dall'applicazione. |
| Privilegi di colonna | `account` | Solo saldo, progressivo, stato e chiusura sono modificabili. |

Regola generale: **un'invariante che il database può esprimere viene espressa nel database**. Il codice applicativo la controlla prima, per dare un errore comprensibile; il vincolo resta come ultima difesa contro errori di programmazione e accessi concorrenti. La sezione 7 dice, invariante per invariante, chi la garantisce.

### 4.6 Numero di conto

Formato fittizio di 16 caratteri: `FB` + 2 cifre di controllo + 12 cifre. Le cifre di controllo si calcolano con l'algoritmo mod 97 usato dagli IBAN (ISO 7064). Il prefisso `FB` non è un codice paese: un numero del simulatore non può essere scambiato per un IBAN reale.

Le cifre di controllo permettono di riconoscere un errore di battitura prima di interrogare il database, sia nel frontend sia nel backend.

## 5. Importi e valute

**Rappresentazione.**

- Nel database: `bigint` in unità minori della valuta (centesimi per l'euro), sempre accompagnato dalla colonna `currency`.
- Nel dominio: value object `Money(amountMinor, currency)`. È l'unico tipo con cui il codice maneggia denaro; non esistono `long` o `BigDecimal` "nudi" che rappresentino importi.
- Nell'API: oggetto `{ "amount": "125.50", "currency": "EUR" }` con l'importo come stringa decimale.

**Regole.**

1. **Mai virgola mobile.** `double` e `float` non compaiono in nessun punto del percorso del denaro, nemmeno nel frontend.
2. **Somme e sottrazioni solo tra importi della stessa valuta**, con controllo di overflow (`Math.addExact`).
3. **Nessun arrotondamento in ingresso.** Un importo con più decimali di quelli della valuta (ad esempio `10.005` in euro) viene rifiutato. La conversione da stringa usa `BigDecimal` con modalità `UNNECESSARY`, che solleva un errore invece di arrotondare.
4. **Un trasferimento ha importo strettamente positivo** e non superiore al massimo per operazione (configurabile; valore iniziale 1.000.000,00).
5. **Una valuta per conto, la stessa valuta per i due conti di un trasferimento.** La coerenza è imposta dalle chiavi esterne composte. Nella v1 è abilitato solo l'euro, ma ogni importo porta la sua valuta: aggiungere una seconda valuta non richiede di cambiare lo schema.
6. **Nessuna divisione di denaro nella v1.** Non ci sono interessi né commissioni ripartite. Quando serviranno, la ripartizione andrà fatta con un algoritmo di allocazione che distribuisce i resti, non arrotondando ogni quota.
7. **Percentuali e medie esistono solo in lettura** (analytics). Si calcolano in SQL come `numeric`, si arrotondano per la visualizzazione e non rientrano mai nel ledger.

**Perché interi e non `NUMERIC` con `BigDecimal`.** Entrambi sono esatti. Gli interi rendono impossibile un'intera classe di errori: scale diverse (`1.0` e `1.00` sono `BigDecimal` diversi per `equals`), arrotondamenti impliciti, decimali in eccesso. Il costo è la conversione ai bordi, concentrata in `Money`. Dettagli in [ADR-0004](adr/0004-importi-in-unita-minori.md).

## 6. Modello delle transazioni finanziarie

### 6.1 Partita doppia

Ogni trasferimento produce due registrazioni dello stesso importo: un addebito sul conto ordinante e un accredito sul conto beneficiario.

Esempio: Alice (saldo 100,00 €) trasferisce 30,00 € a Bob (saldo 50,00 €).

| Conto | `account_seq` | Direzione | Importo | Saldo dopo |
|---|---|---|---|---|
| Alice | 8 | `DEBIT` | 3000 | 7000 |
| Bob | 3 | `CREDIT` | 3000 | 8000 |

Esempio: un operatore registra un deposito di 500,00 € sul conto di Alice. L'ordinante è il conto di sistema `WORLD`, il cui saldo diventa più negativo.

| Conto | Direzione | Importo | Saldo dopo |
|---|---|---|---|
| `WORLD` | `DEBIT` | 50000 | −50000 |
| Alice | `CREDIT` | 50000 | 57000 |

Ne segue la proprietà centrale: **la somma dei saldi di tutti i conti, per valuta, è sempre zero**. Il saldo negativo dei conti di sistema è esattamente il denaro presente sui conti dei clienti.

| Tipo | Ordinante | Beneficiario | Chi lo dispone |
|---|---|---|---|
| `TRANSFER` | Conto cliente dell'utente | Un altro conto attivo con `accepts_customer_transfers`: un conto cliente o una controparte | Cliente, simulatore |
| `DEPOSIT` | `WORLD` | Conto cliente | Operatore, simulatore |
| `WITHDRAWAL` | Conto cliente | `WORLD` | Operatore |
| `REVERSAL` | Il beneficiario dell'originale | L'ordinante dell'originale | Operatore |

`WORLD` non riceve bonifici dai clienti: il denaro esce dalla banca solo con un prelievo registrato da un operatore.

### 6.2 Saldo materializzato e saldo progressivo

Il saldo corrente sta sulla riga del conto (`balance_minor`) ed è aggiornato nella stessa transazione che inserisce le registrazioni. Calcolarlo ogni volta sommando le registrazioni avrebbe un costo crescente con lo storico.

Ogni registrazione porta anche il proprio `account_seq` e il saldo risultante (`balance_after_minor`). Sono valori ben definiti perché le registrazioni di un conto vengono scritte sotto il lock del conto, quindi una alla volta. Ne derivano tre vantaggi:

- L'estratto mostra il saldo dopo ogni movimento senza calcoli.
- La paginazione usa `account_seq`, che è stabile e senza ambiguità.
- La riconciliazione può verificare l'intera catena dei saldi.

### 6.3 Registrazione di un trasferimento

Tutti i passi avvengono in un'unica transazione `READ COMMITTED`, aperta dal servizio applicativo.

1. **Validazione** del comando: importo positivo e nei limiti, valuta abilitata, conti diversi, numero di conto beneficiario con cifre di controllo corrette.
2. **Chiave di idempotenza.** Il servizio acquisisce il lock consultivo transazionale della coppia (utente, chiave). Se esiste già una riga confermata per quella chiave, confronta l'impronta e restituisce la risposta salvata (oppure `422` se l'impronta è diversa) senza proseguire. Altrimenti inserisce la riga; la chiave primaria resta l'ultima difesa (sezione 10).
3. **Risoluzione con letture scalari.** Il conto ordinante viene cercato tra quelli dell'utente e il beneficiario per numero, con **proiezioni** (identificativo, intestatario, tipo, valuta, `accepts_customer_transfers`), mai caricando l'entità `Account`. Queste colonne sono immutabili (sezione 4.2), quindi leggerle senza lock è sicuro. Se il beneficiario non accetta bonifici dai clienti, la richiesta è respinta qui.
4. **Lock** delle due righe `account`, in ordine deterministico, con due istruzioni distinte. La query che acquisisce il lock è quella che carica l'entità.
5. **Controlli sotto lock**, sullo stato appena letto: entrambi i conti utilizzabili (stato), fondi sufficienti (`balance − amount ≥ min_balance`).
6. **Scrittura**: una riga `transfer`; per ciascun conto, incremento di `entry_seq`, aggiornamento del saldo e inserimento di una riga `ledger_entry` con progressivo e saldo risultante.
7. **Audit** dell'azione ed **evento** `TransferPosted` nell'outbox, con una consegna per ogni consumatore (aggiunti in M5 e M6).
8. **Risposta salvata**: il servizio serializza la risposta (codice, `Location`, corpo) e la scrive nella riga di idempotenza. Il controller invierà esattamente quei byte.
9. **Commit.** PostgreSQL esegue il trigger differito `transfer_balanced`: se la coppia di registrazioni non è corretta, il commit fallisce.

Se un qualunque passo fallisce, la transazione viene annullata per intero: nessun saldo cambiato, nessuna registrazione, nessun evento, nessuna chiave di idempotenza.

**Perché quest'ordine.**

- La chiave di idempotenza viene prima dei lock sui conti: due richieste identiche si mettono in fila sulla chiave e la seconda non occupa i conti.
- Il passo 3 usa proiezioni perché, se l'entità `Account` entrasse nel persistence context prima del lock, la query del passo 4 restituirebbe l'istanza già presente **senza ricaricarne lo stato**: la riga sarebbe bloccata, ma il controllo dei fondi userebbe il saldo letto prima.
- I controlli che dipendono da stato mutabile (stato del conto, saldo) vengono dopo il lock: farli prima significherebbe decidere su dati che possono cambiare un istante dopo.
- Una violazione del trigger al commit indica un difetto del servizio, non un errore dell'utente: produce `500 INTERNAL_ERROR` e un errore nel log.

### 6.4 Storno

Lo storno crea un nuovo trasferimento `REVERSAL` con ordinante e beneficiario invertiti e lo stesso importo, collegato all'originale da `reverses_transfer_id`. L'originale non viene toccato. Uno storno può fallire per fondi insufficienti, se il beneficiario ha già speso il denaro. Uno storno non può essere stornato a sua volta. Il modo in cui lo storno entra nelle analisi è in [DI-28](DESIGN_ISSUES.md#di-28--storni-nelle-analisi).

## 7. Invarianti del dominio

Per ogni invariante la tabella dice chi la garantisce:

- il **database**, cioè vale anche se il codice applicativo è difettoso;
- il **servizio**, cioè il codice applicativo, che per molte invarianti dà anche l'errore comprensibile;
- la **rilevazione**, cioè chi se ne accorge se viene violata.

| ID | Invariante | Database | Servizio | Rilevazione |
|---|---|---|---|---|
| INV-01 | Ogni trasferimento ha esattamente un `DEBIT` sull'ordinante e un `CREDIT` sul beneficiario, di importo e valuta del trasferimento. | Trigger differito; unicità `(transfer_id, direction)`; sola aggiunta. | Motore di registrazione, unico punto di scrittura. | Test del trigger; riconciliazione (controllo 3). |
| INV-02 | Per ogni valuta, la somma dei saldi di tutti i conti è zero. | — | Conseguenza di INV-01 e INV-03. | Riconciliazione (controllo 4). |
| INV-03 | Il saldo di un conto è uguale alla somma degli accrediti meno la somma degli addebiti. | — | Saldo e registrazioni scritti nella stessa transazione, sotto lock. | Riconciliazione (controllo 1), anche dopo ogni test di concorrenza. |
| INV-04 | Il saldo di un conto con saldo minimo non scende mai sotto quel minimo. | `CHECK`. | Controllo sotto lock. | Test di doppia spesa (RC-01). |
| INV-05 | I progressivi di un conto sono 1, 2, 3… senza buchi né duplicati, e ogni saldo risultante è il precedente più o meno l'importo. | Unicità `(account_id, account_seq)`: niente duplicati. | Scrittura sotto lock: niente buchi, catena corretta. | Riconciliazione (controllo 2). |
| INV-06 | Trasferimenti e registrazioni non vengono mai modificati né cancellati. | Privilegi di tabella. | — | Test sui privilegi. |
| INV-07 | Ordinante e beneficiario sono conti diversi nella stessa valuta del trasferimento. | `CHECK`; chiavi esterne composte. | Validazione. | Test del motore e dello schema. |
| INV-08 | L'importo di trasferimenti e registrazioni è strettamente positivo. | `CHECK`. | Validazione. | Test del motore. |
| INV-09 | Un conto `CLOSED` ha saldo zero e non riceve più registrazioni. Un conto `FROZEN` non partecipa a trasferimenti disposti dai clienti. | `CHECK` sul saldo dei conti chiusi. | Controllo dello stato sotto lock. | Test di blocco concorrente (RC-06). |
| INV-10 | Un trasferimento è stornato al più una volta. | Indice univoco parziale. | — | Storni paralleli (RC-07). |
| INV-11 | Una chiave di idempotenza di un utente corrisponde al più a un'esecuzione riuscita. | Chiave primaria; stessa transazione dell'effetto. | Lock consultivo della chiave; confronto dell'impronta. | 20 richieste parallele (RC-05). |
| INV-12 | Un conto cliente ha un intestatario e un saldo minimo; un conto di sistema ha un codice e nessun intestatario. | `CHECK`. | — | Test sullo schema. |
| INV-13 | Un utente ha al più 5 conti cliente. | — | Lock consultivo per utente, poi conteggio. | Aperture parallele (RC-08). |
| INV-14 | L'email di un utente è unica senza distinzione tra maiuscole e minuscole. | Indice univoco su `lower(email)`. | Traduzione dell'errore. | Registrazioni parallele (RC-09). |
| INV-15 | Un refresh token viene consumato al più una volta. | `UPDATE` condizionale atomico. | — | Rinnovi paralleli (RC-11). |
| INV-16 | Gli eventi di audit non vengono mai modificati né cancellati. | Privilegi di tabella. | — | Test sui privilegi. |
| INV-17 | Un evento esiste nell'outbox se e solo se la transazione di business è stata confermata. | Atomicità della transazione. | Pubblicazione solo dentro una transazione attiva. | Test con rollback forzato. |
| INV-18 | Il beneficiario di un bonifico disposto da un cliente accetta bonifici dai clienti (`WORLD` escluso). | — | Controllo al passo 3 su colonna immutabile. | Test del motore. |
| INV-19 | Valuta, intestatario, numero e tipo di un conto non cambiano dopo la creazione. | Privilegi di colonna. | `updatable = false` nelle entità. | Test sui privilegi. |
| INV-20 | Una sessione revocata, scaduta o con versione di sicurezza superata non si rinnova, nemmeno con richieste concorrenti. | `UPDATE` condizionale; lock di riga su famiglia e utente. | Regola di validità della sezione 4.1. | RC-23, RC-24. |
| INV-21 | Entro la finestra di conservazione, la risposta a una richiesta ripetuta coincide byte per byte con la prima risposta riuscita. | Riga salvata nella stessa transazione. | Il controller invia sempre il corpo salvato. | Test di replay. |

### 7.1 Che cosa garantisce chi

**Il database garantisce** la struttura della partita doppia (INV-01), la coerenza delle valute (INV-07), gli importi positivi (INV-08), il saldo minimo (INV-04), l'assenza di progressivi duplicati (parte di INV-05), l'immutabilità di trasferimenti, registrazioni, audit e colonne identificative dei conti (INV-06, INV-16, INV-19), lo storno unico (INV-10), l'unicità di chiavi, email e token (INV-11, INV-14, INV-15). Valgono anche se il codice applicativo è difettoso.

**Il servizio applicativo è responsabile** del saldo materializzato (INV-03), dei progressivi senza buchi e della catena dei saldi (parte di INV-05), dello stato dei conti (INV-09), del limite di conti per utente (INV-13), della regola sui beneficiari (INV-18), della validità delle sessioni (INV-20), della risposta salvata (INV-21).

**La riconciliazione rileva** le violazioni di INV-02, INV-03 e INV-05, e ricontrolla INV-01 come seconda difesa.

**Che cosa nessuno dei tre rileva.** Un trasferimento corretto nella forma ma sbagliato nell'intenzione, per esempio un beneficiario scelto male dal codice, rispetta tutti i vincoli e supera la riconciliazione. Lo coprono solo i test del servizio.

### 7.2 Riconciliazione

La riconciliazione esegue quattro controlli:

1. Per ogni conto: `balance_minor` uguale alla somma con segno delle sue registrazioni.
2. Per ogni conto: `entry_seq` e `balance_minor` uguali a progressivo e saldo dell'ultima registrazione; catena dei saldi coerente (funzione finestra sul progressivo).
3. Per ogni trasferimento: esattamente due registrazioni, coerenti con il trasferimento.
4. Per ogni valuta: somma dei saldi uguale a zero.

I controlli girano in una transazione di sola lettura `REPEATABLE READ`. In PostgreSQL questo livello dà a tutta la transazione una stessa fotografia dei dati: senza, due query successive vedrebbero stati diversi e trasferimenti confermati nel mezzo produrrebbero falsi scostamenti. La riconciliazione è un lavoro in background con limiti di tempo propri, mai una richiesta interattiva.

**Se la riconciliazione fallisce.** Nella v1:

- l'esecuzione termina con stato `FAILED` e l'elenco degli scostamenti (conto o trasferimento, valore atteso, valore trovato);
- la metrica `bankingsim.reconciliation.mismatches` diventa maggiore di zero e l'esito finisce nell'audit;
- non c'è alcuna correzione automatica. L'operatore blocca i conti coinvolti e avvia l'indagine;
- se lo scostamento è tra saldo materializzato e registrazioni, la fonte di verità sono le registrazioni: il saldo si ricalcola con una procedura SQL documentata, eseguita dall'utente proprietario e registrata nell'audit;
- se l'errore sta nelle registrazioni stesse (possibile solo per un difetto che rispetta tutti i vincoli), si corregge con nuovi movimenti, mai modificando quelli esistenti.

## 8. Consistenza e concorrenza

### 8.1 Livello di isolamento

Le transazioni di scrittura usano `READ COMMITTED`, il livello predefinito di PostgreSQL, con lock espliciti dove servono.

In `READ COMMITTED` una `SELECT … FOR UPDATE` che trova la riga bloccata aspetta; quando il lock si libera, **rilegge la versione più recente della riga**. Chi ottiene il lock vede quindi il saldo aggiornato dalla transazione precedente. È la proprietà su cui si regge il controllo dei fondi.

| Alternativa | Perché non è stata scelta |
|---|---|
| `SERIALIZABLE` ovunque, con retry | Corretto ed elegante: il database rileva da solo i conflitti. Ma ogni transazione può fallire con un errore di serializzazione e deve essere ritentabile dall'inizio, e il numero di retry sotto contesa è poco prevedibile. |
| Lock ottimistico (`@Version`) con retry | Adatto quando i conflitti sono rari. Su un conto molto usato quasi tutte le transazioni concorrenti falliscono e riprovano, sprecando lavoro. |
| Solo `UPDATE` condizionale (`… WHERE balance >= :amount`) | Valido per il solo saldo. Qui servono anche progressivo e saldo risultante della registrazione, che richiedono di leggere lo stato del conto. |

Dettagli in [ADR-0005](adr/0005-lock-pessimistico-ordinato.md).

### 8.2 Protocollo di lock sui conti

1. **Prima del lock, solo letture scalari.** Le letture che precedono il lock (risoluzione, proprietà) usano proiezioni, mai entità `Account`, e riguardano solo colonne immutabili.
2. **Chi modifica un conto ne blocca la riga.** Vale per trasferimenti, blocco, sblocco e chiusura.
3. **Chi blocca più conti lo fa in un ordine deterministico**, deciso da un solo comparatore in un solo componente, usato da tutti i percorsi, con un'istruzione distinta per ogni conto. Due transazioni che acquisiscono i lock nello stesso ordine non possono attendersi a vicenda. Attenzione: `java.util.UUID.compareTo` confronta i bit come `long` con segno e ordina diversamente da PostgreSQL. Non è un problema finché l'ordine viene deciso sempre in Java; lo diventerebbe se un percorso ordinasse con `ORDER BY` in SQL.
4. **Lock prima, controlli dopo.** Nessuna decisione su stato mutabile letto prima del lock.
5. **Il lock si acquisisce caricando l'entità**, con una query di repository annotata con il lock pessimistico.
6. **Transazioni brevi.** Tra il lock e il commit ci sono solo operazioni sul database.
7. **Attesa limitata.** Il tempo massimo di attesa di un lock è fissato per la transazione (sezione 10.3 dell'[architettura](SOFTWARE_ARCHITECTURE.md#103-tempi-massimi)); al superamento la richiesta fallisce con `ACCOUNT_BUSY` ed è ritentabile con la stessa chiave.

Se nonostante l'ordinamento PostgreSQL segnala un deadlock (per esempio per un percorso di codice che viola il protocollo), la transazione vittima viene ritentata una sola volta e l'evento viene registrato come errore: indica un difetto da correggere.

### 8.3 Che cosa non richiede lock

- **Letture** di saldo ed estratto: MVCC fornisce una vista coerente senza bloccare chi scrive.
- **Inserimenti indipendenti** (notifiche, movimenti della proiezione, eventi di audit): sono protetti da vincoli di unicità, non da lock.
- **Dati immutabili** (colonne identificative dei conti, trasferimenti, registrazioni).

## 9. Catalogo delle race condition

Per ogni situazione: che cosa andrebbe storto senza protezione, come viene prevenuta e quale test lo dimostra. Le voci rimandate a una questione aperta (`DI-…`) hanno una direzione approvata, da completare prima della milestone indicata nel [registro](DESIGN_ISSUES.md).

| ID | Situazione | Senza protezione | Prevenzione | Test |
|---|---|---|---|---|
| RC-01 | Due bonifici simultanei dallo stesso conto. | Entrambi leggono lo stesso saldo e lo spendono: saldo negativo o aggiornamento perso. | Lock di riga prima della lettura del saldo; `CHECK` sul minimo. | N thread, importi che superano il saldo: riesce solo il numero atteso. |
| RC-02 | A→B e B→A nello stesso istante. | Ciascuna transazione tiene un conto e aspetta l'altro: deadlock. | Lock in ordine deterministico. | Bonifici incrociati in parallelo, molte iterazioni, nessun errore `40P01`. |
| RC-03 | Il conto entra nel persistence context prima del lock. | La query con lock restituisce l'istanza già presente senza ricaricarla: il controllo dei fondi usa un saldo vecchio. | Letture preliminari solo con proiezioni; lock acquisito dalla query di caricamento. | Risoluzione, modifica del saldo da un'altra transazione, lock: il controllo usa il saldo nuovo; il persistence context non contiene `Account` prima del lock. |
| RC-04 | Il client ripete la richiesta dopo un timeout. | Due trasferimenti per una sola intenzione. | Chiave di idempotenza con risposta salvata. | Stessa richiesta due volte in sequenza: un solo trasferimento, corpo identico. |
| RC-05 | Due richieste con la stessa chiave arrivano insieme. | Entrambe superano il controllo "chiave non vista" ed eseguono. | Lock consultivo della chiave: la seconda attende l'esito della prima; chiave primaria come ultima difesa. | 20 richieste identiche in parallelo: un solo trasferimento, 19 replay identici. |
| RC-06 | Un operatore blocca un conto mentre parte un bonifico. | Il bonifico controlla lo stato "attivo" e viene registrato dopo il blocco. | Blocco e bonifico prendono lo stesso lock; lo stato si controlla sotto lock. | Blocco e bonifico in ordine forzato: il bonifico o precede il blocco o è rifiutato. |
| RC-07 | Due operatori stornano lo stesso trasferimento. | Due storni: il denaro torna indietro due volte. | Indice univoco parziale su `reverses_transfer_id`. | Due storni in parallelo: uno riesce, l'altro riceve `TRANSFER_ALREADY_REVERSED`. |
| RC-08 | Due aperture di conto per lo stesso utente con 4 conti. | Entrambe contano 4 e inseriscono: 6 conti. È un caso di *write skew*: nessuna riga in comune viene modificata, quindi nessun lock di riga interviene. | Lock consultivo transazionale sull'utente prima del conteggio. | Aperture parallele: al più 5 conti. |
| RC-09 | Due registrazioni con la stessa email. | Due utenti con la stessa email. | Indice univoco; la violazione diventa `EMAIL_ALREADY_REGISTERED`. | Registrazioni parallele: un solo utente. |
| RC-10 | Due conti ricevono lo stesso numero generato. | Numero di conto duplicato. | Vincolo di unicità; nuova generazione in caso di collisione. | Test con generatore forzato a collidere. |
| RC-11 | Lo stesso refresh token usato due volte insieme (due schede). | Due nuovi token dalla stessa origine, oppure una revoca ingiustificata. | Consumo con `UPDATE` condizionale: vince una sola richiesta. La perdente, entro 10 secondi, riceve `401 REFRESH_TOKEN_ROTATED` senza revoca e senza `Set-Cookie`, e riprova una volta. Coordinamento tra schede: [DI-18](DESIGN_ISSUES.md#di-18--rinnovo-della-sessione-tra-più-schede). | Rinnovi paralleli: un solo nuovo token; famiglia ancora valida; nessun cookie cancellato. |
| RC-12 | Tentativi di accesso falliti in parallelo. | "Leggi, incrementa, scrivi" perde incrementi: il blocco non scatta. | `UPDATE … SET failed_login_count = failed_login_count + 1`, confermato anche se la risposta è `401`. | Tentativi paralleli: il contatore è esatto, letto da una nuova connessione. |
| RC-13 | Lo stesso budget modificato da due schede. | La seconda modifica sovrascrive la prima senza che l'utente lo sappia. | Colonna di versione; la seconda riceve `CONCURRENT_MODIFICATION`. | Due modifiche con la stessa versione. |
| RC-14 | Due creazioni dello stesso budget. | Due budget per la stessa categoria. | Vincolo di unicità. | Creazioni parallele. |
| RC-15 | Due worker (o due istanze) prelevano la stessa consegna. | Il consumatore gira due volte. | Ogni consegna acquisita con `FOR UPDATE SKIP LOCKED` nella stessa transazione che la elabora e la completa ([DI-21](DESIGN_ISSUES.md#di-21--protocollo-del-worker-delloutbox)). | Due worker su una coda piena: ogni consegna elaborata una volta. |
| RC-16 | Il worker si ferma a metà di una consegna. | Effetto applicato ma consegna non marcata (duplicato al riavvio), o il contrario (evento perso). | Effetto e marcatura nella stessa transazione. | Arresto reale del processo dopo l'effetto: nessun effetto residuo, consegna ancora in attesa. |
| RC-17 | Due movimenti concorrenti fanno superare insieme una soglia di budget. | Ciascuna transazione non vede la spesa dell'altra: nessun avviso (oppure due). | Lock sulla riga del budget prima del ricalcolo; chiave primaria di `budget_alert` contro i duplicati ([DI-26](DESIGN_ISSUES.md#di-26--avvisi-di-budget-mancanti)). | Sequenza forzata 70 + 6 + 6 con soglia 80: esattamente un avviso. |
| RC-18 | Un evento viene riconsegnato. | Notifica o movimento duplicati. | Vincoli di unicità su identificativo dell'evento o della registrazione. | Consegna dello stesso evento due volte. |
| RC-19 | Un lavoro pianificato parte su due istanze. | Doppia riconciliazione, pulizie sovrapposte. | Lock consultivo: la seconda istanza rinuncia. | Avvio contemporaneo su due contesti applicativi. |
| RC-20 | Arrivano nuovi movimenti mentre l'utente scorre l'estratto. | Con paginazione a offset: righe duplicate o saltate. | Paginazione per progressivo: "i movimenti con progressivo minore di X" è un insieme stabile. | Inserimenti tra una pagina e l'altra. |
| RC-21 | La riconciliazione legge mentre i trasferimenti vengono confermati. | Falsi scostamenti tra una query e la successiva. | Transazione `REPEATABLE READ` di sola lettura. | Riconciliazione durante un carico di trasferimenti. |
| RC-22 | La ricostruzione della proiezione gira mentre arrivano nuovi eventi. | Movimenti duplicati o mancanti; righe errate che restano. | Ricostruzione con consumatore in pausa, distinta dal backfill ([DI-27](DESIGN_ISSUES.md#di-27--ricostruzione-e-backfill-della-proiezione)). | Riga mancante, errata ed estranea con eventi pendenti: proiezione uguale a quella attesa. |
| RC-23 | Un rinnovo ruota la sessione mentre un'altra richiesta la revoca. | La revoca aggiorna le righe che vede; il successore inserito dopo sfugge e resta valido. | Revoca sulla sola riga della famiglia; il rinnovo legge famiglia e utente con `FOR SHARE` prima di emettere; validità ricontrollata a ogni uso. | Ordine forzato in entrambi i sensi: nessun token valido dopo la revoca confermata. |
| RC-24 | Un accesso è in corso mentre la password cambia o l'utente viene disabilitato. | La verifica Argon2 usa il vecchio hash; la sessione nasce dopo il cambio. | Nella transazione di accesso, `SELECT … FOR SHARE` sull'utente e confronto di hash, versione di sicurezza e stato con quelli verificati. | Cambio password tra verifica e transazione: accesso respinto. |
| RC-25 | Il client verifica un esito incerto mentre la richiesta originale è ancora in elaborazione. | La verifica risponde "non trovato", l'utente rifà il bonifico, poi l'originale viene confermato: due pagamenti. | La verifica tenta il lock consultivo della chiave: se è occupato risponde `IN_PROGRESS`; "non trovato" diventa conclusivo solo dopo la finestra di assestamento (sezione 10.3). | Lock della chiave tenuto dal test: la verifica risponde `IN_PROGRESS`; dopo il commit, `COMPLETED`. |
| RC-26 | Due esecuzioni del seed insieme, o un riavvio a metà. | Fondi iniziali accreditati due volte; la riconciliazione passa, perché anche `WORLD` è addebitato due volte. | Passi idempotenti per chiave naturale, ognuno nella propria transazione e protetto dagli stessi lock delle operazioni ordinarie; deposito iniziale con la precondizione "progressivo del conto uguale a zero", controllata sotto il lock del conto. | Due seed simultanei; arresto dopo ogni passo e ripetizione; totali dei saldi uguali a quelli attesi. |
| RC-27 | Un worker registra il fallimento di una consegna che un altro worker ha già completato. | Una consegna `DONE` torna `PENDING`. | Registrazione del fallimento con `UPDATE` condizionale su stato e tentativi attesi ([DI-21](DESIGN_ISSUES.md#di-21--protocollo-del-worker-delloutbox)). | Worker A fermo dopo il rollback, B completa, A riprende: resta `DONE`. |

**Come si provano.** I test di concorrenza non si affidano solo a partenze simultanee ripetute: forzano l'ordine degli eventi tenendo un lock con la connessione del test e osservando in `pg_stat_activity` che l'altra transazione sia in attesa. In questo modo l'interleaving pericoloso avviene a ogni esecuzione, senza aggiungere ganci al codice di produzione. Dettagli in [ADR-0013](adr/0013-test-con-postgresql-reale.md).

RC-08 merita attenzione perché è il caso meno intuitivo. Un lock di riga protegge righe che esistono; qui la regola riguarda un insieme di righe ("quante ne ha questo utente") e il conflitto nasce da righe che ancora non esistono. Le soluzioni sono: serializzare con un lock su qualcosa che rappresenti l'insieme (scelta fatta, con un lock consultivo), oppure usare `SERIALIZABLE`. Una collisione tra chiavi di lock consultivo di utenti diversi causa solo un'attesa in più, mai un errore.

## 10. Richieste duplicate, retry ed esiti incerti

### 10.1 Semantica dell'idempotenza

La chiave è obbligatoria sulle operazioni che creano trasferimenti o conti. Il client la genera quando l'utente conferma un'intenzione (un UUID casuale, senza alcun contenuto dell'operazione) e la riusa per tutti i tentativi di quella stessa intenzione.

Regole normative:

1. **Ambito.** La chiave vale per la coppia (utente, chiave). La stessa stringa usata da due utenti sono due chiavi diverse.
2. **Finestra.** Il server onora una chiave per **almeno 24 ore** dalla prima esecuzione riuscita. Dopo la scadenza la pulizia può rimuoverla in qualunque momento; finché non è rimossa continua a essere onorata. I client devono contare solo sulle 24 ore.
3. **Che cosa si riproduce.** Solo le esecuzioni **riuscite** (`2xx`). Il replay restituisce lo stesso codice, gli stessi header salvati (oggi `Location`) e **lo stesso corpo, byte per byte**, più l'header `Idempotent-Replayed: true`. `X-Request-Id` e `Date` sono quelli della nuova richiesta.
4. **Che cosa non si riproduce.** Un errore (`4xx` o `5xx`) non consuma la chiave: la stessa chiave riprovata più tardi esegue di nuovo l'operazione, che può riuscire, per esempio dopo un accredito.
5. **Corrispondenza.** L'impronta è lo SHA-256 della forma canonica del comando, calcolata dopo l'applicazione dei valori predefiniti: operazione, conto ordinante, numero del beneficiario normalizzato, importo in unità minori, valuta, causale, categoria. Due JSON equivalenti con spazi o ordine diversi sono la stessa richiesta. Stessa chiave con impronta o operazione diversa: `422 IDEMPOTENCY_KEY_REUSED`.
6. **Concorrenza.** Una richiesta con una chiave in elaborazione attende l'esito della prima; oltre il tempo massimo di attesa riceve `409 IDEMPOTENCY_IN_PROGRESS`.

| Situazione | Risposta |
|---|---|
| Prima richiesta con questa chiave. | Esecuzione normale. |
| Stessa chiave e impronta, esecuzione precedente riuscita. | Risposta salvata, identica, con `Idempotent-Replayed: true`. |
| Stessa chiave, impronta o operazione diversa. | `422 IDEMPOTENCY_KEY_REUSED`. |
| Stessa chiave, esecuzione precedente in corso. | Attesa; oltre il limite `409 IDEMPOTENCY_IN_PROGRESS` con `Retry-After`. |
| Stessa chiave, esecuzione precedente fallita. | Nuova esecuzione. |
| Chiave assente o malformata. | `400 IDEMPOTENCY_KEY_MISSING`. |
| Chiave scaduta ma non ancora rimossa. | Come una chiave valida. |
| Chiave già rimossa dalla pulizia. | Nuova esecuzione. |

### 10.2 Meccanismo

- Il servizio applicativo, dentro la transazione dell'operazione, acquisisce il **lock consultivo transazionale** derivato dalla coppia (utente, chiave) con `pg_advisory_xact_lock`. Il lock si libera da solo al commit o al rollback.
- Ottenuto il lock, nessun'altra transazione con la stessa chiave è in corso. Se esiste una riga confermata, si confronta l'impronta e si restituisce la risposta salvata; altrimenti si inserisce la riga. La chiave primaria resta l'ultima difesa.
- Al termine dell'operazione il servizio serializza la risposta e la salva nella riga (passo 8 della sezione 6.3). Il controller invia **sempre** il corpo salvato, anche alla prima esecuzione: così prima risposta e replay sono identici per costruzione, non per coincidenza della serializzazione.
- Una collisione tra lock consultivi di chiavi diverse produce solo un'attesa in più o, nella verifica, un `IN_PROGRESS` prudente. Non produce mai un effetto doppio.

L'idempotenza vive nel servizio applicativo e non in un filtro HTTP: un filtro gira fuori dalla transazione aperta dal servizio, quindi chiave ed effetto finirebbero in transazioni diverse. Dettagli in [ADR-0006](adr/0006-idempotenza.md).

### 10.3 Verifica di un esito incerto

`GET /idempotency-keys/{key}` permette al client di sapere che cosa è successo a un'operazione senza ripeterla. Il server:

1. apre una transazione di sola lettura e tenta il lock consultivo della chiave, attendendo al più 2 secondi;
2. se non lo ottiene, risponde **`IN_PROGRESS`**: una richiesta con quella chiave è in elaborazione;
3. se lo ottiene e trova la riga, risponde **`COMPLETED`** con la risposta salvata;
4. se lo ottiene e non trova la riga, risponde **`404 IDEMPOTENCY_KEY_NOT_FOUND`**: in questo momento non esiste un'esecuzione riuscita né in corso.

**Quando "non trovato" è conclusivo.** Una richiesta può essere ancora in viaggio verso il server quando il client la verifica. Il tempo massimo lato server (circa 7 secondi) e i timeout del proxy (sezione 10.3 dell'[architettura](SOFTWARE_ARCHITECTURE.md#103-tempi-massimi)) limitano questo intervallo. Il client considera quindi "non trovato" conclusivo solo dopo una **finestra di assestamento di 60 secondi** dall'invio originale, cioè ben oltre il tempo massimo in cui una richiesta già inviata può ancora essere eseguita. Prima di allora "non trovato" significa "non ancora osservabile".

Il comportamento del client per ogni esito è normato nella [specifica API](API_SPECIFICATION.md#8-idempotenza-ed-esiti-incerti).

### 10.4 Politiche di retry

| Chi | Quando ritenta | Come |
|---|---|---|
| Frontend, operazioni con chiave, nella stessa pagina | Errore di rete, timeout, `503`, `409 IDEMPOTENCY_IN_PROGRESS`. | Stessa chiave, al più 3 tentativi, attesa crescente con variazione casuale. Poi passa allo stato "esito da verificare". |
| Frontend, dopo un ricaricamento | Mai in automatico. | Solo verifica dell'esito; una nuova esecuzione richiede una nuova conferma dell'utente. |
| Frontend, letture | Errore di rete, `5xx`. | Politica predefinita di TanStack Query. |
| Frontend, altri errori `4xx` | Mai. | L'errore viene mostrato all'utente. |
| Backend, transazione vittima di deadlock | Una sola volta. | Il retry avvolge la transazione dall'esterno: ritentare dall'interno di una transazione già fallita non è possibile. |
| Worker dell'outbox | A ogni errore del consumatore. | Attesa `min(2^tentativi secondi, 5 minuti)` con variazione casuale; dopo 10 tentativi la consegna passa a `DEAD`. |

Il backend non ritenta mai da solo gli errori di business né il superamento dei tempi massimi: restituisce l'errore e lascia la decisione al client, che ha la chiave di idempotenza per farlo senza rischi.

### 10.5 Limiti dichiarati

- La garanzia è "al più un'esecuzione riuscita per chiave, entro la finestra". Oltre le 24 ore la protezione dipende da quando la pulizia rimuove la chiave: il client non deve riusare chiavi né affidarsi alla verifica oltre quel limite.
- Il meccanismo funziona perché l'intera operazione è una transazione sul database. Un'operazione con effetti esterni (una chiamata a un altro sistema) richiederebbe di registrare la chiave prima e l'esito dopo, con uno stato intermedio da gestire.
- La verifica non può distinguere "mai arrivata" da "ancora in viaggio" prima della finestra di assestamento: per questo, entro quella finestra, non autorizza nuove esecuzioni.

## 11. Cicli di vita

**Conto**

| Da | A | Chi | Condizione |
|---|---|---|---|
| — | `ACTIVE` | Cliente | Apertura; meno di 5 conti. |
| `ACTIVE` | `FROZEN` | Operatore | Motivazione obbligatoria. |
| `FROZEN` | `ACTIVE` | Operatore | Motivazione obbligatoria. |
| `ACTIVE` | `CLOSED` | Cliente (fuori dalla v1) | Saldo zero. Stato finale. |

Su un conto `FROZEN` restano possibili le operazioni dell'operatore (deposito, prelievo, storno): servono proprio a sistemare le situazioni che hanno portato al blocco. Per questo il blocco di un conto **non** protegge dalle azioni di un operatore il cui accesso è stato revocato: la protezione per quel caso è in [DI-19](DESIGN_ISSUES.md#di-19--verifica-corrente-delle-autorizzazioni).

**Utente.** `ACTIVE` ⇄ `DISABLED`, a opera dell'amministratore. Il blocco temporaneo per tentativi falliti non è uno stato: è la presenza di `locked_until` nel futuro. Ogni cambio di password, di stato o di ruoli incrementa `security_version`. Un utente non viene mai cancellato.

**Famiglia di sessione.** Attiva → revocata (uscita, riuso rilevato, intervento dell'amministratore) oppure superata (versione di sicurezza dell'utente cambiata) oppure scaduta (30 giorni). Uno stato diverso da "attiva" è definitivo.

**Refresh token.** Valido → consumato (rinnovo) oppure scaduto. Un token consumato presentato di nuovo entro 10 secondi è una collisione tollerata; oltre, è un riuso e revoca la famiglia.

**Consegna dell'outbox.** `PENDING` → `DONE`; `PENDING` → `PENDING` con tentativo in più; dopo 10 tentativi `DEAD`; da `DEAD` a `PENDING` solo con retry manuale dell'amministratore.

## 12. Tempo e fusi orari

- Ogni istante è salvato come `timestamptz` e trattato in Java come `Instant`, in UTC.
- L'ora corrente viene da un `Clock` iniettato, mai da chiamate statiche: i test controllano il tempo.
- `posted_at` è assegnato dall'applicazione. L'ordine dei movimenti di un conto non dipende dagli orologi delle istanze: lo stabilisce `account_seq`.
- Le regole che dipendono dal calendario (mese di un budget, giorno contabile di un movimento) usano un fuso di riferimento configurato, `Europe/Rome`. Un movimento delle 23:30 UTC del 31 ottobre appartiene a novembre.
- Il simulatore può registrare trasferimenti con `posted_at` nel passato, per costruire uno storico. È una possibilità dell'API interna del ledger, non esposta via REST, ed è ammessa solo su conti senza movimenti e in ordine cronologico, così progressivo e data restano allineati.
- Le finestre lato client (assestamento, 23 ore) si misurano con l'orologio del browser, sia per l'inizio sia per la fine: la differenza non dipende dallo scarto tra orologio del client e del server.

## 13. Conservazione dei dati

| Dato | Conservazione | Pulizia |
|---|---|---|
| Trasferimenti, registrazioni, audit | Illimitata. | Nessuna. |
| Chiavi di idempotenza con risposta salvata | Almeno 24 ore. | Lavoro pianificato, solo dopo `expires_at`. |
| Operazioni da verificare nel browser | Al più 23 ore, poi solo rimando all'estratto. | Il client stesso. |
| Eventi e consegne `DONE` | 7 giorni. | Lavoro pianificato. |
| Consegne `DEAD` | Finché non vengono gestite. | Manuale. |
| Famiglie di sessione e refresh token scaduti, revocati o superati | 30 giorni dopo la fine. | Lavoro pianificato. |
| Notifiche | Illimitata nella v1. | Nessuna. |
| Proiezione analytics | Ricostruibile dal ledger in ogni momento. | Ricostruzione su richiesta. |

## 14. Punti da decidere con le misure o durante l'implementazione

Questi punti restano aperti di proposito: deciderli ora significherebbe indovinare.

| Punto | Come e quando si decide |
|---|---|
| Meccanismo che impone il limite di durata della transazione (`SET LOCAL` di `statement_timeout`, `lock_timeout`, `transaction_timeout`, oppure il timeout di `@Transactional`). | Test in M1. |
| Forma esatta del lock emesso da Hibernate (`FOR UPDATE` o `FOR NO KEY UPDATE`). | Osservazione del SQL generato in M1. |
| Ordine degli `INSERT` di Hibernate rispetto alla chiave esterna non differita da `ledger_entry` a `transfer`. | Test in M1; se serve, chiave esterna differibile. |
| Generatore di UUID versione 7 (supporto di Hibernate o utilità interna). | Verifica in M1. |
| Indice aggiuntivo su `ledger_entry (account_id, posted_at)` o per direzione, per l'estratto filtrato. | Piani di esecuzione con distribuzioni sbilanciate in M10 ([DI-30](DESIGN_ISSUES.md#di-30--prestazioni-dellestratto-filtrato)). |
| Tabella di riepilogo mensile per l'analytics. | Tempi delle query di andamento su 24 mesi sul dataset di volume. |
| Costo del trigger differito con caricamenti massivi. | Misura in M10. |
| Partizionamento di `ledger_entry`. | Solo se le misure mostrano un degrado; le implicazioni sui vincoli di unicità vanno valutate allora. |
| Dimensione del pool di connessioni, limiti di concorrenza e tempi massimi. | Esperimenti di carico ([DI-23](DESIGN_ISSUES.md#di-23--contesa-sul-pool-e-limiti-di-concorrenza)). |

## 15. Eventi

Gli eventi interni viaggiano nell'outbox ([ADR-0007](adr/0007-transactional-outbox.md)). Il payload di un evento è un contratto tra il modulo che lo pubblica e i moduli che lo consumano ([DI-22](DESIGN_ISSUES.md#di-22--contratto-degli-eventi-interni)).

**Regole di evoluzione.**

- Dentro una versione sono ammesse solo aggiunte compatibili (un nuovo campo facoltativo).
- Una modifica incompatibile (un campo rimosso, rinominato o con un altro significato) pubblica una **nuova versione** accanto alla precedente, finché esistono consumatori della vecchia.
- I consumatori ignorano i campi che non conoscono.
- Un evento porta identificativi e importi, **non nomi**: i dati personali restano in `identity`.
- Non c'è garanzia di ordine tra eventi.

### 15.1 `TransferPosted`, versione 1

Pubblicato dal ledger nella transazione che registra un trasferimento (`PostingService.write`). Classe: `io.github.gurmilansdev.bankingsim.ledger.TransferPosted`, API pubblica del modulo. `aggregate_type` = `TRANSFER`, `aggregate_id` = identificativo del trasferimento.

```json
{
  "transferId": "0191f3a4-2c3d-7e5f-9a01-b2c3d4e5f607",
  "type": "TRANSFER",
  "source": { "accountId": "0191f3a2-…", "ownerUserId": "0191f3a1-…" },
  "destination": { "accountId": "0191f3a3-…", "ownerUserId": "0191f3a0-…" },
  "amountMinor": 2500,
  "currency": "EUR",
  "category": "DINING",
  "description": "Cena di sabato",
  "reversesTransferId": null,
  "postedAt": "2026-11-17T08:30:00.123Z",
  "channel": "WEB",
  "initiatedByUserId": "0191f3a1-…",
  "entries": [
    { "entryId": 1042, "accountId": "0191f3a2-…", "direction": "DEBIT", "accountSeq": 12 },
    { "entryId": 1043, "accountId": "0191f3a3-…", "direction": "CREDIT", "accountSeq": 4 }
  ]
}
```

| Campo | Note |
|---|---|
| `type` | `TRANSFER`, `DEPOSIT`, `WITHDRAWAL`, `REVERSAL`. |
| `source`, `destination` | Conto addebitato e conto accreditato. `ownerUserId` è `null` per un conto di sistema. Un trasferimento con lo stesso intestatario ai due lati è un giroconto. |
| `amountMinor` | Unità minori della valuta, sempre positivo. |
| `category`, `description` | Facoltativi. |
| `reversesTransferId` | Per uno storno, il trasferimento stornato; altrimenti `null`. |
| `postedAt` | Istante in UTC, ISO-8601. |
| `initiatedByUserId` | Chi ha disposto l'operazione; `null` per un'azione di sistema. |
| `entries` | Le due registrazioni: identificativo (unico nel ledger), conto, direzione, progressivo sul conto. |

Il JSON di questa versione è fissato da un test, `LedgerEventsIT.aPostedTransferPublishesExactlyTheJsonOfVersionOne`: una modifica che lo rompe richiede una nuova versione.
