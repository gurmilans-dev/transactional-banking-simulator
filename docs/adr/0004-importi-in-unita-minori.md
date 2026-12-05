# ADR-0004 — Amounts as integers in minor units

- **Status:** Accepted
- **Date:** November 2026

## Context

Amounts must be exact at every point: database, Java code, JSON, front end. The typical errors are three:

- floating point, which cannot represent values such as `0.10` exactly;
- implicit rounding;
- in Java, the scale of `BigDecimal`: `1.0` and `1.00` are different for `equals`.

## Decision

| Level | Representation |
|---|---|
| Database | `bigint` in minor units of the currency (cents for the euro), always with the `currency` column. |
| Domain | Value object `Money(long amountMinor, Currency currency)`, the only type for money. Sums with overflow checks (`Math.addExact`), only within the same currency. |
| API | Object `{ "amount": "125.50", "currency": "EUR" }`, with the amount as a decimal string. |
| Front end | Strings for display and transport; `BigInt` in minor units for any calculation. Never `number`. |

The conversion from string to minor units uses `BigDecimal` with mode `UNNECESSARY`: an amount with more decimals than the currency has is refused, not rounded. The number of decimals of a currency comes from `java.util.Currency.getDefaultFractionDigits()`.

## Alternatives considered

| Alternative | Reason for rejection |
|---|---|
| `NUMERIC(19,4)` in the database and `BigDecimal` everywhere | Exact, and the choice of many banking systems. It leaves open, however, the scale and `equals` of `BigDecimal` and implicit rounding, which have to be disciplined at every point in the code. It remains the natural solution if fractions of a cent were needed (rates, exchange). |
| `double` or `float` | Inexact. |
| JSON numbers | JavaScript's `number` is an IEEE 754 double. |
| JSR 354 (`javax.money`, Moneta implementation) | A complete API for currencies and rounding, but broader than needed; a small hand-written value object makes every rule visible. |

## Consequences

**Positive**

- Sums and comparisons on integers: simple, fast, with no scale ambiguity.
- A whole class of errors becomes impossible: hidden rounding, different scales, excess decimals.
- The currency always accompanies the amount: adding a currency does not change the schema.

**Negative**

- Conversion at the boundaries (API, display), concentrated in `Money`.
- Fractions of a minor unit cannot be represented. Interest, percentage fees and exchange will need a new decision on the rounding rules and on the allocation of remainders.
- In the analytics SQL queries, amounts must be converted to `numeric` for percentages and averages.

## Verification

- Unit tests on `Money`: scale refused, overflow, different currencies, round-trip conversion.
- API test: `"10.005"` in euros produces a validation error.
- Architecture test: no `double`, `float`, `Double` or `Float` field in the `ledger` and `analytics` modules or in the DTOs.
- Front-end test: formatting of very large amounts without loss of precision.
