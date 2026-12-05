/**
 * Named interface {@code outbox} of the platform module (ADR-0007): reliable events inside one
 * database. A module publishes an event in the transaction of the fact it describes; the modules
 * that react register a handler and receive it later, at least once, each in its own transaction.
 *
 * <p>Every type in this package is public API of the platform module. Implementation details
 * belong in an internal sub-package of {@code platform}.
 */
@NamedInterface("outbox")
package io.github.gurmilansdev.bankingsim.platform.outbox;

import org.springframework.modulith.NamedInterface;
