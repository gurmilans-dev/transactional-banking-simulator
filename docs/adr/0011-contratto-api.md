# ADR-0011 — REST contract: generated OpenAPI, Problem Details, cursors

- **Status:** Accepted
- **Date:** November 2026
- **Revision:** after the independent review of Phase 0 (see "Revisions")

## Context

Front end and backend evolve together and must not diverge silently. Errors must be interpretable by the client's code. Lists (above all the statement) can become very long and must stay stable while new data arrives.

## Decision

- **REST over HTTP with JSON**, with the conventions of the [API specification](../API_SPECIFICATION.md).
- **Contract derived from the code:** springdoc generates the OpenAPI document from controllers and DTOs; the document is saved in the repository and the front end's TypeScript types are generated from it. From M5 the CI fails if the document or the types differ from the saved ones; until then the check runs locally.
- **Schemas declared explicitly** where the controller sends an already serialised body (the saved idempotency responses, [ADR-0006](0006-idempotenza.md)), because springdoc cannot derive them from the return type.
- **Errors in Problem Details format (RFC 9457)** with a stable `code` field, on which the client bases its logic, and a `requestId`.
- **Opaque cursor pagination** for every list, without a total count. The guarantee that the cost of a page does not depend on depth applies **to the unfiltered statement**; with filters it is a goal to be measured ([DI-30](../DESIGN_ISSUES.md#di-30--performance-of-the-filtered-statement)).
- **Every `Location` returned is readable by whoever created the resource.**
- **Major version in the path** (`/api/v1`), with explicit rules on what is compatible.

## Alternatives considered

| Alternative | Reason for rejection |
|---|---|
| GraphQL | Flexible for composite reads. It complicates per-field authorisation, HTTP caching, query cost limits and the idempotency of commands, with no requirement asking for it. |
| gRPC (with gRPC-Web) | A strong contract and performance, but it requires a proxy for the browser and is harder to inspect. |
| Contract written before the code, with server generation | More rigour, but more tools and generated code to adapt. With a single developer, a contract derived from the code and verified gives the same guarantee against divergence. |
| Offset pagination | A cost that grows with depth; duplicated or skipped rows when new data arrives. |
| Version in a header or in the content type | "Purer", less visible, harder to try with simple tools. Spring Framework 7 supports several strategies: the choice of the path remains compatible with that support. |
| Proprietary error format | Problem Details is a standard, supported natively by Spring (`ProblemDetail`). |

## Consequences

**Positive**

- A change of the contract is always visible in code review.
- The front end uses types that are correct by construction.
- Errors handled by code, with messages translated by the client.
- Stable pagination even when new data arrives.

**Negative**

- The contract depends on the quality of the annotations in the code; aligned types do not prove that the requirement is met, and contract tests on privileged operations are still needed.
- No total number of items, and no direct jump to a page.
- The ordering of lists is fixed in v1.
- The filtered statement may need additional indexes, to be decided with the measurements.

## Verification

- Alignment check of the OpenAPI document and the types (locally until M5, then in CI).
- API tests on the error format and on the HTTP status codes.
- Cursor stability tests with inserts between one page and the next (RC-20).
- For every `201` and `202`, the `Location` answers `200` to the actor that created the resource.
- Execution plans at different depths on the volume dataset, including rare filters and skewed distributions (NFR-P1).

## Implementation notes

**M0, increment 8.** springdoc-openapi 3.2.0 (24 October 2026) has `spring-boot-starter-parent` 4.1.2 as its parent POM: it is compatible with the version in use, and the fallback of a hand-written OpenAPI document is not needed. The dependency is added in M3, with the first endpoints.

## Revisions

- **Phase 0** — Limited the cost guarantee to the unfiltered statement (DI-30); added the rule on `Location`s (DI-25) and the explicit declaration of schemas for already serialised bodies (DI-08); contract check in CI from M5 (DI-17). See the [design issue register](../DESIGN_ISSUES.md).
