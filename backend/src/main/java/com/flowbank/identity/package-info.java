/**
 * Users, credentials, roles, issuing and renewing tokens. Owns the tables of the
 * {@code identity} schema.
 *
 * <p>Allowed dependencies: the graph in SOFTWARE_ARCHITECTURE §5.2 (ADR-0001); change that graph
 * first.
 */
@ApplicationModule(displayName = "Identity", allowedDependencies = { "audit", "platform :: *", "shared" })
package com.flowbank.identity;

import org.springframework.modulith.ApplicationModule;
