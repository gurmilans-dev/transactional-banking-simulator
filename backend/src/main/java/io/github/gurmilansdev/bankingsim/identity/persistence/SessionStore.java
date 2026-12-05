package io.github.gurmilansdev.bankingsim.identity.persistence;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Session families and refresh tokens (domain model §4.1). Revoking a session updates one row,
 * the family's: a successor inserted concurrently is born in a revoked family (ADR-0008).
 */
@Repository
public class SessionStore {

    private final JdbcClient jdbc;

    SessionStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void createFamily(UUID id, UUID userId, long securityVersion, Instant now, Instant expiresAt) {
        jdbc.sql("""
                INSERT INTO identity.refresh_token_family (id, user_id, security_version, created_at, expires_at)
                VALUES (:id, :user, :version, :now, :expires)""")
                .param("id", id).param("user", userId).param("version", securityVersion)
                .param("now", Timestamp.from(now)).param("expires", Timestamp.from(expiresAt))
                .update();
    }

    public void insertToken(UUID id, UUID familyId, String tokenHash, Instant now, Instant expiresAt) {
        jdbc.sql("""
                INSERT INTO identity.refresh_token (id, family_id, token_hash, issued_at, expires_at)
                VALUES (:id, :family, :hash, :now, :expires)""")
                .param("id", id).param("family", familyId).param("hash", tokenHash)
                .param("now", Timestamp.from(now)).param("expires", Timestamp.from(expiresAt))
                .update();
    }

    public Optional<StoredToken> findToken(String tokenHash) {
        return jdbc.sql("""
                SELECT id, family_id, expires_at, consumed_at FROM identity.refresh_token WHERE token_hash = :hash""")
                .param("hash", tokenHash)
                .query((row, number) -> new StoredToken(row.getObject("id", UUID.class),
                        row.getObject("family_id", UUID.class), row.getTimestamp("expires_at").toInstant(),
                        instant(row.getTimestamp("consumed_at"))))
                .optional();
    }

    /** {@code FOR SHARE}: a concurrent revocation (an UPDATE of this row) waits, or is waited for. */
    public Optional<StoredFamily> findFamilyForShare(UUID familyId) {
        return jdbc.sql("""
                SELECT id, user_id, security_version, expires_at, revoked_at
                FROM identity.refresh_token_family WHERE id = :id FOR SHARE""")
                .param("id", familyId)
                .query((row, number) -> new StoredFamily(row.getObject("id", UUID.class),
                        row.getObject("user_id", UUID.class), row.getLong("security_version"),
                        row.getTimestamp("expires_at").toInstant(), instant(row.getTimestamp("revoked_at"))))
                .optional();
    }

    /** Consumes the token only if nobody did it before: exactly one concurrent refresh wins (INV-15). */
    public boolean consume(UUID tokenId, Instant now) {
        return jdbc.sql("""
                UPDATE identity.refresh_token SET consumed_at = :now WHERE id = :id AND consumed_at IS NULL""")
                .param("id", tokenId).param("now", Timestamp.from(now))
                .update() == 1;
    }

    /**
     * Revokes a session, if not revoked yet: one conditional {@code UPDATE}, so two concurrent revocations
     * queue on the row and the second finds it revoked.
     *
     * @return whether this call revoked it
     */
    public boolean revokeFamily(UUID familyId, String reason, Instant now) {
        return jdbc.sql("""
                UPDATE identity.refresh_token_family
                SET revoked_at = :now, revoked_reason = :reason
                WHERE id = :id AND revoked_at IS NULL""")
                .param("id", familyId).param("reason", reason).param("now", Timestamp.from(now))
                .update() == 1;
    }

    /**
     * Revokes the session the token belongs to, if not revoked yet.
     *
     * @return the session this call revoked; empty if the token is unknown or the session was already revoked
     */
    public Optional<RevokedSession> revokeFamilyOf(String tokenHash, String reason, Instant now) {
        return jdbc.sql("""
                UPDATE identity.refresh_token_family
                SET revoked_at = :now, revoked_reason = :reason
                WHERE id = (SELECT family_id FROM identity.refresh_token WHERE token_hash = :hash)
                  AND revoked_at IS NULL
                RETURNING id, user_id""")
                .param("hash", tokenHash).param("reason", reason).param("now", Timestamp.from(now))
                .query((row, number) -> new RevokedSession(row.getObject("id", UUID.class), row.getObject("user_id", UUID.class)))
                .optional();
    }

    private static @Nullable Instant instant(@Nullable Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }

    public record RevokedSession(UUID familyId, UUID userId) {
    }

    public record StoredToken(UUID id, UUID familyId, Instant expiresAt, @Nullable Instant consumedAt) {
    }

    public record StoredFamily(UUID id, UUID userId, long securityVersion, Instant expiresAt,
            @Nullable Instant revokedAt) {
    }
}
