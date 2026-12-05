/**
 * Named interface {@code time} of the platform module: the application's notion of the current
 * time, so that code and tests read the same clock.
 *
 * <p>Every type in this package is public API of the platform module. Implementation details
 * belong in an internal sub-package of {@code platform}.
 */
@NamedInterface("time")
package io.github.gurmilansdev.bankingsim.platform.time;

import org.springframework.modulith.NamedInterface;
