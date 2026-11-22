/**
 * Append-only audit log. Owns the tables of the {@code audit} schema.
 *
 * <p>Written synchronously, in the same transaction as the business action, by the modules that
 * are allowed to depend on it. Allowed dependencies: the graph in SOFTWARE_ARCHITECTURE §5.2
 * (ADR-0001); change that graph first.
 */
@ApplicationModule(displayName = "Audit", allowedDependencies = { "platform :: *", "shared" })
package com.flowbank.audit;

import org.springframework.modulith.ApplicationModule;
