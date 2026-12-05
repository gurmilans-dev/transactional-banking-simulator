package io.github.gurmilansdev.bankingsim.identity;

import static io.github.gurmilansdev.bankingsim.identity.IdentityClient.ORIGIN;
import static io.github.gurmilansdev.bankingsim.identity.IdentityClient.json;
import static io.github.gurmilansdev.bankingsim.identity.IdentityClient.refreshCookie;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import io.github.gurmilansdev.bankingsim.identity.IdentityClient.Signed;
import io.github.gurmilansdev.bankingsim.support.IntegrationTest;
import io.github.gurmilansdev.bankingsim.support.LockHolder;
import io.github.gurmilansdev.bankingsim.support.PgActivity;
import io.github.gurmilansdev.bankingsim.support.TestClock;
import io.github.gurmilansdev.bankingsim.support.TestDatabase;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * A consumed refresh token presented again (FR-ID-04, ADR-0008, DI-18): within 10 seconds a collision
 * between tabs, answered {@code REFRESH_TOKEN_ROTATED} with nothing revoked; beyond, a reuse that
 * revokes the whole session. Revocations are read from a new connection, so they were committed.
 */
@IntegrationTest
class RefreshReuseIT {

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private TestDatabase database;

    @Autowired
    private TestClock clock;

    private IdentityClient client;

    private PgActivity activity;

    @BeforeEach
    void setUp() {
        client = new IdentityClient(mvc);
        activity = new PgActivity(database);
    }

    @AfterEach
    void resetClock() {
        clock.reset();
    }

    @Test
    void aConsumedTokenWithinTheToleranceIsACollisionNotAReuse() throws Exception {
        Signed user = client.signUp();
        String successor = refreshCookie(client.refresh(user.refreshToken(), ORIGIN));

        clock.advance(Duration.ofSeconds(9));
        assertRotated(client.refresh(user.refreshToken(), ORIGIN));

        assertThat(revokedReason(user.refreshToken())).isNull();
        assertThat(client.refresh(successor, ORIGIN)).as("the winner's cookie still works").hasStatusOk();
    }

    @Test
    void aConsumedTokenBeyondTheToleranceRevokesTheWholeSession() throws Exception {
        Signed user = client.signUp();
        String successor = refreshCookie(client.refresh(user.refreshToken(), ORIGIN));

        clock.advance(Duration.ofSeconds(11));
        MvcTestResult reused = client.refresh(user.refreshToken(), ORIGIN);

        assertThat(reused).hasStatus(401);
        assertThat(json(reused).path("code").asString()).isEqualTo("REFRESH_TOKEN_INVALID");
        assertThat(revokedReason(user.refreshToken())).isEqualTo("REUSE_DETECTED");
        MvcTestResult successorAfter = client.refresh(successor, ORIGIN);
        assertThat(successorAfter).as("the successor is in the revoked family").hasStatus(401);
        assertThat(json(successorAfter).path("code").asString()).isEqualTo("REFRESH_TOKEN_INVALID");
        assertThat(client.signIn(user.email()).refreshToken()).as("the user can sign in again").isNotBlank();
    }

    @Test
    void parallelRefreshesWithOneTokenRotateItOnceAndRevokeNothing() throws Exception {
        // RC-11: tabs renewing the same session at the same moment.
        Signed user = client.signUp();
        CountDownLatch start = new CountDownLatch(1);
        List<Future<MvcTestResult>> refreshes = new ArrayList<>();
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 6; i++) {
                refreshes.add(executor.submit(() -> {
                    start.await();
                    return client.refresh(user.refreshToken(), ORIGIN);
                }));
            }
            start.countDown();
            List<MvcTestResult> winners = new ArrayList<>();
            for (Future<MvcTestResult> refresh : refreshes) {
                MvcTestResult result = refresh.get(30, TimeUnit.SECONDS);
                if (result.getResponse().getStatus() == 200) {
                    winners.add(result);
                }
                else {
                    assertRotated(result);
                }
            }
            assertThat(winners).hasSize(1);
            assertThat(revokedReason(user.refreshToken())).isNull();
            assertThat(client.refresh(refreshCookie(winners.getFirst()), ORIGIN)).hasStatusOk();
        }
    }

    @Test
    void aRefreshThatWaitedForTheWinnerAnswersRotated() throws Exception {
        // Forced order: the test consumes the token in an open transaction, as the winning refresh does.
        // The refresh under test reads it unconsumed, queues on the row at the conditional UPDATE, and
        // after the commit finds it consumed.
        Signed user = client.signUp();

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
                LockHolder winner = LockHolder.rowLocks(database, """
                        UPDATE identity.refresh_token SET consumed_at = now() WHERE token_hash = '%s'"""
                        .formatted(sha256(user.refreshToken())))) {
            Future<MvcTestResult> loser = executor.submit(() -> client.refresh(user.refreshToken(), ORIGIN));
            activity.awaitApplicationSessionsWaiting(1);
            winner.commit();

            assertRotated(loser.get(10, TimeUnit.SECONDS));
        }
        assertThat(revokedReason(user.refreshToken())).isNull();
    }

    @Test
    void parallelReusesRevokeTheSessionWithoutDeadlocking() throws Exception {
        // Each reuse goes straight to the conditional UPDATE of the family: they queue on the row. Reading
        // the family FOR SHARE first would let two of them each wait for the other's share lock.
        Signed user = client.signUp();
        client.refresh(user.refreshToken(), ORIGIN);
        clock.advance(Duration.ofSeconds(11));

        CountDownLatch start = new CountDownLatch(1);
        List<Future<MvcTestResult>> reuses = new ArrayList<>();
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 6; i++) {
                reuses.add(executor.submit(() -> {
                    start.await();
                    return client.refresh(user.refreshToken(), ORIGIN);
                }));
            }
            start.countDown();
            for (Future<MvcTestResult> reuse : reuses) {
                MvcTestResult result = reuse.get(30, TimeUnit.SECONDS);
                assertThat(result).hasStatus(401);
                assertThat(json(result).path("code").asString()).isEqualTo("REFRESH_TOKEN_INVALID");
            }
        }
        assertThat(revokedReason(user.refreshToken())).isEqualTo("REUSE_DETECTED");
    }

    /** 401 REFRESH_TOKEN_ROTATED without Set-Cookie: the browser keeps the cookie the winner set. */
    private static void assertRotated(MvcTestResult result) {
        assertThat(result).hasStatus(401);
        assertThat(json(result).path("code").asString()).isEqualTo("REFRESH_TOKEN_ROTATED");
        assertThat(result.getResponse().getHeader("Set-Cookie")).isNull();
    }

    /** The revocation reason of the token's session, from a new connection; null if not revoked. */
    private @Nullable String revokedReason(String refreshToken) throws Exception {
        try (Connection app = database.connectAsApp();
                PreparedStatement query = app.prepareStatement("""
                        SELECT f.revoked_reason FROM identity.refresh_token t
                        JOIN identity.refresh_token_family f ON f.id = t.family_id
                        WHERE t.token_hash = ?""")) {
            query.setString(1, sha256(refreshToken));
            try (ResultSet result = query.executeQuery()) {
                result.next();
                return result.getString(1);
            }
        }
    }

    private static String sha256(String value) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    }
}
