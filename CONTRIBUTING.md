# Contributing

Transactional Banking Simulator is a personal portfolio project. Issues that report a bug or question a design decision
are welcome; pull requests are read, but there is no promise to merge them. For a security problem,
follow [SECURITY.md](SECURITY.md) instead of opening an issue.

## Before opening a pull request

Set up the environment as in the [Quick start](README.md#quick-start), then make sure everything
that CI runs passes locally:

```bash
cd backend && ./mvnw verify          # unit, architecture and integration tests (Docker required)
cd frontend && npm ci && npm run lint && npm run typecheck && npm test && npm run build
```

Changes to a screen should also pass the end-to-end suite (`frontend/e2e`, see
[Testing](README.md#testing)).

## Conventions

- **Commits:** small, in English, in [Conventional Commits](https://www.conventionalcommits.org/)
  format: `feat(ledger): …`, `fix(identity): …`, `test: …`, `docs: …`.
- **Money:** integer minor units in the backend (`Money`), decimal strings and `BigInt` in the front
  end. Never a floating-point number for an amount.
- **Database:** a merged Flyway migration is never edited; a change is a new migration.
- **Decisions:** an accepted ADR is not rewritten; a new ADR supersedes it
  ([docs/adr](docs/adr/README.md)).
- **API contract:** a new error code goes in the catalog of the
  [API specification](docs/API_SPECIFICATION.md) (§7.1) as well as in `ErrorCode`; a test checks
  that the two match.
- **Tests:** a bug fix comes with a test that fails without it. Integration tests use a real
  PostgreSQL in a container, never an in-memory substitute.

By contributing you agree that your contribution is released under the [MIT License](LICENSE).
