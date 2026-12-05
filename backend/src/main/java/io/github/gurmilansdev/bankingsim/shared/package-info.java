/**
 * Shared kernel: basic value types every module may use, such as money, currency, spending
 * category and identifiers. Owns no data.
 *
 * <p>It depends on no other module, so that every module can depend on it without creating a
 * cycle. Allowed dependencies: the graph in SOFTWARE_ARCHITECTURE §5.2 (ADR-0001); change that
 * graph first.
 */
@ApplicationModule(displayName = "Shared kernel", allowedDependencies = {})
package io.github.gurmilansdev.bankingsim.shared;

import org.springframework.modulith.ApplicationModule;
