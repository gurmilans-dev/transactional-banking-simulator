# ADR-0014 — Same origin through a reverse proxy; deployment with Docker Compose

- **Status:** Accepted
- **Date:** November 2026
- **Revision:** after the independent review of Phase 0 (see "Revisions")

## Context

The SPA must call the API and receive the refresh token cookie. If SPA and API are on different origins, CORS and cross-site cookies are needed, with stricter browser rules and more opportunities for error.

The system must start locally with one command, be able to run with two instances of the application and stay operable on a single machine.

## Decision

- **Same origin.** In development and in the core demo (M4) the Vite server forwards `/api` to the backend. From M5, in containerised execution, nginx does it, and also serves the SPA's static files. CORS stays disabled.
- **nginx as the single entry point** from M5: proxy to one or more instances, rate limits, security headers.
- **Proxy timeouts inside the hierarchy of timeouts:** nginx waits for the backend longer than the server-side maximum time and less than the client's timeout, and does not forward a request whose body has not fully arrived (section 10.3 of the [architecture](../SOFTWARE_ARCHITECTURE.md#103-timeouts)). This property makes the settling window of the outcome check valid ([ADR-0006](0006-idempotenza.md)).
- **Docker Compose** for the whole system: PostgreSQL, application, nginx, and from M9 Prometheus and Grafana, with profiles for development and the full environment.
- **No TLS locally.** In a real environment it would terminate on nginx. The main browsers treat `localhost` as a secure context, so the `Secure` cookie works over local HTTP too; to be verified in M2 on the browser in use.
- **No cloud environment in v1.**

## Alternatives considered

| Alternative | Reason for rejection |
|---|---|
| Different origins with CORS | CORS configuration, cross-site cookies, preflight requests: more surface to configure and get wrong, no advantage here. |
| SPA served by Spring Boot as static resources | One container fewer. It ties the front-end build to the backend artifact; nginx would still be needed for rate limits and balancing between two instances. |
| nginx already in the core demo | Closer to the full environment, but adds images, configuration and cookie problems precisely in the phase with the least margin. |
| Kubernetes (even local) | Orchestrating one application and one database on a single machine solves no existing problem, and the time would go into manifests and tools. |
| Managed cloud platform | Costs, accounts and configuration outside the project's goal. The move is made easier by images that are already prepared. |

## Consequences

**Positive**

- No CORS configuration; `SameSite=Strict` cookie without exceptions.
- A core demo with the minimum of infrastructure; from M5 one command to start everything.
- Rate limits and security headers outside the application code.

**Negative**

- One more component (nginx) and a different path between development (Vite proxy) and the full environment (nginx), to keep aligned.
- In the core demo the rate limits are not active.
- No demonstration of a cloud deployment.
- The rate limits on nginx are per IP address and per nginx instance: with several proxies they would have to be shared.

## Verification

- The core demo script works from a clean clone by following the README.
- From M5: start of the full environment with Docker Compose; browser tests through nginx; check of security headers, rate limits and timeouts with a written procedure.
- Test with two instances behind nginx (M11, level 2).

## Revisions

- **Phase 0** — The core demo uses the Vite proxy and nginx arrives in M5 (DI-17); the proxy timeouts enter the hierarchy of timeouts (DI-05). See the [design issue register](../DESIGN_ISSUES.md).
