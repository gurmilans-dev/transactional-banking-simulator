package io.github.gurmilansdev.bankingsim.identity.application;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import io.github.gurmilansdev.bankingsim.audit.AuditEvent;
import io.github.gurmilansdev.bankingsim.audit.AuditLog;
import io.github.gurmilansdev.bankingsim.identity.application.AuthenticationResults.PasswordChangeResult;
import io.github.gurmilansdev.bankingsim.identity.application.AuthenticationResults.UserView;
import io.github.gurmilansdev.bankingsim.identity.application.PasswordHashing.Verification;
import io.github.gurmilansdev.bankingsim.identity.persistence.UserStore;
import io.github.gurmilansdev.bankingsim.identity.persistence.UserStore.StoredUser;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** What a signed-in person changes about themselves: their name and their password (FR-ID-07, FR-ID-08). */
@Service
public class ProfileService {

    private final UserStore users;

    private final PasswordHashing hashing;

    private final IdentityProperties properties;

    private final Clock clock;

    private final AuditLog audit;

    private final TransactionTemplate transaction;

    ProfileService(UserStore users, PasswordHashing hashing, IdentityProperties properties, Clock clock, AuditLog audit,
            PlatformTransactionManager transactionManager) {
        this.users = users;
        this.hashing = hashing;
        this.properties = properties;
        this.clock = clock;
        this.audit = audit;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    /** The name is personal data shown, masked, to whoever pays this person: it changes nothing else. */
    public Optional<UserView> changeName(UUID userId, String fullName) {
        transaction.executeWithoutResult(status -> {
            users.updateFullName(userId, fullName.trim().replaceAll("\\s+", " "), clock.instant());
            // The fact, not the name: the audit holds no personal data.
            audit.record(AuditEvent.success(userId, "PROFILE_UPDATED", "USER", userId).with(Map.of("field", "fullName")));
        });
        return users.findById(userId)
                .map(user -> new UserView(user.id(), user.email(), user.fullName(), users.roles(user.id()), user.createdAt()));
    }

    /**
     * Changes the password and ends every session (FR-ID-07). The hashes are computed outside any
     * transaction, like at login. A wrong current password counts as a failed login and can lock the
     * sign-in: otherwise a stolen session could try passwords here without limit.
     */
    public PasswordChangeResult changePassword(UUID userId, String currentPassword, String newPassword) {
        StoredUser user = users.findById(userId).filter(StoredUser::isActive).orElse(null);
        if (user == null) {
            return new PasswordChangeResult.CurrentPasswordIncorrect();
        }
        if (user.isLockedAt(clock.instant())) {
            return new PasswordChangeResult.Locked(Objects.requireNonNull(user.lockedUntil()));
        }
        Verification verification = hashing.verify(currentPassword, user.passwordHash());
        if (verification == Verification.BUSY) {
            return new PasswordChangeResult.Busy();
        }
        if (verification == Verification.MISMATCH) {
            Optional<Instant> lockedUntil = Objects.requireNonNull(transaction.execute(status -> {
                Instant now = clock.instant();
                Optional<Instant> locked = users.recordFailedLogin(user.id(), now, properties.maxFailedLogins(),
                        now.plus(properties.lockout()));
                audit.record(AuditEvent.failure(user.id(), "PASSWORD_CHANGE_FAILED", "USER", user.id())
                        .with(Map.of("reason", "WRONG_CURRENT_PASSWORD", "lockedNow", locked.isPresent())));
                return locked;
            }));
            return lockedUntil.<PasswordChangeResult>map(PasswordChangeResult.Locked::new)
                    .orElseGet(PasswordChangeResult.CurrentPasswordIncorrect::new);
        }
        Optional<String> newHash = hashing.hash(newPassword);
        if (newHash.isEmpty()) {
            return new PasswordChangeResult.Busy();
        }
        // Conditional on the hash just verified: if another change committed meanwhile, this one verified
        // a password that is no longer the current one, and changes nothing.
        boolean changed = Boolean.TRUE.equals(transaction.execute(status -> {
            boolean updated = users.changePassword(user.id(), user.passwordHash(), newHash.get(), clock.instant());
            if (updated) {
                audit.record(AuditEvent.success(user.id(), "PASSWORD_CHANGED", "USER", user.id()));
            }
            return updated;
        }));
        return changed ? new PasswordChangeResult.Changed() : new PasswordChangeResult.CurrentPasswordIncorrect();
    }
}
