package io.github.gurmilansdev.bankingsim.identity.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import io.github.gurmilansdev.bankingsim.platform.security.Role;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Users and roles, in explicit SQL: the locking clauses and the atomic updates of the login are the
 * point of this code, so they are written out rather than generated.
 */
@Repository
public class UserStore {

    private static final String COLUMNS = """
            id, email, password_hash, full_name, status, failed_login_count, locked_until, security_version, \
            created_at""";

    private final JdbcClient jdbc;

    UserStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** The email must be lower case: the unique index is on {@code lower(email)}. */
    public void insert(UUID id, String email, String passwordHash, String fullName, Instant now) {
        jdbc.sql("""
                INSERT INTO identity.app_user (id, email, password_hash, full_name, status, created_at, updated_at)
                VALUES (:id, :email, :hash, :name, 'ACTIVE', :now, :now)""")
                .param("id", id).param("email", email).param("hash", passwordHash).param("name", fullName)
                .param("now", Timestamp.from(now))
                .update();
    }

    public void addRole(UUID userId, Role role) {
        jdbc.sql("INSERT INTO identity.user_role (user_id, role) VALUES (:id, :role)")
                .param("id", userId).param("role", role.name())
                .update();
    }

    public Optional<StoredUser> findByEmail(String email) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM identity.app_user WHERE lower(email) = lower(:email)")
                .param("email", email)
                .query(UserStore::user)
                .optional();
    }

    /** The full names of these users, in one query: the holder names of a whole response (DI-33). */
    public Map<UUID, String> fullNamesOf(Collection<UUID> ids) {
        Map<UUID, String> names = new HashMap<>();
        jdbc.sql("SELECT id, full_name FROM identity.app_user WHERE id IN (:ids)")
                .param("ids", ids)
                .query((RowCallbackHandler) row -> names.put(row.getObject("id", UUID.class), row.getString("full_name")));
        return names;
    }

    public Optional<StoredUser> findById(UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM identity.app_user WHERE id = :id")
                .param("id", id)
                .query(UserStore::user)
                .optional();
    }

    /**
     * Reads the user and keeps it from changing until the end of the transaction: {@code FOR SHARE}
     * conflicts with the {@code UPDATE} of a password change or a disabling (RC-23, RC-24), but not
     * with other {@code FOR SHARE} readers.
     */
    public Optional<StoredUser> findByIdForShare(UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM identity.app_user WHERE id = :id FOR SHARE")
                .param("id", id)
                .query(UserStore::user)
                .optional();
    }

    /**
     * Records a failed login, and locks the sign-in at the {@code maxFailures}-th consecutive one
     * (FR-ID-06). One atomic statement, never "read, add one, write back" (RC-12): concurrent failures
     * queue on the row, and each one sees the count the previous one left. The failure that locks
     * resets the count, so after the lockout the user has {@code maxFailures} new attempts.
     *
     * <p>A failure while the sign-in is locked changes nothing, so hammering a locked account does
     * not extend its lockout.
     *
     * @return the end of the lockout, if the sign-in is locked now, by this failure or a concurrent one
     */
    public Optional<Instant> recordFailedLogin(UUID id, Instant now, int maxFailures, Instant lockUntil) {
        // In SET every expression reads the row as it was before the update: both CASEs see the same count.
        List<Optional<Instant>> updated = jdbc.sql("""
                UPDATE identity.app_user
                SET failed_login_count = CASE WHEN failed_login_count + 1 >= :max THEN 0
                                              ELSE failed_login_count + 1 END,
                    locked_until = CASE WHEN failed_login_count + 1 >= :max THEN :until ELSE locked_until END,
                    updated_at = :now
                WHERE id = :id AND (locked_until IS NULL OR locked_until <= :now)
                RETURNING locked_until""")
                .param("id", id).param("max", maxFailures).param("now", Timestamp.from(now))
                .param("until", Timestamp.from(lockUntil))
                .query((row, number) -> Optional.ofNullable(instant(row.getTimestamp("locked_until"))))
                .list();
        Optional<Instant> lockedUntil = updated.isEmpty()
                // No row updated: a concurrent failure locked the sign-in after this one read the user.
                ? jdbc.sql("SELECT locked_until FROM identity.app_user WHERE id = :id").param("id", id)
                        .query((row, number) -> Optional.ofNullable(instant(row.getTimestamp("locked_until"))))
                        .single()
                : updated.getFirst();
        return lockedUntil.filter(now::isBefore);
    }

    public void updateFullName(UUID id, String fullName, Instant now) {
        jdbc.sql("UPDATE identity.app_user SET full_name = :name, updated_at = :now WHERE id = :id")
                .param("id", id).param("name", fullName).param("now", Timestamp.from(now))
                .update();
    }

    /**
     * Replaces the password only if the stored hash is still the one that was verified, and raises the
     * security version in the same statement: every session and every access token issued before
     * becomes outdated at once (ADR-0008). Of two concurrent changes, exactly one finds its hash.
     *
     * @return whether the password was changed
     */
    public boolean changePassword(UUID id, String verifiedHash, String newHash, Instant now) {
        return jdbc.sql("""
                UPDATE identity.app_user
                SET password_hash = :newHash, security_version = security_version + 1,
                    failed_login_count = 0, locked_until = NULL, updated_at = :now
                WHERE id = :id AND password_hash = :verifiedHash AND status = 'ACTIVE'""")
                .param("id", id).param("verifiedHash", verifiedHash).param("newHash", newHash)
                .param("now", Timestamp.from(now))
                .update() == 1;
    }

    /** A successful login: the next lockout needs {@code maxFailures} new consecutive failures. */
    public void resetFailedLogins(UUID id, Instant now) {
        jdbc.sql("""
                UPDATE identity.app_user SET failed_login_count = 0, locked_until = NULL, updated_at = :now
                WHERE id = :id AND (failed_login_count <> 0 OR locked_until IS NOT NULL)""")
                .param("id", id).param("now", Timestamp.from(now))
                .update();
    }

    public Set<Role> roles(UUID userId) {
        Set<Role> roles = EnumSet.noneOf(Role.class);
        jdbc.sql("SELECT role FROM identity.user_role WHERE user_id = :id")
                .param("id", userId)
                .query(String.class)
                .list()
                .forEach(role -> roles.add(Role.valueOf(role)));
        return roles;
    }

    private static StoredUser user(ResultSet row, int number) throws SQLException {
        return new StoredUser(row.getObject("id", UUID.class), row.getString("email"), row.getString("password_hash"),
                row.getString("full_name"), row.getString("status"), row.getInt("failed_login_count"),
                instant(row.getTimestamp("locked_until")), row.getLong("security_version"),
                row.getTimestamp("created_at").toInstant());
    }

    private static @Nullable Instant instant(@Nullable Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }

    public record StoredUser(UUID id, String email, String passwordHash, String fullName, String status,
            int failedLoginCount, @Nullable Instant lockedUntil, long securityVersion, Instant createdAt) {

        public boolean isActive() {
            return "ACTIVE".equals(status);
        }

        /** The lockout is not a status: it is a {@code locked_until} in the future (domain model §6). */
        public boolean isLockedAt(Instant now) {
            return lockedUntil != null && now.isBefore(lockedUntil);
        }
    }
}
