/**
 * Common technical capabilities: error format, request identifier, current user, clock, and later
 * idempotency and the outbox. Owns the tables of the {@code platform} schema.
 *
 * <p>Its public surface is made only of named interfaces: the sub-packages whose
 * {@code package-info.java} declares {@code @NamedInterface}. Other modules are allowed to use
 * them with {@code "platform :: *"}. This root package holds no API for other modules, and every
 * sub-package without {@code @NamedInterface} is internal: the architecture test rejects any use
 * of it from another module. Declaring a new named interface widens the public surface of the
 * module, so it needs an architecture review (ADR-0001).
 *
 * <p>Allowed dependencies: the graph in SOFTWARE_ARCHITECTURE §5.2 (ADR-0001); change that graph
 * first.
 */
@ApplicationModule(displayName = "Platform", allowedDependencies = "shared")
package io.github.gurmilansdev.bankingsim.platform;

import org.springframework.modulith.ApplicationModule;
