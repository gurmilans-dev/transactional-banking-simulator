# ADR-0006 — Idempotency with the response saved in the same transaction

- **Status:** Accepted
- **Date:** November 2026
- **Revision:** after the independent review of Phase 0 (see "Revisions")

## Context

A transfer request can succeed on the server while the response is lost (timeout, unstable network, closed page). The client does not know whether the operation happened; if it retries, it risks a double debit. The same happens with a double click or an automatic retry.

The problem has three parts:

1. **Effect:** a repeated request must not produce a second effect.
2. **Response:** whoever repeats it must receive a precise, verifiable response, not a representation that depends on when it is asked for.
3. **Uncertain outcome:** whoever lost the response, even after closing the page, must be able to find out what happened without risking repeating the operation.

It concerns every operation that is not idempotent by nature: transfers, account openings, deposits, withdrawals, reversals.

## Decision

**Key.** The client sends an `Idempotency-Key` header, mandatory on sensitive operations: a random UUID generated when the user confirms the operation and reused in every attempt. The key applies to the pair (user, key).

**Where it lives.** In the **application service**, inside the use case's transaction, with an explicit call. An HTTP filter cannot do it, because it runs outside the transaction opened by the service.

**Mechanism**, in the same transaction as the effect:

1. The service acquires the transactional advisory lock derived from (user, key), with `pg_advisory_xact_lock`. Another request with the same key waits, at most for the maximum lock time; beyond that, it receives `409 IDEMPOTENCY_IN_PROGRESS`.
2. If a committed row exists for that key, it compares the fingerprint (SHA-256 of the canonical form of the command): if it matches it returns the saved response, otherwise `422 IDEMPOTENCY_KEY_REUSED`.
3. Otherwise it inserts the row (the primary key remains the last line of defence), executes the operation and **saves the response**: status code, relevant headers from a closed list (today `Location`) and exact body, in a `text` column.
4. The controller **always** sends the saved body, even on the first execution: first response and replay are identical by construction.

**Replay semantics.**

- Only successful executions (`2xx`) are replayed, with the same status code, the same saved headers and the same body byte for byte, plus `Idempotent-Replayed: true`. `X-Request-Id` and `Date` are those of the new request.
- The body describes the resource at the time of the first execution, not its current state.
- An error does not consume the key.
- The key is honoured for **at least 24 hours**; until the cleanup removes it, it stays honoured; after removal, a request with that key is new.

**Checking an uncertain outcome.** `GET /idempotency-keys/{key}`:

- tries the key's advisory lock for at most 2 seconds: if it does not get it, it answers `IN_PROGRESS`;
- if it gets it and finds the row, it answers `COMPLETED` with the saved response;
- if it gets it and does not find the row, it answers `404 IDEMPOTENCY_KEY_NOT_FOUND`.

**Client obligations** ([API specification §8.4](../API_SPECIFICATION.md#84-client-obligations)).

- Before sending, it saves in `localStorage` only the key, the type of operation and the instant: no financial data. The details are retrieved from the backend.
- After a timeout or a reload it shows "outcome to be checked" and checks.
- It considers a `404` conclusive only after a settling window of 60 seconds from sending, because the server completes every interactive request in about 7 seconds.
- It does not rely on the check beyond 23 hours.
- It never turns an uncertain outcome into a new operation without an explicit confirmation from the user.

## Alternatives considered

| Alternative | Reason for rejection |
|---|---|
| Regenerate the response from the current resource | The body would change over time (balance of a newly opened account, names of the parties): the "same response" contract would be false and the tests non-deterministic. |
| A receipt made only of immutable data | Different DTOs and names "snapshotted" on the transfer, that is more data in the ledger, to obtain what saving the response gives with one column. |
| Promise "same resource", not "same response" | Simple and legitimate, but weaker and harder to verify. |
| Resource identifier chosen by the client (`PUT /transfers/{id}`) | Elegant and idempotent by nature. Less general: it does not apply to commands that do not create a resource with a client-chosen identifier. |
| Keys in Redis with expiry | Not transactional with the database: key recorded and effect missing (or the opposite) after a failure. |
| Deduplication by content within a time window | A heuristic: it also blocks two identical, legitimate transfers, and gives no protection beyond the window. |
| Idempotency row in a separate transaction, with an "in progress" state | Necessary when the operation has external effects. Here every effect is in the database; the "in progress" state would bring the cleanup of states left hanging after a crash. An execution in progress is recognised by the advisory lock instead. |
| HTTP filter or annotation with an aspect | The filter runs outside the transaction; the aspect hides the order of the steps, while the key must come before the locks on the accounts. |
| Body in `jsonb` | `jsonb` reorders keys and normalises whitespace: byte-for-byte identity would be lost. |
| Full request saved in the browser | It would make it possible to resend it after a reload, but would leave financial data on the device. Repeating an operation "not executed" is safe anyway. |

## Consequences

**Positive**

- A strong guarantee: at most one successful execution per key, even with concurrent requests.
- A replay verifiable with a byte comparison.
- No intermediate state to manage or clean up after a crash.
- An uncertain outcome can always be checked within the window, and never by itself authorises a new execution.
- Two identical requests queue up on the key, not on the accounts.

**Negative**

- A table that grows with every sensitive operation, with the response bodies, and needs periodic cleanup.
- A concurrent request with the same key waits while holding a connection; the maximum wait must be limited.
- The controller sends an already serialised JSON: the response schema must be declared explicitly for it to appear in the OpenAPI document.
- The mechanism works because the operation is entirely in the database. An operation with external effects would require the variant with an "in progress" state.
- After a reload the client cannot resend the same request with the same key: if the operation did not happen, the user repeats it.
- The 60-second settling window holds only as long as the hierarchy of timeouts stays as declared: changing it requires revisiting this decision too.

## Verification

- Same request repeated in sequence: one transfer, identical body, `Idempotent-Replayed: true` (RC-04).
- 20 identical requests in parallel: one transfer and 19 byte-identical replays (RC-05).
- Account opened, money moved, opening repeated: original body. Payer's name changed, transfer repeated: original names.
- Same key with different content: `422`. First request failed, second with the same key after a deposit: succeeds.
- Clock moved forward 25 hours without cleanup: replay. After the cleanup: new execution.
- Check with the key's lock held by the test: `IN_PROGRESS` (RC-25). Response discarded after the commit: `COMPLETED`, then replay.
- Client: the state machine of operations to be checked, including the 60-second and 23-hour thresholds; `localStorage` contains only the allowed fields.
- k6 scenario with retries (M10).

## Implementation notes

**M5 (account holders' names, DI-33; the decision does not change).** The names of the parties now come from `identity` through `platform.directory.AccountHolders`, read inside the operation's transaction and saved in the response body. The replay sends the saved body and does not query the directory again. Verified by `HolderNamesIT.aReplayAfterANameChangeIsTheSavedResponseAndAGetShowsTheNewName`: transfer, change of the payer's and payee's names, same transfer with the same key → status, body (byte for byte), `Location` and `Content-Type` identical to the original, `Idempotent-Replayed: true`, money moved once; a subsequent `GET` shows the new names.

## Revisions

- **Phase 0** — The response is no longer regenerated from the resource but saved in the same transaction (DI-08); its place fixed in the application service, with an advisory lock on the key (DI-09); retention window defined (DI-10); added the check of uncertain outcomes and the client obligations (DI-11). See the [design issue register](../DESIGN_ISSUES.md).
