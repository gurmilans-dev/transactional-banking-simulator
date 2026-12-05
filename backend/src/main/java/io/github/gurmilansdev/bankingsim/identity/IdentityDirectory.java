package io.github.gurmilansdev.bankingsim.identity;

import java.util.UUID;

/** What other modules (the demo seed of simulation) may ask of identity. */
public interface IdentityDirectory {

    /**
     * The user with this email: registered now with the CUSTOMER role, or the existing one.
     * Idempotent by natural key, the email, whose uniqueness the database guarantees (INV-14).
     */
    UUID ensureUser(String email, String password, String fullName);
}
