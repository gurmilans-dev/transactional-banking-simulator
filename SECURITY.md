# Security

Transactional Banking Simulator is a personal demonstration project. It simulates a bank: it holds no real money, has no
real customers and is not run as a public service. There is no production deployment to protect.

## Reporting a vulnerability

If you find a security problem in the code, please report it privately through GitHub:
**Security → Report a vulnerability** on this repository. Do not open a public issue for it.

Reports are read and answered on a best-effort basis, as with any personal project.

## What is in scope

The design treats the code as if it handled money, so findings like these are welcome:

- a way to move money that bypasses the ledger rules (overdraft, unbalanced transfer, double posting);
- authentication or authorisation bypass, token or session handling flaws;
- data of one user readable or writable by another;
- secrets committed to the repository.

## Credentials in this repository

Every credential in the repository is a placeholder for local development
(`infra/.env.example`, values starting with `dev-only-`), a throwaway value for tests and load tests
(`test-only-…`, `perf-only-…`), or the published password of the synthetic demo users created by the
`demo` profile. None of them protects anything real. Keep the local stack bound to `127.0.0.1`, as
configured: the demo password is public. The backend enforces it: with the published demo password it
refuses to start on an address other than a loopback one.

The JWT signing keys are generated locally by `infra/scripts/generate-dev-keys.sh` into `infra/keys/`,
which Git ignores.
