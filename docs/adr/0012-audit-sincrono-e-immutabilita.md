# ADR-0012 — Synchronous audit, immutability enforced by the database

- **Status:** Accepted
- **Date:** November 2026
- **Revision:** after the independent review of Phase 0 (see "Revisions")

## Context

Business and security actions must leave a reliable trail: who, what, on which resource, with which outcome, when. Two properties matter:

- **completeness:** a committed action always has its audit record, and a success record never exists for a rolled-back action;
- **integrity:** records cannot be modified or deleted, not even by an error in the application code.

Negative outcomes must be recorded too: failed or denied sign-in, sensitive operation rejected, attempt to read someone else's data. Some of these have no committed business transaction; others do change state (a failed attempt increments a counter, a reuse revokes a session).

## Decision

1. **Positive outcomes:** the audit record is written synchronously **in the same transaction** as the action, through the API of the `audit` module, which requires an active transaction (propagation `MANDATORY`).
2. **Negative outcomes of business operations** (transfer rejected, reversal refused): recorded **after the rollback**, in a separate transaction, by the layer that invokes the use case. `REQUIRES_NEW` is not used inside the failing transaction, because it would suspend a transaction holding locks and a connection and open another one.
3. **Negative outcomes that change state** (failed sign-in attempt, lockout, revocation for reuse): the use case returns a result instead of throwing an exception, and **commits in the same transaction** the security change and its audit record ([ADR-0008](0008-autenticazione-jwt-refresh-rotation.md)).
4. **Access denied by the security chain** (`401`, `403`): recorded by the Spring Security handlers, in a transaction of their own.
5. **Access masked as `404`:** on reads of accounts and transfers by identifier, every `404` produces a `RESOURCE_NOT_FOUND_OR_DENIED` record, with the same work in both cases, so the response time does not reveal whether the resource exists ([DI-20](../DESIGN_ISSUES.md#di-20--audit-of-access-masked-as-404), M5).
6. **Immutability:** the application's database user has only `SELECT` and `INSERT` on the audit table.
7. **Independence:** no foreign keys to other tables; the event keeps the identifiers and details it needs.

Validation errors are not recorded: they would produce noise without investigative value.

## Alternatives considered

| Alternative | Reason for rejection |
|---|---|
| Audit through the outbox | Also atomic, but delayed, and negative outcomes would need a different path anyway. Inserting a row is cheap: there is no reason to make it asynchronous. |
| Audit as log lines | Logs serve technical diagnosis: they cannot be queried by actor and resource, and their retention is not guaranteed. |
| Audit through database triggers | Complete and independent of the code, but the database knows neither the actor nor the request identifier without contrived context passing. |
| Envers (Hibernate entity history) | Records how rows change, not which actions were performed and why. |
| Immutability through code discipline only | A defect or a wrong query could alter the trail. |
| No audit of `404`s | Would leave without a trail precisely the cross-access attempts, which the API turns into `404`. |
| Audit of `404`s only if the resource exists | More precise, but the extra work on the "exists" path would make the response time a clue. |

## Consequences

**Positive**

- No committed action without a trail, no success trail without an action.
- Security changes are not lost with the rollback of an exception.
- Integrity defended by the database, not by the good will of the code.
- Investigations possible by actor, resource, action and request identifier, including attempts on someone else's data.

**Negative**

- Every business action writes one more row in its transaction.
- If the audit fails, the action fails. This is intended: an action without a trail is not acceptable.
- The table grows as fast as the transfers, plus the recorded `404`s; the volume must be measured (M10) and contained by the rate limits.
- Immutability protects against defects in the application and against compromised application credentials, not against someone with administrative access to the database.

## Verification

- A committed action has its record; a rolled-back action has no success record but has, if sensitive, a failure record.
- After a failed sign-in, the counter and the audit record are visible from a new connection, despite the `401` response.
- Failed sign-in and denied access appear in the audit.
- Someone else's account and a non-existent account: same `404` response, same record, no data about the holder.
- Privilege tests: `UPDATE` and `DELETE` on the audit fail with the application user (INV-16).
- Review: every command of the operations section that changes state produces a record.

## Implementation notes

**M5 (migration `V5`; the decision does not change, with a declared deviation at point 4).**

- **Module API** (`io.github.gurmilansdev.bankingsim.audit`): `AuditLog.record(event)` writes in the caller's transaction, with propagation `MANDATORY` (without an active transaction it fails); `AuditLog.recordOnItsOwn(event)` opens a transaction of its own and **refuses** to be called inside an active transaction, instead of using `REQUIRES_NEW`: the misuse becomes visible in a test instead of costing a second connection while the first holds the locks.
- **What the module adds by itself:** instant, request identifier (from the logging context), address and *user agent* (truncated to 256 characters) from the current request, roles from the request's authentication, only if the authenticated user is the actor. Outside a request (seed, jobs) they stay null.
- **Records in the same transaction as the action:** `TRANSFER_POSTED` (step 7 of the posting), `ACCOUNT_OPENED`, `USER_REGISTERED`, `LOGIN_SUCCEEDED`, `LOGOUT`, `PROFILE_UPDATED`, `PASSWORD_CHANGED`; and negative outcomes that change state: `LOGIN_FAILED` (with `lockedNow`), `PASSWORD_CHANGE_FAILED`, `REFRESH_TOKEN_REUSED` (in the transaction that revokes the family).
- **Records in a transaction of their own:** `TRANSFER_REJECTED` (from the controller, after the rollback, only for `422` refusals), `LOGIN_REFUSED` for a locked sign-in, `LOGIN_FAILED` for an unknown email, `RESOURCE_NOT_FOUND_OR_DENIED` (DI-20), `ACCESS_UNAUTHENTICATED` and `ACCESS_DENIED`.
- **Whoever attempts a sign-in is not the user:** in the `LOGIN_FAILED` and `LOGIN_REFUSED` records the user is the `target`, the actor is null.
- **No personal data:** identifiers and facts (amount, error code, field changed). The email of a failed sign-in is not recorded, not even if unknown; of a denied request, the path is recorded without the query string.
- **Point 4, declared deviation.** Denied requests reach the audit as Spring Security events (`AuthorizationDeniedEvent`, published by an `AuthorizationEventPublisher` declared in `platform`): this way `platform` does not depend on `audit`. The request without a token (`401`) and the insufficient role (`403`) are covered. The `401` of an expired or malformed token is **not** recorded: it is rejected earlier, by the authentication filter, and the SPA produces one every ten minutes per client, by construction. To be revisited if the client moves to early renewal.
- **Verification** (`AuditIT`, 14 tests): `UPDATE`, `DELETE` and `TRUNCATE` refused with `42501`; one record per transfer with actor, roles and request identifier; rolled-back posting without a success record; rejected transfer with a failure record; failed sign-ins and lockout visible from a new connection; refresh token reuse; someone else's account and a non-existent account with the same response and the same record; denied requests. Mutation: with `REQUIRES_NEW` instead of `MANDATORY`, two tests fail.
- **Not yet:** audit lookup by operators (M7); volume measurement (M10).

## Revisions

- **Phase 0** — Distinguished the negative outcomes that change state, now committed with the use case's result (DI-13). Replaced the exclusion of `404`s with their indistinguishable recording (DI-20), which resolves the contradiction with US-14. See the [design issue register](../DESIGN_ISSUES.md).
