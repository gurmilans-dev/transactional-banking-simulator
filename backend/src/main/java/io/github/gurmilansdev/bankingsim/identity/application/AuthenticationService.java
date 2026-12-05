package io.github.gurmilansdev.bankingsim.identity.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import io.github.gurmilansdev.bankingsim.audit.AuditEvent;
import io.github.gurmilansdev.bankingsim.audit.AuditLog;
import io.github.gurmilansdev.bankingsim.identity.application.AuthenticationResults.LoginResult;
import io.github.gurmilansdev.bankingsim.identity.application.AuthenticationResults.RefreshResult;
import io.github.gurmilansdev.bankingsim.identity.application.AuthenticationResults.RegistrationResult;
import io.github.gurmilansdev.bankingsim.identity.application.AuthenticationResults.Session;
import io.github.gurmilansdev.bankingsim.identity.application.AuthenticationResults.UserView;
import io.github.gurmilansdev.bankingsim.identity.application.PasswordHashing.Verification;
import io.github.gurmilansdev.bankingsim.identity.persistence.SessionStore;
import io.github.gurmilansdev.bankingsim.identity.persistence.SessionStore.StoredFamily;
import io.github.gurmilansdev.bankingsim.identity.persistence.SessionStore.StoredToken;
import io.github.gurmilansdev.bankingsim.identity.persistence.UserStore;
import io.github.gurmilansdev.bankingsim.identity.persistence.UserStore.StoredUser;
import io.github.gurmilansdev.bankingsim.platform.security.AccessTokens;
import io.github.gurmilansdev.bankingsim.platform.security.Role;
import io.github.gurmilansdev.bankingsim.shared.Uuids;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Registration, login, refresh and logout (ADR-0008, domain model §4.1).
 *
 * <p>Password hashing always happens outside any transaction: it takes tens of milliseconds and must
 * not keep a connection or a lock. The transactions then re-read what they decide on, under lock.
 */
@Service
@EnableConfigurationProperties(IdentityProperties.class)
public class AuthenticationService {

    private static final Logger log = LoggerFactory.getLogger(AuthenticationService.class);

    private static final String LOGOUT = "LOGOUT";

    private static final String REUSE_DETECTED = "REUSE_DETECTED";

    // Audit vocabulary of this module (ADR-0012).
    private static final String LOGIN_FAILED = "LOGIN_FAILED";

    private static final String LOGIN_REFUSED = "LOGIN_REFUSED";

    private static final String USER = "USER";

    private static final String SESSION = "SESSION";

    private final SecureRandom random = new SecureRandom();

    private final UserStore users;

    private final SessionStore sessions;

    private final PasswordHashing hashing;

    private final AccessTokens accessTokens;

    private final IdentityProperties properties;

    private final Clock clock;

    private final AuditLog audit;

    private final TransactionTemplate transaction;

    private final MeterRegistry meters;

    AuthenticationService(UserStore users, SessionStore sessions, PasswordHashing hashing, AccessTokens accessTokens,
            IdentityProperties properties, Clock clock, AuditLog audit, MeterRegistry meters,
            PlatformTransactionManager transactionManager) {
        this.users = users;
        this.sessions = sessions;
        this.hashing = hashing;
        this.accessTokens = accessTokens;
        this.properties = properties;
        this.clock = clock;
        this.audit = audit;
        this.meters = meters;
        // Every outcome from the start, at zero: increase() then sees the first one of each kind too.
        List.of("SUCCEEDED", "INVALID_CREDENTIALS", "LOCKED", "BUSY").forEach(this::loginCounter);
        List.of("REFRESHED", "ROTATED", "REUSE_DETECTED", "INVALID").forEach(this::refreshCounter);
        this.transaction = new TransactionTemplate(transactionManager);
    }

    /** A new user with the CUSTOMER role. The email is stored in lower case (INV-14). */
    public RegistrationResult register(String email, String password, String fullName) {
        Optional<String> hash = hashing.hash(password);
        if (hash.isEmpty()) {
            return new RegistrationResult.Busy();
        }
        String normalizedEmail = email.trim().toLowerCase(Locale.ROOT);
        Instant now = clock.instant();
        UUID id = Uuids.v7(now);
        try {
            transaction.executeWithoutResult(status -> {
                users.insert(id, normalizedEmail, hash.get(), fullName.trim(), now);
                users.addRole(id, Role.CUSTOMER);
                audit.record(AuditEvent.success(id, "USER_REGISTERED", USER, id));
            });
        }
        catch (DuplicateKeyException ex) {
            // RC-09: two registrations with the same email; the unique index lets exactly one in.
            return new RegistrationResult.EmailAlreadyRegistered();
        }
        return new RegistrationResult.Registered(
                new UserView(id, normalizedEmail, fullName.trim(), Set.of(Role.CUSTOMER), now));
    }

    public LoginResult login(String email, String password) {
        LoginResult result = attemptLogin(email, password);
        // A rise of failures or lockouts is a guessing attack; of BUSY, a hashing pool too small.
        String outcome = switch (result) {
            case LoginResult.Authenticated authenticated -> "SUCCEEDED";
            case LoginResult.InvalidCredentials invalid -> "INVALID_CREDENTIALS";
            case LoginResult.Locked locked -> "LOCKED";
            case LoginResult.Busy busy -> "BUSY";
        };
        loginCounter(outcome).increment();
        return result;
    }

    private Counter loginCounter(String outcome) {
        return Counter.builder("bankingsim.auth.logins").description("Sign-in attempts, by outcome")
                .tag("outcome", outcome).register(meters);
    }

    private Counter refreshCounter(String outcome) {
        return Counter.builder("bankingsim.auth.refreshes").description("Refresh token rotations, by outcome")
                .tag("outcome", outcome).register(meters);
    }

    private LoginResult attemptLogin(String email, String password) {
        Optional<StoredUser> found = users.findByEmail(email.trim());
        // 1. A locked sign-in checks no password, not even the right one (FR-ID-06): the answer cannot
        // tell a guess from the password, and a locked account costs an attacker's requests no hash.
        if (found.isPresent() && found.get().isLockedAt(clock.instant())) {
            audit.recordOnItsOwn(AuditEvent.failure(null, LOGIN_REFUSED, USER, found.get().id()).with(Map.of("reason", "LOCKED")));
            return new LoginResult.Locked(Objects.requireNonNull(found.get().lockedUntil()));
        }
        // 2. Outside the transaction: the slow hash, bounded by the semaphore.
        Verification verification = hashing.verify(password, found.map(StoredUser::passwordHash).orElse(null));
        if (verification == Verification.BUSY) {
            return new LoginResult.Busy();
        }
        if (found.isEmpty()) {
            // No user to point at, and the attempted email is personal data: only the fact is recorded.
            audit.recordOnItsOwn(AuditEvent.failure(null, LOGIN_FAILED, null, null).with(Map.of("reason", "UNKNOWN_EMAIL")));
            return new LoginResult.InvalidCredentials();
        }
        StoredUser user = found.get();
        if (verification == Verification.MISMATCH) {
            // A result, not an exception: the count and the lockout are committed although the answer is
            // 401 or 429 (RC-12, ADR-0008).
            Optional<Instant> lockedUntil = Objects.requireNonNull(transaction.execute(status -> {
                Instant now = clock.instant();
                Optional<Instant> locked = users.recordFailedLogin(user.id(), now, properties.maxFailedLogins(),
                        now.plus(properties.lockout()));
                // The actor is whoever is trying, unknown: the user is the target, not the actor.
                audit.record(AuditEvent.failure(null, LOGIN_FAILED, USER, user.id())
                        .with(Map.of("reason", "WRONG_PASSWORD", "lockedNow", locked.isPresent())));
                return locked;
            }));
            return lockedUntil.<LoginResult>map(LoginResult.Locked::new).orElseGet(LoginResult.InvalidCredentials::new);
        }
        // 3. In the transaction that creates the session: the user re-read under lock must still be the one
        // whose password was verified (RC-24): same hash, same security version, still active, and not
        // locked by failures that committed while this login was hashing.
        return Objects.requireNonNull(transaction.execute(status -> {
            Instant now = clock.instant();
            StoredUser current = users.findByIdForShare(user.id()).orElse(null);
            if (current == null || !current.isActive() || !current.passwordHash().equals(user.passwordHash())
                    || current.securityVersion() != user.securityVersion()) {
                audit.record(AuditEvent.failure(null, LOGIN_FAILED, USER, user.id()).with(Map.of("reason", "CHANGED_MEANWHILE")));
                return new LoginResult.InvalidCredentials();
            }
            if (current.isLockedAt(now)) {
                audit.record(AuditEvent.failure(null, LOGIN_REFUSED, USER, user.id()).with(Map.of("reason", "LOCKED")));
                return new LoginResult.Locked(Objects.requireNonNull(current.lockedUntil()));
            }
            users.resetFailedLogins(current.id(), now);
            UUID familyId = Uuids.v7(now);
            sessions.createFamily(familyId, current.id(), current.securityVersion(), now, now.plus(properties.sessionTtl()));
            audit.record(AuditEvent.success(current.id(), "LOGIN_SUCCEEDED", SESSION, familyId));
            return new LoginResult.Authenticated(openSession(current, familyId, now));
        }));
    }

    /**
     * Rotates the refresh token (ADR-0008): reads family and user {@code FOR SHARE}, checks validity,
     * consumes the token with a conditional {@code UPDATE}, and issues its successor in the same family.
     * The lockout of the sign-in does not apply: it stops password guesses, not the sessions the user
     * already has, so locking someone else's account does not sign them out.
     */
    public RefreshResult refresh(String refreshToken) {
        RefreshResult result = attemptRefresh(refreshToken);
        // REUSE_DETECTED is the one to alert on: a refresh token in two hands (ADR-0008).
        String outcome = switch (result) {
            case RefreshResult.Refreshed refreshed -> "REFRESHED";
            case RefreshResult.Rotated rotated -> "ROTATED";
            case RefreshResult.ReuseDetected reuse -> "REUSE_DETECTED";
            case RefreshResult.Invalid invalid -> "INVALID";
        };
        refreshCounter(outcome).increment();
        return result;
    }

    private RefreshResult attemptRefresh(String refreshToken) {
        String hash = sha256(refreshToken);
        return Objects.requireNonNull(transaction.execute(status -> {
            Instant now = clock.instant();
            StoredToken token = sessions.findToken(hash).orElse(null);
            if (token == null) {
                return new RefreshResult.Invalid();
            }
            if (token.consumedAt() != null) {
                return consumedAgain(token, token.consumedAt(), now);
            }
            if (!now.isBefore(token.expiresAt())) {
                return new RefreshResult.Invalid();
            }
            StoredFamily family = sessions.findFamilyForShare(token.familyId()).orElse(null);
            if (family == null || family.revokedAt() != null || !now.isBefore(family.expiresAt())) {
                return new RefreshResult.Invalid();
            }
            StoredUser user = users.findByIdForShare(family.userId()).orElse(null);
            if (user == null || !user.isActive() || user.securityVersion() != family.securityVersion()) {
                return new RefreshResult.Invalid();
            }
            // Exactly one of the concurrent refreshes with the same token gets past this (INV-15). The others
            // waited here for its row lock, then found the token consumed: another tab won a moment ago (RC-11).
            if (!sessions.consume(token.id(), now)) {
                return new RefreshResult.Rotated();
            }
            return new RefreshResult.Refreshed(openSession(user, family.id(), now));
        }));
    }

    /**
     * A token presented after being consumed (ADR-0008, DI-18). Within the tolerance it is another tab
     * of the same browser that lost the race: no revocation, the client retries with the new cookie.
     * Beyond, two parties hold the same token, and nothing tells the owner from the thief: the session
     * is revoked. The cost is a rare false positive, when the answer of a refresh is lost entirely.
     */
    private RefreshResult consumedAgain(StoredToken token, Instant consumedAt, Instant now) {
        if (now.isBefore(consumedAt.plus(properties.refreshReuseTolerance()))) {
            return new RefreshResult.Rotated();
        }
        // Straight to the UPDATE, without reading the family FOR SHARE first: two reuses at once would each
        // hold a share lock and wait for the other's to write, a deadlock. The conditional update queues them.
        if (!sessions.revokeFamily(token.familyId(), REUSE_DETECTED, now)) {
            return new RefreshResult.Invalid();
        }
        // In the transaction that revokes: the revocation and its trace are committed together (US-02).
        audit.record(AuditEvent.failure(null, "REFRESH_TOKEN_REUSED", SESSION, token.familyId()).with(Map.of("revoked", true)));
        log.atWarn().addKeyValue("sessionFamilyId", token.familyId())
                .log("Refresh token reused beyond the tolerance: session revoked");
        return new RefreshResult.ReuseDetected();
    }

    /** Revokes the session of the token, if any: logging out twice, or without a token, is fine. */
    public void logout(String refreshToken) {
        transaction.executeWithoutResult(status -> sessions.revokeFamilyOf(sha256(refreshToken), LOGOUT, clock.instant())
                .ifPresent(session -> audit.record(AuditEvent.success(session.userId(), "LOGOUT", SESSION, session.familyId()))));
    }

    public Optional<UserView> profile(UUID userId) {
        return users.findById(userId).map(user -> view(user, users.roles(user.id())));
    }

    /** A new refresh token in the family and a new access token. Called inside a transaction. */
    private Session openSession(StoredUser user, UUID familyId, Instant now) {
        byte[] secret = new byte[32]; // 256 bits: not guessable, so a fast SHA-256 is enough to store it
        random.nextBytes(secret);
        String refreshToken = Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
        sessions.insertToken(Uuids.v7(now), familyId, sha256(refreshToken), now, now.plus(properties.refreshTokenTtl()));
        Set<Role> roles = users.roles(user.id());
        AccessTokens.Issued accessToken = accessTokens.issue(user.id(), roles, user.securityVersion());
        return new Session(accessToken, refreshToken, view(user, roles));
    }

    private static UserView view(StoredUser user, Set<Role> roles) {
        return new UserView(user.id(), user.email(), user.fullName(), roles, user.createdAt());
    }

    static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        }
        catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
