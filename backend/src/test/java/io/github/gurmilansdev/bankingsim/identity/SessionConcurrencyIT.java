package io.github.gurmilansdev.bankingsim.identity;

import static io.github.gurmilansdev.bankingsim.identity.IdentityClient.ORIGIN;
import static io.github.gurmilansdev.bankingsim.identity.IdentityClient.PASSWORD;
import static io.github.gurmilansdev.bankingsim.identity.IdentityClient.json;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.HexFormat;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import io.github.gurmilansdev.bankingsim.identity.IdentityClient.Signed;
import io.github.gurmilansdev.bankingsim.support.IntegrationTest;
import io.github.gurmilansdev.bankingsim.support.LockHolder;
import io.github.gurmilansdev.bankingsim.support.PgActivity;
import io.github.gurmilansdev.bankingsim.support.TestDatabase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * Sessions under concurrency, with forced interleavings (ADR-0013): the test holds the row lock a
 * concurrent revocation, refresh or password change would hold, waits until the request under test
 * is queued behind it in pg_stat_activity, then lets it go in the order it wants.
 */
@IntegrationTest
class SessionConcurrencyIT {

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private TestDatabase database;

    private IdentityClient client;

    private PgActivity activity;

    @BeforeEach
    void setUp() {
        client = new IdentityClient(mvc);
        activity = new PgActivity(database);
    }

    @Test
    void aRefreshQueuedBehindARevocationSeesItAndFails() throws Exception {
        // RC-23, revocation first: the refresh reads the family FOR SHARE, waits, then sees it revoked.
        Signed user = client.signUp();
        UUID family = familyOf(user.refreshToken());

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
                LockHolder revocation = LockHolder.rowLocks(database, """
                        UPDATE identity.refresh_token_family SET revoked_at = now(), revoked_reason = 'LOGOUT'
                        WHERE id = '%s'""".formatted(family))) {
            Future<MvcTestResult> refresh = executor.submit(() -> client.refresh(user.refreshToken(), ORIGIN));
            activity.awaitApplicationSessionsWaiting(1);
            revocation.commit();

            MvcTestResult result = refresh.get(10, TimeUnit.SECONDS);
            assertThat(result).hasStatus(401);
            assertThat(json(result).path("code").asString()).isEqualTo("REFRESH_TOKEN_INVALID");
        }
    }

    @Test
    void aSuccessorCreatedWhileTheSessionIsRevokedIsBornUnusable() throws Exception {
        // RC-23, refresh first: a refresh holds the family FOR SHARE and inserts its successor; the logout
        // waits, then revokes the one family row. The successor needs no update: its family is revoked.
        Signed user = client.signUp();
        UUID family = familyOf(user.refreshToken());
        String successor = "successor-" + UUID.randomUUID();

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
                LockHolder refreshInProgress = LockHolder.rowLocks(database,
                        "SELECT 1 FROM identity.refresh_token_family WHERE id = '%s' FOR SHARE".formatted(family))) {
            refreshInProgress.execute("""
                    INSERT INTO identity.refresh_token (id, family_id, token_hash, issued_at, expires_at)
                    VALUES (gen_random_uuid(), '%s', '%s', now(), now() + interval '7 days')"""
                    .formatted(family, sha256(successor)));
            Future<MvcTestResult> logout = executor.submit(() -> client.logout(user.refreshToken(), ORIGIN));
            activity.awaitApplicationSessionsWaiting(1);
            refreshInProgress.commit();

            assertThat(logout.get(10, TimeUnit.SECONDS)).hasStatus(204);
        }
        assertThat(client.refresh(successor, ORIGIN)).hasStatus(401);
    }

    @Test
    void aLoginRacingAPasswordChangeIsRefused() throws Exception {
        // RC-24: the password is verified outside the transaction; meanwhile the security version
        // changes. The login re-reads the user FOR SHARE in its transaction and refuses the session.
        Signed user = client.signUp();

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
                LockHolder passwordChange = LockHolder.rowLocks(database, """
                        UPDATE identity.app_user SET security_version = security_version + 1
                        WHERE email = '%s'""".formatted(user.email()))) {
            Future<MvcTestResult> login = executor.submit(() -> client.login(user.email(), PASSWORD));
            activity.awaitApplicationSessionsWaiting(1);
            passwordChange.commit();

            MvcTestResult result = login.get(10, TimeUnit.SECONDS);
            assertThat(result).hasStatus(401);
            assertThat(json(result).path("code").asString()).isEqualTo("INVALID_CREDENTIALS");
        }
        assertThat(client.login(user.email(), PASSWORD)).as("a new login sees the new version").hasStatusOk();
    }

    private UUID familyOf(String refreshToken) throws Exception {
        try (Connection app = database.connectAsApp();
                PreparedStatement query = app.prepareStatement(
                        "SELECT family_id FROM identity.refresh_token WHERE token_hash = ?")) {
            query.setString(1, sha256(refreshToken));
            try (ResultSet result = query.executeQuery()) {
                result.next();
                return result.getObject(1, UUID.class);
            }
        }
    }

    private static String sha256(String value) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    }
}
