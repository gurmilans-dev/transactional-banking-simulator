/**
 * Accounts, transfers, ledger entries and reconciliation: the consistency boundary of money.
 * Owns the tables of the {@code ledger} schema.
 *
 * <p>It does not depend on {@code identity}: it knows a user only as an identifier, taken from the
 * security context through {@code platform}. Downstream modules react to its facts through outbox
 * events, never through calls from here. Allowed dependencies: the graph in SOFTWARE_ARCHITECTURE
 * §5.2 (ADR-0001); change that graph first.
 */
@ApplicationModule(displayName = "Ledger", allowedDependencies = { "audit", "platform :: *", "shared" })
package io.github.gurmilansdev.bankingsim.ledger;

import org.springframework.modulith.ApplicationModule;
