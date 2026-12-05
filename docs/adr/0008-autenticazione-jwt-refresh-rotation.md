# ADR-0008 — Short-lived JWTs and rotating refresh tokens

- **Status:** Accepted
- **Date:** November 2026
- **Revision:** after the independent review of Phase 0 (see "Revisions")

## Context

An SPA must authenticate the user against an API served by stateless instances. The session must:

- survive a page reload;
- be revocable (sign-out, password change, disabling, role change, suspected theft), even with concurrent requests;
- not expose reusable credentials to scripts injected into the page.

The project also wants to make the workings of Spring Security visible.

## Decision

### Access token

A 10-minute JWT, which the SPA keeps in memory and sends in the `Authorization` header. The application validates it with Spring Security's *resource server* support, according to this profile:

| Element | Rule |
|---|---|
| Algorithm | `RS256` only; any other value, including `none`, is refused. |
| Header | `typ: at+jwt`; `kid` identifying the public key. |
| `iss` | A fixed value configured for the application; it must match. |
| `aud` | The API's fixed value; it must be present. |
| `sub` | The user's identifier. |
| `iat`, `exp` | Mandatory; `exp` = `iat` + 10 minutes; clock tolerance of 30 seconds. |
| `jti` | Unique identifier of the token. |
| `roles` | List of known roles; an unknown role makes the token invalid. |
| `av` | The user's `security_version` at the time of issue. |

The client does not interpret the token: it treats it as an opaque string.

### Refresh tokens and sessions

- **Refresh token:** an opaque random value of 256 bits, stored only as a SHA-256 hash, in the `fb_refresh` cookie (`HttpOnly`, `Secure`, `SameSite=Strict`, `Path=/api/v1/auth`). It expires after 7 days of inactivity.
- **Session family:** every sign-in creates a family, with the user's `security_version` and an absolute expiry of 30 days. The refresh tokens are links of its chain.
- **Validity:** a refresh token is valid only if it is neither consumed nor expired, the family is neither revoked nor expired, the family's version matches the user's current one and the user is active.
- **Rotation:** the renewal reads family and user with `FOR SHARE`, consumes the token with a conditional `UPDATE` and issues a successor in the same family.
- **Atomic revocation:** revoking means updating a single row, that of the family (sign-out, reuse) or the user's `security_version` (password change, disabling, role change). A successor created concurrently with the revocation is born already unusable.
- **Reuse:** a token consumed less than 10 seconds ago is a collision between tabs and receives `401 REFRESH_TOKEN_ROTATED`, without revocation and without `Set-Cookie`. Beyond the tolerance it is a reuse: the family is revoked, with an audit record and a security notification. Coordination between tabs is in [DI-18](../DESIGN_ISSUES.md#di-18--session-renewal-across-several-tabs).
- **Cookie protections:** renewal and sign-out require an `Origin` header that is present and equal to the application's origin. Responses containing tokens have `Cache-Control: no-store`.

### Credentials and sign-in

- **Passwords:** Argon2id through `DelegatingPasswordEncoder`, with parameters chosen in M2 according to the current OWASP recommendations and by measuring the time on the machine.
- **Hash limit:** a semaphore limits simultaneous hashes; beyond the limit the sign-in answers `503` immediately.
- **Sign-in without windows:** the password is verified outside a transaction. Then, in the transaction that creates the session, the user is re-read with `FOR SHARE` and the hash, version and status are checked not to have changed in the meantime.
- **Negative outcomes that change state** (failed attempts, lockout, revocation for reuse): the use cases return a result (`sealed interface`) and commit the change. The controller translates it into `401` or `429` outside the transaction. An exception would roll back precisely the security change.
- **Brute force:** a 15-minute lockout after 5 failed attempts, with a counter in the database; rate limits on nginx.

### Signing keys

Supplied by the configuration, never generated at startup, so that restarts and several instances share the same keys.

## Alternatives considered

| Alternative | Reason for rejection |
|---|---|
| Keycloak or another identity provider (OIDC) | Closer to a real bank. It costs about a day of configuration and hides the filter chain, which is what the project wants to understand. Validation as a resource server would stay identical: it is the natural evolution. |
| Server-side session with a cookie | Simpler and with immediate revocation. With several instances it requires a shared session store, and teaches less than the token model, the most common in service architectures. |
| Long-lived JWT without refresh | A stolen token would be valid for days and could not be revoked. |
| Token in `localStorage` | Readable by any injected script. |
| HS256 (symmetric key) | Simpler, and sufficient with a single issuer that is also the only verifier. RS256 costs little more and allows a future external verifier to validate tokens without being able to sign them. |
| Refresh token as a JWT | It does not need to be self-describing: it must be looked up in the database anyway for rotation and revocation. |
| Revocation by updating all the token rows of the family | An `UPDATE` sees only the rows that exist at the start of the statement: a successor inserted concurrently would escape the revocation. |
| Checking the user's status on every request | Eliminates the 10-minute window, but adds a read to every request. Applied only to privileged operations ([DI-19](../DESIGN_ISSUES.md#di-19--current-check-of-authorisations)). |
| `noRollbackFor` on authentication exceptions | Fragile: a different exception is enough to lose the change, and the behaviour is not visible in the method signature. |

## Consequences

**Positive**

- Stateless instances: every instance validates the access token by itself, with a profile that refuses tokens issued for other uses.
- Atomic revocation even with concurrent requests.
- A refresh token that is stolen and used is discovered at the first collision with the legitimate owner.
- The refresh token is not accessible to JavaScript.

**Negative**

- **Revocation is not immediate for access tokens already issued:** sign-out, password change, disabling and role change apply to those tokens only at expiry, that is after at most 10 minutes. Blocking accounts does **not** cover this risk, because an operator can act on blocked accounts too and disabling a customer does not block their accounts. From M5, privileged operations and those that move money compare the `av` claim with the current version ([DI-19](../DESIGN_ISSUES.md#di-19--current-check-of-authorisations)). For reads of one's own data the window remains, documented.
- A role change also invalidates the sessions in progress: the user has to sign in again. This is accepted, because role changes are rare.
- More moving parts than a session: families, versions, rotation, tolerance, cleanup.
- If the winning response of a renewal is lost entirely, after the tolerance the consumed token is treated as a reuse: sign-out and security notification. It is a rare, declared false positive.
- Argon2id costs memory and CPU for every sign-in; the semaphore limits its concurrency, at the cost of refusing sign-ins during a peak.
- Rotation of the signing keys (several public keys active together) is not implemented in v1; the `kid` makes it possible later.

## Verification

- Token profile: altered signature, different algorithm or `none`, wrong `typ`, `iss` or `aud`, missing claims, token not yet valid or expired: all refused.
- Rotation: the previous token is no longer valid.
- Renewal against revocation, in both orders (RC-23); sign-in against password change or disabling (RC-24).
- Parallel renewals: a single successor, no revocation, no cookie deleted (RC-11).
- Reuse beyond the tolerance: family revoked, verified from a new connection, audit record present.
- Attempt counter exact with parallel requests and committed despite the `401` response (RC-12).
- Hash limit: sign-ins beyond the limit refused with `503`.
- `Origin` missing, `null` or different: `403`.
- Role × endpoint matrix; cross-access tests; `{argon2}` format of the stored hashes.
- From M5: an operator's token kept and then outdated, refused on privileged operations.

## Implementation notes

**M5 (lockout and reuse; the decision does not change).**

- **Lockout** (`UserStore.recordFailedLogin`): a single `UPDATE … RETURNING` counts the failure and, at the 5th consecutive one, sets `locked_until` and resets the counter; in `SET` expressions PostgreSQL reads the previous row, so the two `CASE` expressions see the same value. The clause `WHERE locked_until IS NULL OR locked_until <= :now` ensures that a failure during the lockout changes nothing. With the lockout active, the sign-in does not compute the hash. The `FOR SHARE` re-check in the session transaction covers a lockout committed while the hash was being computed. Residual risks (deliberate lockout, enumeration) in [DI-34](../DESIGN_ISSUES.md#di-34--deliberate-lockout-and-enumeration-through-the-lockout).
- **Reuse** (`AuthenticationService.consumedAgain`): the revocation for reuse is a conditional `UPDATE` of the family, **without** reading it `FOR SHARE` first. Two simultaneous reuses that both took the shared lock and then wanted to write would wait for each other: deadlock, `40P01`. The mutation that adds the `FOR SHARE` makes `RefreshReuseIT` fail.
- **A `consume()` that updates nothing** means that another request has just consumed the same token: it is `REFRESH_TOKEN_ROTATED`, not an error.
- **Tolerance** measured with the application's `Clock` on `consumed_at`, so the tests verify it by moving the test clock (9 s and 11 s).
- **Not yet implemented:** audit record and security notification for `REUSE_DETECTED` and for the lockout (the `audit` and `notifications` modules are empty); rate limits on nginx.

**M5 (password change and current check; the decision does not change).**

- **Password change** (`ProfileService.changePassword`, `UserStore.changePassword`): the hashes are computed outside a transaction, as at sign-in. A single `UPDATE` replaces the hash, increments `security_version` and resets counter and lockout, **conditional on the hash just verified**: of two concurrent changes, one succeeds (`ProfileIT`, order forced with the row lock). The increment of the version is the revocation: no session family needs updating, because the renewal compares the family's version with the user's.
- **Wrong current password = failed sign-in.** It uses the same `recordFailedLogin`: at the 5th error the 15-minute lockout starts, which applies to sign-in as well. It is a choice: it prevents guessing the password from a stolen session, at the price of allowing whoever has that session to lock the password sign-in (a risk already described in DI-34).
- **Current check** (DI-19): `@RequiresCurrentAuthorization` and `CurrentAuthorizationInterceptor` compare the `av` claim with the current version before every operation that changes something. Error `401 ACCESS_TOKEN_OUTDATED`. It is a read, not a lock: a window of milliseconds remains between the check and the commit of the operation.

## Revisions

- **Phase 0** — Added:
  - the full token profile (DI-12);
  - session families, the security version and atomic revocation (DI-14);
  - results instead of exceptions for security outcomes (DI-13);
  - the hash limit and the re-check at sign-in (DI-15);
  - the tolerance between tabs (DI-18).
  
  Corrected the consequence that named the blocking of accounts as cover for the remaining tokens, because it does not apply to operators (DI-19). See the [design issue register](../DESIGN_ISSUES.md).
