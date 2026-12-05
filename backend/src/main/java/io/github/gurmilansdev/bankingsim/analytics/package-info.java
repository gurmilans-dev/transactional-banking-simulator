/**
 * Projection of the movements for analysis, budgets and thresholds. Owns the tables of the
 * {@code analytics} schema.
 *
 * <p>Allowed dependencies: the graph in SOFTWARE_ARCHITECTURE §5.2 (ADR-0001); change that graph
 * first.
 */
@ApplicationModule(displayName = "Analytics", allowedDependencies = { "ledger", "platform :: *", "shared" })
package io.github.gurmilansdev.bankingsim.analytics;

import org.springframework.modulith.ApplicationModule;
