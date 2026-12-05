# Screenshots

Every image is a screenshot of the running application, taken with Playwright from a clean copy of
the repository. The data is the synthetic demo data of the `demo` profile. Nothing is mocked up or
retouched. The interface is in Italian.

Desktop images are 1440 × 900; phone images are 390 × 844 at twice the pixel density.

## Dashboard

The available balance, money in and out this month, the accounts, spending by category and the latest
movements.

![Dashboard](assets/screenshots/dashboard.webp)

## Accounts

![Accounts](assets/screenshots/accounts.webp)

## Statement

The ledger of an account, newest first. Every line has its entry number and the balance after it.
Filters by direction ("Entrate" / "Uscite") and by period are kept in the address.

![Statement](assets/screenshots/transaction-history.webp)

## A transfer, step by step

**Check the payee.** The payee is shown by masked name ("Bob B."), with the balance before and after.

![Transfer: payee check](assets/screenshots/transfer-payee-check.webp)

**Confirm.** The idempotency key is created and stored before the request leaves the browser.

![Transfer: confirmation](assets/screenshots/transfer-confirmation.webp)

**Receipt.** The operation identifier is the transfer's id in the ledger.

![Transfer: receipt](assets/screenshots/transfer-receipt.webp)

## Spending analytics

Spending by category for the month, and income against spending over six months, read from the
movement projection. The demo user Giulia has six months of generated history.

![Spending analytics](assets/screenshots/spending-analytics.webp)

## On a phone

<p>
  <img src="assets/screenshots/mobile-dashboard.webp" alt="Dashboard on a phone" width="300">
  &nbsp;
  <img src="assets/screenshots/mobile-analytics.webp" alt="Spending analytics on a phone" width="300">
</p>

## Grafana

Synthetic local traffic: a few minutes of small transfers between the demo users, with some refused
for insufficient funds and some idempotent replays.

**Operations dashboard.** Transfers posted and refused, amounts by channel, replays, the outbox queue.

![Grafana operations dashboard](assets/screenshots/grafana-operations.webp)

**Technical dashboard.** Request rate, errors, latency by endpoint, the connection pool, the JVM.

![Grafana technical dashboard](assets/screenshots/grafana-technical.webp)

The load-test runs of the [performance report](PERFORMANCE_REPORT.md) have their own dashboard
screenshots in [`performance/`](performance), cropped to the dashboard panels.
