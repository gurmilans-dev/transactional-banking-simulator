package io.github.gurmilansdev.bankingsim.platform.security;

import java.util.UUID;

/**
 * Whether an access token still reflects what its user is allowed to do (DI-19, NFR-S8).
 *
 * <p>An access token lives ten minutes and carries the security version its user had when it was
 * issued. A change of password, of roles or of status raises that version. The platform declares
 * this port; the identity module, which owns users, implements it with one read by primary key.
 */
public interface SecurityVersions {

    /** True if the user exists, is active, and still has this security version. */
    boolean isCurrent(UUID userId, long securityVersion);
}
