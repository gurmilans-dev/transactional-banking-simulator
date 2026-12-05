/**
 * Named interface {@code security} of the platform module: what other modules need to know about
 * the security context, such as the identifier of the current user.
 *
 * <p>Every type in this package is public API of the platform module. Implementation details,
 * such as the configuration of the security filter chain, belong in an internal sub-package of
 * {@code platform}.
 */
@NamedInterface("security")
package io.github.gurmilansdev.bankingsim.platform.security;

import org.springframework.modulith.NamedInterface;
