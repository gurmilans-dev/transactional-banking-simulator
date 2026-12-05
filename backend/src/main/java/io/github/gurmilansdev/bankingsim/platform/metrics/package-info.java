/**
 * Named interface {@code metrics} of the platform module (M9): helpers the modules use to publish
 * their own metrics with Micrometer, under the rules of architecture §12.2. Labels are a small closed
 * set of values (a type, an outcome, an error code); never an identifier.
 *
 * <p>Every type in this package is public API of the platform module.
 */
@NamedInterface("metrics")
package io.github.gurmilansdev.bankingsim.platform.metrics;

import org.springframework.modulith.NamedInterface;
