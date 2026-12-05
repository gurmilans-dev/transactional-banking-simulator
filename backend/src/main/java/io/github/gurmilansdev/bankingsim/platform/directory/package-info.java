/**
 * Named interface {@code directory} of the platform module (DI-33): what the ledger may know about
 * the people who hold its accounts, which is only the name to show in a response.
 *
 * <p>The platform declares the port; the identity module implements it, because it owns the personal
 * data and the masking rule. The ledger therefore shows holder names without depending on identity.
 * Every type in this package is public API of the platform module; adding one needs the architecture
 * review of §5.2.
 */
@NamedInterface("directory")
package io.github.gurmilansdev.bankingsim.platform.directory;

import org.springframework.modulith.NamedInterface;
