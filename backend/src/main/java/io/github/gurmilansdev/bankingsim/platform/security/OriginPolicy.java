package io.github.gurmilansdev.bankingsim.platform.security;

/**
 * The origins allowed to use the endpoints authenticated by the refresh cookie (ADR-0008): refresh
 * and logout require an {@code Origin} header equal to the application's origin.
 */
public interface OriginPolicy {

    /** False for a missing header, for the literal {@code null}, and for any other origin. */
    boolean isAllowed(String origin);
}
