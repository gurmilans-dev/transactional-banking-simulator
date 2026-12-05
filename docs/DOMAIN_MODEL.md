# Transactional Banking Simulator — Domain Model

> **Status:** draft 1.1 · Revised after the independent review of Phase 0.
>
> **Related documents:** [Requirements](PRODUCT_REQUIREMENTS.md) · [Architecture](SOFTWARE_ARCHITECTURE.md) · [API specification](API_SPECIFICATION.md) · [Implementation plan](IMPLEMENTATION_PLAN.md) · [Design issues](DESIGN_ISSUES.md) · [ADRs](adr/README.md)

## 1. Domain language

The following terms have a single meaning in code, API and documents.

| Term | Identifier | Meaning |
|---|---|---|
| Account | `Account` | A container of money in a single currency, with a balance and a sequence of movements. |
| Customer account | `type = CUSTOMER` | An account held by a user. It cannot drop below the minimum balance. |
| System account | `type = SYSTEM` | An account without a holder that represents what lies outside the bank. It can go negative without limit. |
| Outside world | `system_code = WORLD` | The system account deposits come from and withdrawals go to. It does not receive transfers from customers. |
| Counterparty | `system_code = CP:<name>` | A system account that simulates an external party: employer, supermarket, landlord. |
| Transfer | `Transfer` | An accounting fact that has already happened: an amount has passed from one account to another. Immutable. |
| Entry | `LedgerEntry` | The effect of a transfer on an account. Every transfer generates two. Immutable. |
| Movement | — | The entry as seen by the account holder in the statement. |
| Debit | `DEBIT` | An entry that decreases the account's balance. |
| Credit | `CREDIT` | An entry that increases the account's balance. |
| Payer, payee | `source`, `destination` | The debited account and the credited account. |
| Own-account transfer | — | A transfer between two accounts of the same user. |
| Reversal | `type = REVERSAL` | A new transfer, equal and opposite, that cancels the effects of another. |
| Idempotency key | `Idempotency-Key` | A random identifier chosen by the client for an intention; repeating it does not repeat the effect. |
| Saved response | — | Status code, relevant headers and body of the first successful response of an operation, kept together with the key. |
| Uncertain outcome | — | A situation in which the client does not know whether a sensitive operation happened (lost response, timeout, closed page). |
| Session family | `RefreshTokenFamily` | The session born from a sign-in: it contains the chain of refresh tokens and is revoked as a single unit. |
| Security version | `security_version` | A counter on the user that changes with password, status or roles and makes previous sessions unusable. |
| Event | `outbox_event` | A domain fact recorded to be delivered to other modules. |
| Delivery | `outbox_delivery` | The processing of an event by a consumer. |
| Projection | `analytics.movement` | A derived copy of the movements, optimised for analysis and rebuildable. |

**Sign convention.** The balance is expressed from the holder's point of view, as in a bank statement: a credit increases it, a debit decreases it. The bank's asset/liability accounting convention is not used.

## 2. Entities and responsibilities

### 2.1 Module `identity`

| Entity | Responsibility |
|---|---|
| `User` | A person's identity: email, password hash, name, status, roles. Keeps the count of failed sign-in attempts and the security version. |
| `RefreshTokenFamily` | A session. Born at sign-in with the user's security version at that moment, expires after 30 days, is revoked by updating a single row. |
| `RefreshToken` | A link in a family's chain. Valid only once: renewing the session consumes it and creates its successor. |

### 2.2 Module `ledger`

| Entity | Responsibility |
|---|---|
| `Account` | Holds balance, minimum balance, status and movement counter. It is the only place where a balance changes, through the `debit` and `credit` operations, which apply the invariants. For system accounts it says whether they can receive transfers from customers. |
| `Transfer` | Records who moved how much, from where to where, why and when. It has no status: if it exists, it happened. |
| `LedgerEntry` | Records the effect on an account: direction, amount, sequence number within the account and resulting balance. |
| `ReconciliationRun` | The outcome of a check of the accounting invariants. |

`Transfer` has no `PENDING` status. What has yet to happen (a scheduled transfer, a request awaiting approval) would be a different entity, which produces a `Transfer` when it happens. This choice keeps the ledger simple: it contains only facts.

### 2.3 Module `platform`

| Entity | Responsibility |
|---|---|
| `IdempotencyRecord` | Associates an idempotency key with the saved response of the first successful execution and with the request's fingerprint. |
| `OutboxEvent` | A domain event with its payload. |
| `OutboxDelivery` | The state of the delivery of an event to a consumer: attempts, next attempt, last error. |

### 2.4 Modules `analytics`, `notifications`, `audit`

| Entity | Responsibility |
|---|---|
| `Movement` (analytics) | A movement as seen by a user: booking date, direction, amount, category, counterparty, own-account flag. |
| `Budget` | A user's monthly spending limit for a category. |
| `BudgetAlert` | Remembers that a threshold of a budget has already been reported in a given month. |
| `Notification` | An in-app message for a user, with a read status. |
| `AuditEvent` | Who did what, on which resource, with which outcome. |

## 3. Relationships and cardinality

```mermaid
erDiagram
    APP_USER ||--o{ USER_ROLE : "has"
    APP_USER ||--o{ REFRESH_TOKEN_FAMILY : "has"
    REFRESH_TOKEN_FAMILY ||--|{ REFRESH_TOKEN : "contains"
    APP_USER ||..o{ ACCOUNT : "holder of"
    ACCOUNT ||--o{ LEDGER_ENTRY : "records"
    TRANSFER ||--|{ LEDGER_ENTRY : "generates (exactly 2)"
    ACCOUNT ||--o{ TRANSFER : "payer"
    ACCOUNT ||--o{ TRANSFER : "payee"
    TRANSFER |o--o| TRANSFER : "reverses"
    OUTBOX_EVENT ||--o{ OUTBOX_DELIVERY : "delivered through"
    LEDGER_ENTRY ||..o| MOVEMENT : "projected into"
    APP_USER ||..o{ BUDGET : "defines"
    BUDGET ||--o{ BUDGET_ALERT : "has reported"
    APP_USER ||..o{ NOTIFICATION : "receives"
```

The dashed lines are references between different schemas: they exist in the model, but **have no foreign key** (section 4).

| Relationship | Cardinality | Notes |
|---|---|---|
| User → session families | 1 to many | One for every sign-in still valid or kept. |
| Family → refresh tokens | 1 to 1..many | A chain; at most one link not consumed. |
| User → accounts | 1 to 0..5 | System accounts have no holder. Reference without a foreign key. |
| Transfer → entries | 1 to exactly 2 | One debit and one credit. Verified by the database at commit. |
| Account → entries | 1 to many | Ordered by `account_seq`, without gaps. |
| Transfer → reversal | 1 to 0..1 | A reversal cannot be reversed. |
| Event → deliveries | 1 to 0..n | One for every consumer registered at the time of publication. |
| Entry → analytics movement | 1 to 0..1 | Only entries on customer accounts are projected. Reference without a foreign key. |

## 4. Logical database schema

Every module owns a schema. The types are PostgreSQL's. The final migration scripts are written during implementation; this section fixes their content.

**Identifiers.**

- Resources exposed by the API (users, accounts, transfers, notifications, budgets, events): version 7 `uuid`s, generated by the application. They are time-ordered, so inserts land at the end of the index instead of at random points, and they cannot be enumerated like a sequence.
- High-volume internal rows (`ledger_entry`, `outbox_delivery`, `audit_event`): `bigint` from a sequence. They are more compact, and for `ledger_entry` the use of a sequence (not an identity column) lets Hibernate batch the inserts.

**References between schemas.** No foreign key crosses schemas. A reference to another module's data (the holder of an account, the recipient of a notification, the user of a budget) is an identifier without a constraint: the module that writes it takes it from the authenticated user or from an event. Users are never deleted, so a reference does not become orphaned by deletion. This rule keeps every schema owned by a single module and allows the schemas to be created in any order. A test verifies that no foreign keys exist between schemas.

### 4.1 Schema `identity`

**`app_user`** (the name `user` is reserved in PostgreSQL)

| Column | Type | Constraints and notes |
|---|---|---|
| `id` | `uuid` | Primary key. |
| `email` | `varchar(254)` | Mandatory. Stored in lower case. Unique index on `lower(email)`. |
| `password_hash` | `varchar(255)` | Mandatory. Format `{argon2}…`. |
| `full_name` | `varchar(120)` | Mandatory. A single field: first name and surname cannot be told apart with certainty, so the masking of [DI-33](DESIGN_ISSUES.md#di-33--account-holders-name-in-the-ledger-responses) is a convention (first word, initial of the last). Structured fields are a possible evolution. |
| `status` | `varchar(16)` | `ACTIVE` or `DISABLED`. |
| `failed_login_count` | `integer` | Default 0, not negative. |
| `locked_until` | `timestamptz` | Null if not locked. |
| `security_version` | `bigint` | Default 0. Incremented at every change of password, status or roles. |
| `created_at`, `updated_at` | `timestamptz` | Mandatory. |

**`user_role`**: `user_id` (foreign key to `app_user`), `role` (`CUSTOMER`, `OPERATOR`, `ADMIN`). Composite primary key.

**`refresh_token_family`**

| Column | Type | Constraints and notes |
|---|---|---|
| `id` | `uuid` | Primary key. |
| `user_id` | `uuid` | Foreign key to `app_user`. Indexed. |
| `security_version` | `bigint` | The user's version at sign-in. The family is valid only as long as it matches the current one. |
| `created_at` | `timestamptz` | Moment of sign-in. |
| `expires_at` | `timestamptz` | Absolute expiry: 30 days from sign-in. |
| `revoked_at`, `revoked_reason` | `timestamptz`, `varchar(32)` | `LOGOUT`, `REUSE_DETECTED`, `ADMIN`. |

**`refresh_token`**

| Column | Type | Constraints and notes |
|---|---|---|
| `id` | `uuid` | Primary key. |
| `family_id` | `uuid` | Foreign key to `refresh_token_family`. Indexed. |
| `token_hash` | `char(64)` | SHA-256 in hexadecimal. Unique. |
| `issued_at` | `timestamptz` | Issue. |
| `expires_at` | `timestamptz` | Expiry for inactivity: 7 days from issue. |
| `consumed_at` | `timestamptz` | Set when the token is used for a renewal. |

**When a refresh token is valid.** All the conditions together: the token exists and is not consumed; it has not expired; its family is neither revoked nor expired; the family's security version matches the user's current one; the user is active. It follows that **revoking does not require touching the tokens**: it is enough to update the family's row (sign-out, reuse) or increment the user's version (password change, disabling, role change). A successor created while the revocation is in progress is born in an already revoked family or with an outdated version, so it is unusable.

The refresh token is a random value of 256 bits: it does not need a slow hash as passwords do, because it cannot be guessed. SHA-256 also allows looking it up by equality.

### 4.2 Schema `ledger`

**`account`**

| Column | Type | Constraints and notes |
|---|---|---|
| `id` | `uuid` | Primary key. |
| `account_number` | `varchar(16)` | Mandatory, unique. Format in section 4.6. |
| `type` | `varchar(16)` | `CUSTOMER` or `SYSTEM`. |
| `owner_user_id` | `uuid` | Holder. Reference without a foreign key (schema `identity`). Indexed. Null for system accounts. |
| `system_code` | `varchar(64)` | Unique. Null for customer accounts. |
| `product` | `varchar(16)` | `CHECKING` or `SAVINGS`. Null for system accounts. |
| `display_name` | `varchar(120)` | Mandatory. |
| `currency` | `char(3)` | ISO 4217 code. |
| `accepts_customer_transfers` | `boolean` | The account can be the payee of a transfer ordered by a customer. Always true for customer accounts; true for counterparties; false for `WORLD`. |
| `balance_minor` | `bigint` | Balance in minor units. Default 0. |
| `min_balance_minor` | `bigint` | Minimum balance. Null means "no limit" and is allowed only for system accounts. |
| `entry_seq` | `bigint` | Number of the last entry. Default 0. |
| `status` | `varchar(16)` | `ACTIVE`, `FROZEN`, `CLOSED`. |
| `opened_at`, `closed_at` | `timestamptz` | `closed_at` null until the account is closed. |

Constraints:

- Uniqueness of `(id, currency)`, which serves as the target of the composite foreign keys of `transfer` and `ledger_entry`.
- `CHECK`: a customer account has a holder, a product and a minimum balance, a null `system_code` and `accepts_customer_transfers` true; a system account has a `system_code` and no holder.
- `CHECK (min_balance_minor IS NULL OR balance_minor >= min_balance_minor)`.
- `CHECK (status <> 'CLOSED' OR balance_minor = 0)`.
- `CHECK (entry_seq >= 0)`.

**Immutable columns.** The application user can update only `balance_minor`, `entry_seq`, `status` and `closed_at` (column privileges). All the other columns, including currency, holder, number and `accepts_customer_transfers`, do not change after insertion. In the JPA entities they are marked `updatable = false`, because otherwise Hibernate would include unchanged columns in the `UPDATE` and the database would reject it. This is what makes it safe to read these columns without a lock (section 6.3).

**`transfer`**

| Column | Type | Constraints and notes |
|---|---|---|
| `id` | `uuid` | Primary key. |
| `type` | `varchar(16)` | `TRANSFER`, `DEPOSIT`, `WITHDRAWAL`, `REVERSAL`. |
| `source_account_id` | `uuid` | With `currency`: composite foreign key to `account (id, currency)`. |
| `destination_account_id` | `uuid` | With `currency`: composite foreign key to `account (id, currency)`. |
| `amount_minor` | `bigint` | Strictly positive. |
| `currency` | `char(3)` | Mandatory. Because of the two composite foreign keys it matches the currency of both accounts. |
| `description` | `varchar(140)` | Description, optional. |
| `category` | `varchar(24)` | Declared category, optional. |
| `channel` | `varchar(16)` | `WEB`, `OPERATOR`, `SIMULATOR`. |
| `initiated_by_user_id` | `uuid` | Who ordered the operation. Reference without a foreign key. Null for the simulator. |
| `reverses_transfer_id` | `uuid` | Foreign key to `transfer`. Partial unique index on non-null values. |
| `posted_at` | `timestamptz` | Moment of posting. |

`CHECK` constraints: `source_account_id <> destination_account_id`; `amount_minor > 0`; `reverses_transfer_id` is set if and only if `type = 'REVERSAL'`.

There are no indexes on `source_account_id` and `destination_account_id`: lookups by account go through `ledger_entry`. Every extra index on a high-volume table slows down writes.

**Deferred double-entry check.** A *constraint trigger* `transfer_balanced`, defined `AFTER INSERT ON ledger.transfer … DEFERRABLE INITIALLY DEFERRED`, runs **at the commit** of the transaction that inserted the transfer. It verifies that the transfer has exactly two entries:

- a `DEBIT` on the payer's account;
- a `CREDIT` on the payee's account;
- both with the transfer's amount and currency.

If the check fails, the commit fails and the whole transaction is rolled back. Because the check happens at commit, the order of the `INSERT`s inside the transaction does not matter. After the commit no entry can be added (uniqueness per direction), modified or deleted (privileges), so the pair stays valid forever.

**`ledger_entry`**

| Column | Type | Constraints and notes |
|---|---|---|
| `id` | `bigint` | Primary key, from a sequence. |
| `transfer_id` | `uuid` | Foreign key to `transfer`. |
| `account_id` | `uuid` | With `currency`: composite foreign key to `account (id, currency)`. |
| `account_seq` | `bigint` | Sequence number of the entry within the account, from 1, without gaps. |
| `direction` | `varchar(6)` | `DEBIT` or `CREDIT`. |
| `amount_minor` | `bigint` | Strictly positive. |
| `currency` | `char(3)` | Equal to the account's currency (composite foreign key) and to the transfer's (trigger). |
| `balance_after_minor` | `bigint` | The account's balance after this entry. |
| `posted_at` | `timestamptz` | Equal to the transfer's. |

Uniqueness constraints:

- `(account_id, account_seq)`: defines the total order of an account's movements and is the index that serves the statement.
- `(transfer_id, direction)`: a transfer has at most one debit and at most one credit.

**`reconciliation_run`**: `id`, `started_at`, `finished_at`, `status` (`RUNNING`, `PASSED`, `FAILED`), `accounts_checked`, `mismatch_count`, `details` (`jsonb`), `triggered_by`.

### 4.3 Schema `platform`

**`idempotency_record`**

| Column | Type | Constraints and notes |
|---|---|---|
| `user_id` | `uuid` | Part of the primary key. Keys are unique per user. Reference without a foreign key. |
| `idempotency_key` | `varchar(64)` | Part of the primary key. |
| `operation` | `varchar(64)` | For example `transfers.create`. |
| `request_hash` | `char(64)` | SHA-256 of the request in canonical form. |
| `resource_type`, `resource_id` | `varchar(32)`, `uuid` | The resource created. |
| `response_status` | `smallint` | HTTP status code of the first response. |
| `response_headers` | `jsonb` | Only the headers relevant to the client, chosen from a closed list; today only `Location`. |
| `response_body` | `text` | The exact body sent the first time. Text and not `jsonb`, because `jsonb` reorders keys and would lose byte-for-byte identity. |
| `created_at` | `timestamptz` | Moment of the first execution. |
| `expires_at` | `timestamptz` | `created_at` + 24 hours. Index for the cleanup. |

A row of this table **visible to other transactions always represents a successful, committed operation**: it is written in the same transaction as the effect, which rolls it back if it fails. No saved "in progress" state exists; an execution in progress is recognised by the key's advisory lock (section 10).

**`outbox_event`**: `id` (`uuid`), `event_type`, `schema_version`, `aggregate_type`, `aggregate_id`, `payload` (`jsonb`), `occurred_at`, `request_id`.

**`outbox_delivery`**

| Column | Type | Constraints and notes |
|---|---|---|
| `id` | `bigint` | Primary key, from a sequence. |
| `event_id` | `uuid` | Foreign key to `outbox_event`. |
| `handler` | `varchar(64)` | Stable name of the consumer. Unique together with `event_id`. |
| `status` | `varchar(8)` | `PENDING`, `DONE`, `DEAD`. |
| `attempts` | `integer` | Failed attempts. |
| `next_attempt_at` | `timestamptz` | Not before this instant. |
| `last_error` | `text` | Last error, truncated. |
| `processed_at` | `timestamptz` | Moment of completion. |

Partial index on `next_attempt_at` limited to `PENDING` rows: it stays small even when completed deliveries pile up. The worker protocol is in [DI-21](DESIGN_ISSUES.md#di-21--outbox-worker-protocol), to be closed before M6.

### 4.4 Schemas `analytics`, `notifications`, `audit`

**`analytics.movement`** (migration `V7`): `entry_id` (`bigint`, primary key, equal to the entry's identifier), `user_id`, `account_id`, `transfer_id`, `direction`, `amount_minor` (negative for a reversal), `currency`, `category`, `internal` (`boolean`, true for own-account transfers), `booked_at` (`timestamptz`), `booked_on` (`date`, the day in the reference time zone). Indexes on `(user_id, booked_on)` and `transfer_id`. No foreign keys. Compared with the initial design, `counterparty_name` is missing: the projection contains no names, which stay in `identity` (DI-33). The application can delete its rows: it is derived, rebuildable data.

**`analytics.budget`**: `id`, `user_id`, `category`, `currency`, `monthly_limit_minor` (positive), `created_at`, `updated_at`, `version` (optimistic lock). Unique on `(user_id, category, currency)`.

**`analytics.budget_alert`**: primary key `(budget_id, period_month, threshold_pct)`, plus `created_at`.

**`notifications.notification`**: `id`, `user_id` (reference without a foreign key), `type`, `title`, `body`, `data` (`jsonb`), `source_event_id`, `created_at`, `read_at`. Unique on `(source_event_id, user_id, type)`. Index on `(user_id, id)`; partial index on `user_id` for unread ones.

**`audit.audit_event`**: `id` (`bigint`), `occurred_at`, `actor_user_id` (null for anonymous or system actions), `actor_roles`, `action`, `target_type`, `target_id`, `outcome` (`SUCCESS`, `FAILURE`), `request_id`, `ip`, `user_agent`, `details` (`jsonb`). Indexes on `(actor_user_id, id)` and `(target_type, target_id, id)`. No foreign keys: the audit must not depend on other tables.

### 4.5 Summary of integrity constraints

| Type | Where | Purpose |
|---|---|---|
| Primary and unique key | Every table | Identity; uniqueness of email, account number, token hash, idempotency key. |
| Simple foreign key | Only within the same schema | No entry without a transfer; no token without a family. |
| Composite foreign key | `transfer` and `ledger_entry` to `account (id, currency)` | Currency of transfer, entries and accounts always consistent. |
| `CHECK` | `account`, `transfer`, `ledger_entry`, status columns | Minimum balance, positive amounts, different accounts, shape of the accounts, allowed values. |
| Deferred constraint trigger | `transfer` | Exactly one debit on the payer and one credit on the payee, with the transfer's amount and currency. |
| Composite uniqueness | `ledger_entry`, `outbox_delivery`, `notification`, `budget` | Order of movements; at most one delivery, one notification and one budget per key. |
| Partial unique index | `transfer.reverses_transfer_id` | At most one reversal per transfer. |
| Table privileges | `ledger_entry`, `transfer`, `audit_event` | Append-only: no `UPDATE` or `DELETE` from the application. |
| Column privileges | `account` | Only balance, sequence number, status and closure can be modified. |

General rule: **an invariant that the database can express is expressed in the database**. The application code checks it first, to give an understandable error; the constraint remains as the last line of defence against programming errors and concurrent access. Section 7 says, invariant by invariant, who guarantees it.

### 4.6 Account number

A fictitious 16-character format: `FB` + 2 check digits + 12 digits. The check digits are computed with the mod 97 algorithm used by IBANs (ISO 7064). The `FB` prefix is not a country code: a simulator number cannot be mistaken for a real IBAN.

The check digits allow recognising a typing error before querying the database, both in the front end and in the backend.

## 5. Amounts and currencies

**Representation.**

- In the database: `bigint` in minor units of the currency (cents for the euro), always accompanied by the `currency` column.
- In the domain: value object `Money(amountMinor, currency)`. It is the only type through which the code handles money; there are no "bare" `long`s or `BigDecimal`s representing amounts.
- In the API: object `{ "amount": "125.50", "currency": "EUR" }` with the amount as a decimal string.

**Rules.**

1. **Never floating point.** `double` and `float` appear nowhere on the path of money, not even in the front end.
2. **Additions and subtractions only between amounts of the same currency**, with overflow checks (`Math.addExact`).
3. **No rounding on input.** An amount with more decimals than the currency has (for example `10.005` in euros) is refused. The conversion from string uses `BigDecimal` with mode `UNNECESSARY`, which raises an error instead of rounding.
4. **A transfer has a strictly positive amount**, not above the maximum per operation (configurable; initial value 1,000,000.00).
5. **One currency per account, the same currency for the two accounts of a transfer.** Consistency is enforced by the composite foreign keys. In v1 only the euro is enabled, but every amount carries its currency: adding a second currency does not require changing the schema.
6. **No division of money in v1.** There is no interest and no split fee. When they are needed, the split will have to be done with an allocation algorithm that distributes the remainders, not by rounding each share.
7. **Percentages and averages exist only for reading** (analytics). They are computed in SQL as `numeric`, rounded for display and never enter the ledger.

**Why integers and not `NUMERIC` with `BigDecimal`.** Both are exact. Integers make a whole class of errors impossible: different scales (`1.0` and `1.00` are different `BigDecimal`s for `equals`), implicit rounding, excess decimals. The cost is the conversion at the edges, concentrated in `Money`. Details in [ADR-0004](adr/0004-importi-in-unita-minori.md).

## 6. Model of financial transactions

### 6.1 Double entry

Every transfer produces two entries of the same amount: a debit on the payer's account and a credit on the payee's account.

Example: Alice (balance €100.00) transfers €30.00 to Bob (balance €50.00).

| Account | `account_seq` | Direction | Amount | Balance after |
|---|---|---|---|---|
| Alice | 8 | `DEBIT` | 3000 | 7000 |
| Bob | 3 | `CREDIT` | 3000 | 8000 |

Example: an operator records a deposit of €500.00 on Alice's account. The payer is the `WORLD` system account, whose balance becomes more negative.

| Account | Direction | Amount | Balance after |
|---|---|---|---|
| `WORLD` | `DEBIT` | 50000 | −50000 |
| Alice | `CREDIT` | 50000 | 57000 |

The central property follows: **the sum of the balances of all accounts, per currency, is always zero**. The negative balance of the system accounts is exactly the money held in the customers' accounts.

| Type | Payer | Payee | Who orders it |
|---|---|---|---|
| `TRANSFER` | The user's customer account | Another active account with `accepts_customer_transfers`: a customer account or a counterparty | Customer, simulator |
| `DEPOSIT` | `WORLD` | Customer account | Operator, simulator |
| `WITHDRAWAL` | Customer account | `WORLD` | Operator |
| `REVERSAL` | The payee of the original | The payer of the original | Operator |

`WORLD` does not receive transfers from customers: money leaves the bank only through a withdrawal recorded by an operator.

### 6.2 Materialised balance and running balance

The current balance sits on the account row (`balance_minor`) and is updated in the same transaction that inserts the entries. Computing it every time by summing the entries would have a cost that grows with the history.

Every entry also carries its own `account_seq` and the resulting balance (`balance_after_minor`). They are well-defined values because an account's entries are written under the account's lock, so one at a time. Three advantages follow:

- The statement shows the balance after every movement without computation.
- Pagination uses `account_seq`, which is stable and unambiguous.
- The reconciliation can verify the whole chain of balances.

### 6.3 Posting a transfer

All the steps happen in a single `READ COMMITTED` transaction, opened by the application service.

1. **Validation** of the command: positive amount within the limits, enabled currency, different accounts, payee account number with correct check digits.
2. **Idempotency key.** The service acquires the transactional advisory lock of the pair (user, key). If a committed row already exists for that key, it compares the fingerprint and returns the saved response (or `422` if the fingerprint differs) without going further. Otherwise it inserts the row; the primary key remains the last line of defence (section 10).
3. **Resolution with scalar reads.** The payer's account is looked up among the user's and the payee by number, with **projections** (identifier, holder, type, currency, `accepts_customer_transfers`), never loading the `Account` entity. These columns are immutable (section 4.2), so reading them without a lock is safe. If the payee does not accept transfers from customers, the request is rejected here.
4. **Lock** of the two `account` rows, in a deterministic order, with two separate statements. The query that acquires the lock is the one that loads the entity.
5. **Checks under the lock**, on the state just read: both accounts usable (status), sufficient funds (`balance − amount ≥ min_balance`).
6. **Write**: one `transfer` row; for each account, increment of `entry_seq`, update of the balance and insertion of a `ledger_entry` row with sequence number and resulting balance.
7. **Audit** of the action and **event** `TransferPosted` in the outbox, with one delivery per consumer (added in M5 and M6).
8. **Saved response**: the service serialises the response (status code, `Location`, body) and writes it in the idempotency row. The controller will send exactly those bytes.
9. **Commit.** PostgreSQL runs the deferred trigger `transfer_balanced`: if the pair of entries is not correct, the commit fails.

If any step fails, the transaction is rolled back entirely: no balance changed, no entry, no event, no idempotency key.

**Why this order.**

- The idempotency key comes before the locks on the accounts: two identical requests queue up on the key and the second does not occupy the accounts.
- Step 3 uses projections because, if the `Account` entity entered the persistence context before the lock, the query of step 4 would return the instance already present **without reloading its state**: the row would be locked, but the funds check would use the balance read earlier.
- The checks that depend on mutable state (account status, balance) come after the lock: doing them earlier would mean deciding on data that can change an instant later.
- A trigger violation at commit indicates a defect in the service, not a user error: it produces `500 INTERNAL_ERROR` and an error in the log.

### 6.4 Reversal

A reversal creates a new `REVERSAL` transfer with payer and payee inverted and the same amount, linked to the original by `reverses_transfer_id`. The original is not touched. A reversal can fail for insufficient funds, if the payee has already spent the money. A reversal cannot itself be reversed. How the reversal enters the analytics is in [DI-28](DESIGN_ISSUES.md#di-28--reversals-in-the-analytics).

## 7. Domain invariants

For every invariant the table says who guarantees it:

- the **database**, that is it holds even if the application code is defective;
- the **service**, that is the application code, which for many invariants also gives the understandable error;
- **detection**, that is who notices if it is violated.

| ID | Invariant | Database | Service | Detection |
|---|---|---|---|---|
| INV-01 | Every transfer has exactly one `DEBIT` on the payer and one `CREDIT` on the payee, with the transfer's amount and currency. | Deferred trigger; uniqueness of `(transfer_id, direction)`; append-only. | Posting engine, the only write point. | Trigger test; reconciliation (check 3). |
| INV-02 | For every currency, the sum of the balances of all accounts is zero. | — | Consequence of INV-01 and INV-03. | Reconciliation (check 4). |
| INV-03 | An account's balance equals the sum of the credits minus the sum of the debits. | — | Balance and entries written in the same transaction, under the lock. | Reconciliation (check 1), also after every concurrency test. |
| INV-04 | The balance of an account with a minimum balance never drops below that minimum. | `CHECK`. | Check under the lock. | Double-spending test (RC-01). |
| INV-05 | An account's sequence numbers are 1, 2, 3… without gaps or duplicates, and every resulting balance is the previous one plus or minus the amount. | Uniqueness of `(account_id, account_seq)`: no duplicates. | Writing under the lock: no gaps, correct chain. | Reconciliation (check 2). |
| INV-06 | Transfers and entries are never modified or deleted. | Table privileges. | — | Privilege tests. |
| INV-07 | Payer and payee are different accounts in the transfer's currency. | `CHECK`; composite foreign keys. | Validation. | Engine and schema tests. |
| INV-08 | The amount of transfers and entries is strictly positive. | `CHECK`. | Validation. | Engine test. |
| INV-09 | A `CLOSED` account has a zero balance and receives no more entries. A `FROZEN` account does not take part in transfers ordered by customers. | `CHECK` on the balance of closed accounts. | Status check under the lock. | Concurrent blocking test (RC-06). |
| INV-10 | A transfer is reversed at most once. | Partial unique index. | — | Parallel reversals (RC-07). |
| INV-11 | A user's idempotency key corresponds to at most one successful execution. | Primary key; same transaction as the effect. | Advisory lock on the key; fingerprint comparison. | 20 parallel requests (RC-05). |
| INV-12 | A customer account has a holder and a minimum balance; a system account has a code and no holder. | `CHECK`. | — | Schema test. |
| INV-13 | A user has at most 5 customer accounts. | — | Advisory lock per user, then a count. | Parallel openings (RC-08). |
| INV-14 | A user's email is unique regardless of case. | Unique index on `lower(email)`. | Translation of the error. | Parallel sign-ups (RC-09). |
| INV-15 | A refresh token is consumed at most once. | Atomic conditional `UPDATE`. | — | Parallel renewals (RC-11). |
| INV-16 | Audit events are never modified or deleted. | Table privileges. | — | Privilege tests. |
| INV-17 | An event exists in the outbox if and only if the business transaction has been committed. | Atomicity of the transaction. | Publication only inside an active transaction. | Test with a forced rollback. |
| INV-18 | The payee of a transfer ordered by a customer accepts transfers from customers (`WORLD` excluded). | — | Check at step 3 on an immutable column. | Engine test. |
| INV-19 | An account's currency, holder, number and type do not change after creation. | Column privileges. | `updatable = false` in the entities. | Privilege tests. |
| INV-20 | A session that is revoked, expired or with an outdated security version is not renewed, not even with concurrent requests. | Conditional `UPDATE`; row locks on family and user. | Validity rule of section 4.1. | RC-23, RC-24. |
| INV-21 | Within the retention window, the response to a repeated request matches byte for byte the first successful response. | Row saved in the same transaction. | The controller always sends the saved body. | Replay tests. |

### 7.1 Who guarantees what

**The database guarantees** the structure of double entry (INV-01), the consistency of currencies (INV-07), positive amounts (INV-08), the minimum balance (INV-04), the absence of duplicate sequence numbers (part of INV-05), the immutability of transfers, entries, audit and identifying account columns (INV-06, INV-16, INV-19), the single reversal (INV-10), the uniqueness of keys, emails and tokens (INV-11, INV-14, INV-15). They hold even if the application code is defective.

**The application service is responsible** for the materialised balance (INV-03), gap-free sequence numbers and the chain of balances (part of INV-05), the status of accounts (INV-09), the limit of accounts per user (INV-13), the rule on payees (INV-18), the validity of sessions (INV-20), the saved response (INV-21).

**The reconciliation detects** violations of INV-02, INV-03 and INV-05, and re-checks INV-01 as a second line of defence.

**What none of the three detects.** A transfer correct in form but wrong in intent, for example a payee badly chosen by the code, respects every constraint and passes the reconciliation. Only the service tests cover it.

### 7.2 Reconciliation

The reconciliation runs four checks:

1. For every account: `balance_minor` equal to the signed sum of its entries.
2. For every account: `entry_seq` and `balance_minor` equal to the sequence number and balance of the last entry; a consistent chain of balances (window function on the sequence number).
3. For every transfer: exactly two entries, consistent with the transfer.
4. For every currency: sum of the balances equal to zero.

The checks run in a read-only `REPEATABLE READ` transaction. In PostgreSQL this level gives the whole transaction the same snapshot of the data: without it, two successive queries would see different states and transfers committed in between would produce false discrepancies. The reconciliation is a background job with its own time limits, never an interactive request.

**If the reconciliation fails.** In v1:

- the run ends with status `FAILED` and the list of discrepancies (account or transfer, expected value, value found);
- the metric `bankingsim.reconciliation.mismatches` becomes greater than zero and the outcome ends up in the audit;
- there is no automatic correction. The operator blocks the accounts involved and starts the investigation;
- if the discrepancy is between the materialised balance and the entries, the source of truth is the entries: the balance is recomputed with a documented SQL procedure, run by the owner user and recorded in the audit;
- if the error is in the entries themselves (possible only for a defect that respects every constraint), it is corrected with new movements, never by modifying the existing ones.

## 8. Consistency and concurrency

### 8.1 Isolation level

Write transactions use `READ COMMITTED`, PostgreSQL's default level, with explicit locks where needed.

In `READ COMMITTED` a `SELECT … FOR UPDATE` that finds the row locked waits; when the lock is released, it **re-reads the most recent version of the row**. Whoever obtains the lock therefore sees the balance updated by the previous transaction. It is the property on which the funds check rests.

| Alternative | Why it was not chosen |
|---|---|
| `SERIALIZABLE` everywhere, with retries | Correct and elegant: the database detects conflicts by itself. But every transaction can fail with a serialisation error and must be retryable from the start, and the number of retries under contention is hard to predict. |
| Optimistic locking (`@Version`) with retries | Suitable when conflicts are rare. On a heavily used account almost every concurrent transaction fails and retries, wasting work. |
| Conditional `UPDATE` only (`… WHERE balance >= :amount`) | Valid for the balance alone. Here the entry's sequence number and resulting balance are needed too, which require reading the account's state. |

Details in [ADR-0005](adr/0005-lock-pessimistico-ordinato.md).

### 8.2 Locking protocol for accounts

1. **Before the lock, only scalar reads.** The reads that precede the lock (resolution, ownership) use projections, never `Account` entities, and involve only immutable columns.
2. **Whoever modifies an account locks its row.** This applies to transfers, freezing, unfreezing and closure.
3. **Whoever locks more than one account does so in a deterministic order**, decided by a single comparator in a single component, used by every path, with a separate statement for each account. Two transactions that acquire the locks in the same order cannot wait for each other. Note: `java.util.UUID.compareTo` compares the bits as signed `long`s and orders differently from PostgreSQL. This is not a problem as long as the order is always decided in Java; it would become one if a path ordered with `ORDER BY` in SQL.
4. **Lock first, checks after.** No decision on mutable state read before the lock.
5. **The lock is acquired by loading the entity**, with a repository query annotated with the pessimistic lock.
6. **Short transactions.** Between the lock and the commit there are only database operations.
7. **Bounded wait.** The maximum wait for a lock is set for the transaction (section 10.3 of the [architecture](SOFTWARE_ARCHITECTURE.md#103-timeouts)); when it is exceeded, the request fails with `ACCOUNT_BUSY` and can be retried with the same key.

If PostgreSQL reports a deadlock despite the ordering (for example because of a code path that violates the protocol), the victim transaction is retried once only and the event is logged as an error: it indicates a defect to fix.

### 8.3 What does not require a lock

- **Reads** of balance and statement: MVCC provides a consistent view without blocking writers.
- **Independent inserts** (notifications, projection movements, audit events): they are protected by unique constraints, not by locks.
- **Immutable data** (identifying account columns, transfers, entries).

## 9. Race condition catalogue

For each situation: what would go wrong without protection, how it is prevented and which test demonstrates it. The entries that refer to an open issue (`DI-…`) have an approved direction, to be completed before the milestone indicated in the [register](DESIGN_ISSUES.md).

| ID | Situation | Without protection | Prevention | Test |
|---|---|---|---|---|
| RC-01 | Two simultaneous transfers from the same account. | Both read the same balance and spend it: negative balance or lost update. | Row lock before reading the balance; `CHECK` on the minimum. | N threads, amounts exceeding the balance: only the expected number succeeds. |
| RC-02 | A→B and B→A at the same instant. | Each transaction holds one account and waits for the other: deadlock. | Locks in a deterministic order. | Crossed transfers in parallel, many iterations, no `40P01` error. |
| RC-03 | The account enters the persistence context before the lock. | The locking query returns the instance already present without reloading it: the funds check uses a stale balance. | Preliminary reads only with projections; lock acquired by the loading query. | Resolution, balance changed by another transaction, lock: the check uses the new balance; the persistence context contains no `Account` before the lock. |
| RC-04 | The client repeats the request after a timeout. | Two transfers for a single intention. | Idempotency key with saved response. | Same request twice in sequence: a single transfer, identical body. |
| RC-05 | Two requests with the same key arrive together. | Both pass the "key not seen" check and execute. | Advisory lock on the key: the second waits for the outcome of the first; primary key as the last line of defence. | 20 identical requests in parallel: a single transfer, 19 identical replays. |
| RC-06 | An operator freezes an account while a transfer starts. | The transfer checks the "active" status and is posted after the freeze. | Freeze and transfer take the same lock; the status is checked under the lock. | Freeze and transfer in a forced order: the transfer either precedes the freeze or is rejected. |
| RC-07 | Two operators reverse the same transfer. | Two reversals: the money goes back twice. | Partial unique index on `reverses_transfer_id`. | Two reversals in parallel: one succeeds, the other gets `TRANSFER_ALREADY_REVERSED`. |
| RC-08 | Two account openings for the same user with 4 accounts. | Both count 4 and insert: 6 accounts. It is a case of *write skew*: no common row is modified, so no row lock comes into play. | Transactional advisory lock on the user before the count. | Parallel openings: at most 5 accounts. |
| RC-09 | Two sign-ups with the same email. | Two users with the same email. | Unique index; the violation becomes `EMAIL_ALREADY_REGISTERED`. | Parallel sign-ups: a single user. |
| RC-10 | Two accounts receive the same generated number. | Duplicate account number. | Unique constraint; new generation on collision. | Test with a generator forced to collide. |
| RC-11 | The same refresh token used twice at once (two tabs). | Two new tokens from the same origin, or an unjustified revocation. | Consumption with a conditional `UPDATE`: only one request wins. The loser, within 10 seconds, gets `401 REFRESH_TOKEN_ROTATED` without revocation and without `Set-Cookie`, and retries once. Coordination between tabs: [DI-18](DESIGN_ISSUES.md#di-18--session-renewal-across-several-tabs). | Parallel renewals: a single new token; family still valid; no cookie cleared. |
| RC-12 | Failed login attempts in parallel. | "Read, increment, write" loses increments: the lockout does not trigger. | `UPDATE … SET failed_login_count = failed_login_count + 1`, committed even if the response is `401`. | Parallel attempts: the counter is exact, read from a new connection. |
| RC-13 | The same budget modified from two tabs. | The second change overwrites the first without the user knowing. | Version column; the second gets `CONCURRENT_MODIFICATION`. | Two changes with the same version. |
| RC-14 | Two creations of the same budget. | Two budgets for the same category. | Unique constraint. | Parallel creations. |
| RC-15 | Two workers (or two instances) pick up the same delivery. | The consumer runs twice. | Each delivery acquired with `FOR UPDATE SKIP LOCKED` in the same transaction that processes and completes it ([DI-21](DESIGN_ISSUES.md#di-21--outbox-worker-protocol)). | Two workers on a full queue: each delivery processed once. |
| RC-16 | The worker stops halfway through a delivery. | Effect applied but delivery not marked (duplicate on restart), or the opposite (event lost). | Effect and marking in the same transaction. | Real process stop after the effect: no residual effect, delivery still pending. |
| RC-17 | Two concurrent movements cross a budget threshold together. | Each transaction does not see the other's spending: no alert (or two). | Lock on the budget row before the recomputation; primary key of `budget_alert` against duplicates ([DI-26](DESIGN_ISSUES.md#di-26--missing-budget-alerts)). | Forced sequence 70 + 6 + 6 with threshold 80: exactly one alert. |
| RC-18 | An event is delivered again. | Duplicate notification or movement. | Unique constraints on the event or entry identifier. | Delivery of the same event twice. |
| RC-19 | A scheduled job starts on two instances. | Double reconciliation, overlapping cleanups. | Advisory lock: the second instance gives up. | Simultaneous start on two application contexts. |
| RC-20 | New movements arrive while the user scrolls the statement. | With offset pagination: duplicated or skipped rows. | Pagination by sequence number: "the movements with sequence number lower than X" is a stable set. | Inserts between one page and the next. |
| RC-21 | The reconciliation reads while transfers are being committed. | False discrepancies between one query and the next. | Read-only `REPEATABLE READ` transaction. | Reconciliation during a load of transfers. |
| RC-22 | The projection rebuild runs while new events arrive. | Duplicated or missing movements; wrong rows that remain. | Rebuild with the consumer paused, separate from the backfill ([DI-27](DESIGN_ISSUES.md#di-27--rebuild-and-backfill-of-the-projection)). | Missing, wrong and extraneous rows with pending events: projection equal to the expected one. |
| RC-23 | A renewal rotates the session while another request revokes it. | The revocation updates the rows it sees; the successor inserted afterwards escapes and stays valid. | Revocation on the family row only; the renewal reads family and user with `FOR SHARE` before issuing; validity re-checked at every use. | Forced order in both directions: no valid token after the committed revocation. |
| RC-24 | A login is in progress while the password changes or the user is disabled. | The Argon2 verification uses the old hash; the session is created after the change. | In the login transaction, `SELECT … FOR SHARE` on the user and comparison of hash, security version and status with those verified. | Password change between verification and transaction: login rejected. |
| RC-25 | The client checks an uncertain outcome while the original request is still being processed. | The check answers "not found", the user repeats the transfer, then the original is committed: two payments. | The check tries the key's advisory lock: if it is taken it answers `IN_PROGRESS`; "not found" becomes conclusive only after the settling window (section 10.3). | Key lock held by the test: the check answers `IN_PROGRESS`; after the commit, `COMPLETED`. |
| RC-26 | Two runs of the seed at once, or a restart halfway. | Initial funds credited twice; the reconciliation passes, because `WORLD` is also debited twice. | Steps idempotent by natural key, each in its own transaction and protected by the same locks as ordinary operations; initial deposit with the precondition "account sequence number equal to zero", checked under the account's lock. | Two simultaneous seeds; stop after each step and repeat; balance totals equal to the expected ones. |
| RC-27 | A worker records the failure of a delivery that another worker has already completed. | A `DONE` delivery goes back to `PENDING`. | Failure recorded with a conditional `UPDATE` on the expected status and attempts ([DI-21](DESIGN_ISSUES.md#di-21--outbox-worker-protocol)). | Worker A stopped after the rollback, B completes, A resumes: it stays `DONE`. |

**How they are proven.** The concurrency tests do not rely only on repeated simultaneous starts: they force the order of events by holding a lock with the test's connection and observing in `pg_stat_activity` that the other transaction is waiting. This way the dangerous interleaving happens on every run, without adding hooks to the production code. Details in [ADR-0013](adr/0013-test-con-postgresql-reale.md).

RC-08 deserves attention because it is the least intuitive case. A row lock protects rows that exist; here the rule concerns a set of rows ("how many this user has") and the conflict comes from rows that do not exist yet. The solutions are: serialise with a lock on something that represents the set (the choice made, with an advisory lock), or use `SERIALIZABLE`. A collision between advisory lock keys of different users causes only an extra wait, never an error.

## 10. Duplicate requests, retries and uncertain outcomes

### 10.1 Idempotency semantics

The key is mandatory on the operations that create transfers or accounts. The client generates it when the user confirms an intention (a random UUID, without any content of the operation) and reuses it for all the attempts of that same intention.

Normative rules:

1. **Scope.** The key applies to the pair (user, key). The same string used by two users is two different keys.
2. **Window.** The server honours a key for **at least 24 hours** from the first successful execution. After expiry the cleanup can remove it at any time; until it is removed it keeps being honoured. Clients must rely only on the 24 hours.
3. **What is replayed.** Only **successful** executions (`2xx`). The replay returns the same status code, the same saved headers (today `Location`) and **the same body, byte for byte**, plus the header `Idempotent-Replayed: true`. `X-Request-Id` and `Date` are those of the new request.
4. **What is not replayed.** An error (`4xx` or `5xx`) does not consume the key: the same key retried later executes the operation again, which may succeed, for example after a credit.
5. **Matching.** The fingerprint is the SHA-256 of the canonical form of the command, computed after applying the default values: operation, payer account, normalised payee number, amount in minor units, currency, description, category. Two equivalent JSON documents with different whitespace or order are the same request. Same key with a different fingerprint or operation: `422 IDEMPOTENCY_KEY_REUSED`.
6. **Concurrency.** A request with a key being processed waits for the outcome of the first; beyond the maximum wait it gets `409 IDEMPOTENCY_IN_PROGRESS`.

| Situation | Response |
|---|---|
| First request with this key. | Normal execution. |
| Same key and fingerprint, previous execution succeeded. | Saved response, identical, with `Idempotent-Replayed: true`. |
| Same key, different fingerprint or operation. | `422 IDEMPOTENCY_KEY_REUSED`. |
| Same key, previous execution in progress. | Wait; beyond the limit `409 IDEMPOTENCY_IN_PROGRESS` with `Retry-After`. |
| Same key, previous execution failed. | New execution. |
| Key missing or malformed. | `400 IDEMPOTENCY_KEY_MISSING`. |
| Key expired but not yet removed. | Like a valid key. |
| Key already removed by the cleanup. | New execution. |

### 10.2 Mechanism

- The application service, inside the operation's transaction, acquires the **transactional advisory lock** derived from the pair (user, key) with `pg_advisory_xact_lock`. The lock is released by itself at commit or rollback.
- Once the lock is obtained, no other transaction with the same key is in progress. If a committed row exists, the fingerprint is compared and the saved response is returned; otherwise the row is inserted. The primary key remains the last line of defence.
- At the end of the operation the service serialises the response and saves it in the row (step 8 of section 6.3). The controller **always** sends the saved body, even on the first execution: this way first response and replay are identical by construction, not by a coincidence of serialisation.
- A collision between advisory locks of different keys produces only an extra wait or, in the check, a cautious `IN_PROGRESS`. It never produces a double effect.

Idempotency lives in the application service and not in an HTTP filter: a filter runs outside the transaction opened by the service, so key and effect would end up in different transactions. Details in [ADR-0006](adr/0006-idempotenza.md).

### 10.3 Checking an uncertain outcome

`GET /idempotency-keys/{key}` lets the client know what happened to an operation without repeating it. The server:

1. opens a read-only transaction and tries the key's advisory lock, waiting at most 2 seconds;
2. if it does not obtain it, answers **`IN_PROGRESS`**: a request with that key is being processed;
3. if it obtains it and finds the row, answers **`COMPLETED`** with the saved response;
4. if it obtains it and does not find the row, answers **`404 IDEMPOTENCY_KEY_NOT_FOUND`**: at this moment there is neither a successful nor an in-progress execution.

**When "not found" is conclusive.** A request can still be on its way to the server when the client checks it. The server-side maximum time (about 7 seconds) and the proxy timeouts (section 10.3 of the [architecture](SOFTWARE_ARCHITECTURE.md#103-timeouts)) bound this interval. The client therefore considers "not found" conclusive only after a **settling window of 60 seconds** from the original submission, that is well beyond the maximum time in which a request already sent can still be executed. Before then, "not found" means "not yet observable".

The client's behaviour for each outcome is specified in the [API specification](API_SPECIFICATION.md#8-idempotency-and-uncertain-outcomes).

### 10.4 Retry policies

| Who | When it retries | How |
|---|---|---|
| Front end, operations with a key, on the same page | Network error, timeout, `503`, `409 IDEMPOTENCY_IN_PROGRESS`. | Same key, at most 3 attempts, increasing wait with random jitter. Then it moves to the "outcome to be checked" state. |
| Front end, after a reload | Never automatically. | Only the outcome check; a new execution requires a new confirmation from the user. |
| Front end, reads | Network error, `5xx`. | Default TanStack Query policy. |
| Front end, other `4xx` errors | Never. | The error is shown to the user. |
| Backend, deadlock victim transaction | Once only. | The retry wraps the transaction from the outside: retrying from inside a transaction that has already failed is not possible. |
| Outbox worker | On every consumer error. | Wait `min(2^attempts seconds, 5 minutes)` with random jitter; after 10 attempts the delivery moves to `DEAD`. |

The backend never retries business errors or exceeded time limits on its own: it returns the error and leaves the decision to the client, which has the idempotency key to do it safely.

### 10.5 Stated limits

- The guarantee is "at most one successful execution per key, within the window". Beyond 24 hours the protection depends on when the cleanup removes the key: the client must not reuse keys or rely on the check beyond that limit.
- The mechanism works because the whole operation is a database transaction. An operation with external effects (a call to another system) would require recording the key before and the outcome after, with an intermediate state to manage.
- Before the settling window, the check cannot distinguish "never arrived" from "still on its way": for this reason, within that window, it does not authorise new executions.

## 11. Lifecycles

**Account**

| From | To | Who | Condition |
|---|---|---|---|
| — | `ACTIVE` | Customer | Opening; fewer than 5 accounts. |
| `ACTIVE` | `FROZEN` | Operator | Reason required. |
| `FROZEN` | `ACTIVE` | Operator | Reason required. |
| `ACTIVE` | `CLOSED` | Customer (outside v1) | Zero balance. Final state. |

On a `FROZEN` account the operator's operations (deposit, withdrawal, reversal) remain possible: they serve precisely to fix the situations that led to the freeze. For this reason freezing an account does **not** protect against the actions of an operator whose access has been revoked: the protection for that case is in [DI-19](DESIGN_ISSUES.md#di-19--current-check-of-authorisations).

**User.** `ACTIVE` ⇄ `DISABLED`, by the administrator. The temporary lockout for failed attempts is not a state: it is the presence of `locked_until` in the future. Every change of password, status or roles increments `security_version`. A user is never deleted.

**Session family.** Active → revoked (logout, detected reuse, administrator intervention) or superseded (user's security version changed) or expired (30 days). A state other than "active" is final.

**Refresh token.** Valid → consumed (renewal) or expired. A consumed token presented again within 10 seconds is a tolerated collision; beyond that, it is a reuse and revokes the family.

**Outbox delivery.** `PENDING` → `DONE`; `PENDING` → `PENDING` with one more attempt; after 10 attempts `DEAD`; from `DEAD` to `PENDING` only with a manual retry by the administrator.

## 12. Time and time zones

- Every instant is stored as `timestamptz` and handled in Java as `Instant`, in UTC.
- The current time comes from an injected `Clock`, never from static calls: the tests control time.
- `posted_at` is assigned by the application. The order of an account's movements does not depend on the instances' clocks: it is set by `account_seq`.
- The rules that depend on the calendar (month of a budget, booking day of a movement) use a configured reference time zone, `Europe/Rome`. A movement at 23:30 UTC on 31 October belongs to November.
- The simulator can post transfers with `posted_at` in the past, to build a history. It is a capability of the ledger's internal API, not exposed over REST, and is allowed only on accounts without movements and in chronological order, so that sequence number and date stay aligned.
- Client-side windows (settling, 23 hours) are measured with the browser's clock, both for the start and for the end: the difference does not depend on the skew between client and server clocks.

## 13. Data retention

| Data | Retention | Cleanup |
|---|---|---|
| Transfers, entries, audit | Unlimited. | None. |
| Idempotency keys with saved response | At least 24 hours. | Scheduled job, only after `expires_at`. |
| Operations to be checked in the browser | At most 23 hours, then only a pointer to the statement. | The client itself. |
| `DONE` events and deliveries | 7 days. | Scheduled job. |
| `DEAD` deliveries | Until they are handled. | Manual. |
| Expired, revoked or superseded session families and refresh tokens | 30 days after the end. | Scheduled job. |
| Notifications | Unlimited in v1. | None. |
| Analytics projection | Rebuildable from the ledger at any time. | Rebuild on request. |

## 14. Points to decide with measurements or during implementation

These points are left open on purpose: deciding them now would mean guessing.

| Point | How and when it is decided |
|---|---|
| Mechanism that enforces the transaction duration limit (`SET LOCAL` of `statement_timeout`, `lock_timeout`, `transaction_timeout`, or the `@Transactional` timeout). | Test in M1. |
| Exact form of the lock issued by Hibernate (`FOR UPDATE` or `FOR NO KEY UPDATE`). | Observation of the generated SQL in M1. |
| Order of Hibernate's `INSERT`s with respect to the non-deferred foreign key from `ledger_entry` to `transfer`. | Test in M1; if needed, a deferrable foreign key. |
| UUID version 7 generator (Hibernate support or internal utility). | Check in M1. |
| Additional index on `ledger_entry (account_id, posted_at)` or by direction, for the filtered statement. | Execution plans with skewed distributions in M10 ([DI-30](DESIGN_ISSUES.md#di-30--performance-of-the-filtered-statement)). |
| Monthly summary table for analytics. | Times of the trend queries over 24 months on the volume dataset. |
| Cost of the deferred trigger with bulk loads. | Measurement in M10. |
| Partitioning of `ledger_entry`. | Only if the measurements show a degradation; the implications for unique constraints are to be assessed then. |
| Size of the connection pool, concurrency limits and maximum times. | Load experiments ([DI-23](DESIGN_ISSUES.md#di-23--pool-contention-and-concurrency-limits)). |

## 15. Events

Internal events travel through the outbox ([ADR-0007](adr/0007-transactional-outbox.md)). The payload of an event is a contract between the module that publishes it and the modules that consume it ([DI-22](DESIGN_ISSUES.md#di-22--contract-of-internal-events)).

**Evolution rules.**

- Within a version only compatible additions are allowed (a new optional field).
- An incompatible change (a field removed, renamed or with a different meaning) publishes a **new version** alongside the previous one, as long as consumers of the old one exist.
- Consumers ignore the fields they do not know.
- An event carries identifiers and amounts, **not names**: personal data stays in `identity`.
- There is no ordering guarantee between events.

### 15.1 `TransferPosted`, version 1

Published by the ledger in the transaction that posts a transfer (`PostingService.write`). Class: `io.github.gurmilansdev.bankingsim.ledger.TransferPosted`, public API of the module. `aggregate_type` = `TRANSFER`, `aggregate_id` = identifier of the transfer.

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

| Field | Notes |
|---|---|
| `type` | `TRANSFER`, `DEPOSIT`, `WITHDRAWAL`, `REVERSAL`. |
| `source`, `destination` | Account debited and account credited. `ownerUserId` is `null` for a system account. A transfer with the same holder on both sides is an own-account transfer. |
| `amountMinor` | Minor units of the currency, always positive. |
| `category`, `description` | Optional. |
| `reversesTransferId` | For a reversal, the reversed transfer; otherwise `null`. |
| `postedAt` | Instant in UTC, ISO-8601. |
| `initiatedByUserId` | Who ordered the operation; `null` for a system action. |
| `entries` | The two entries: identifier (unique in the ledger), account, direction, sequence number on the account. |

The JSON of this version is fixed by a test, `LedgerEventsIT.aPostedTransferPublishesExactlyTheJsonOfVersionOne`: a change that breaks it requires a new version.
