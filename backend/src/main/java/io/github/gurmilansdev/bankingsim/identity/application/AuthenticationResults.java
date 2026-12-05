package io.github.gurmilansdev.bankingsim.identity.application;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

import io.github.gurmilansdev.bankingsim.platform.security.AccessTokens;
import io.github.gurmilansdev.bankingsim.platform.security.Role;

/**
 * The closed results of the authentication use cases (architecture §5.3, DI-13). A negative outcome
 * that changes state, such as the counter of failed logins, is a result and not an exception: an
 * exception escaping the transaction would roll back exactly that change. The controller turns a
 * result into 401, 409 or 503, outside the transaction.
 */
public final class AuthenticationResults {

    private AuthenticationResults() {
    }

    public record UserView(UUID id, String email, String fullName, Set<Role> roles, Instant createdAt) {
    }

    /** What a successful login or refresh hands to the client. */
    public record Session(AccessTokens.Issued accessToken, String refreshToken, UserView user) {
    }

    public sealed interface RegistrationResult {

        record Registered(UserView user) implements RegistrationResult {
        }

        record EmailAlreadyRegistered() implements RegistrationResult {
        }

        record Busy() implements RegistrationResult {
        }
    }

    public sealed interface LoginResult {

        record Authenticated(Session session) implements LoginResult {
        }

        /** Unknown email and wrong password are the same result, on purpose. */
        record InvalidCredentials() implements LoginResult {
        }

        /** Five consecutive failures (FR-ID-06): no password is checked until {@code until}. */
        record Locked(Instant until) implements LoginResult {
        }

        record Busy() implements LoginResult {
        }
    }

    public sealed interface PasswordChangeResult {

        /** The password changed and the security version rose: every session is over, this one too. */
        record Changed() implements PasswordChangeResult {
        }

        /** Counted like a failed login, so the endpoint cannot be used to guess the password. */
        record CurrentPasswordIncorrect() implements PasswordChangeResult {
        }

        record Locked(Instant until) implements PasswordChangeResult {
        }

        record Busy() implements PasswordChangeResult {
        }
    }

    public sealed interface RefreshResult {

        record Refreshed(Session session) implements RefreshResult {
        }

        /**
         * The token was consumed less than 10 seconds ago, by another tab of the same browser: a
         * collision, not an attack. No revocation; the client waits briefly and retries once with the
         * cookie the winning request set (ADR-0008, DI-18).
         */
        record Rotated() implements RefreshResult {
        }

        /**
         * A consumed token presented again beyond the tolerance: a stolen copy, or the lost answer of a
         * refresh. The session has been revoked, and the revocation committed (FR-ID-04).
         */
        record ReuseDetected() implements RefreshResult {
        }

        /** Missing, unknown, expired, revoked or outdated: the client signs in again. */
        record Invalid() implements RefreshResult {
        }
    }
}
