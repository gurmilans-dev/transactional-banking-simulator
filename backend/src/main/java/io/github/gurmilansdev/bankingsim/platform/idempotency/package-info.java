/**
 * Named interface {@code idempotency} of the platform module (ADR-0006): runs an operation at most
 * once per user and key, inside the caller's use case and transaction, and replays its saved
 * response byte for byte.
 *
 * <p>Every type in this package is public API of the platform module. Implementation details
 * belong in an internal sub-package of {@code platform}.
 */
@NamedInterface("idempotency")
package io.github.gurmilansdev.bankingsim.platform.idempotency;

import org.springframework.modulith.NamedInterface;
