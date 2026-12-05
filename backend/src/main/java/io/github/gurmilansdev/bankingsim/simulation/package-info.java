/**
 * Fictitious counterparties, demo data, history generator and the users of the load tests (profile
 * {@code perf}, only on a database marked for it). Owns no data: it works only through the public API
 * of other modules. The volume loader of M10 is SQL, in {@code infra/perf/sql}, outside the application.
 *
 * <p>Allowed dependencies: the graph in SOFTWARE_ARCHITECTURE §5.2 (ADR-0001); change that graph
 * first.
 */
@ApplicationModule(displayName = "Simulation", allowedDependencies = { "identity", "ledger", "platform :: *", "shared" })
package io.github.gurmilansdev.bankingsim.simulation;

import org.springframework.modulith.ApplicationModule;
