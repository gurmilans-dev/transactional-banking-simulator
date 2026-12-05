/**
 * In-app notifications. Owns the tables of the {@code notifications} schema.
 *
 * <p>Allowed dependencies: the graph in SOFTWARE_ARCHITECTURE §5.2 (ADR-0001); change that graph
 * first.
 */
@ApplicationModule(displayName = "Notifications",
        allowedDependencies = { "identity", "ledger", "analytics", "platform :: *", "shared" })
package io.github.gurmilansdev.bankingsim.notifications;

import org.springframework.modulith.ApplicationModule;
