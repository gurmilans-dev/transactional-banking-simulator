package io.github.gurmilansdev.bankingsim.identity;

import static io.github.gurmilansdev.bankingsim.identity.IdentityClient.ORIGIN;
import static io.github.gurmilansdev.bankingsim.identity.IdentityClient.PASSWORD;
import static io.github.gurmilansdev.bankingsim.identity.IdentityClient.json;
import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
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
 * The lockout after five consecutive failed logins (FR-ID-06, ADR-0008): its exact trigger under
 * concurrency, its end, and what it must not do, such as signing out the sessions of the account
 * someone else has locked.
 */
@IntegrationTest
class LoginLockoutIT {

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
    void theFifthConsecutiveFailureLocksTheSignInEvenForTheRightPassword() throws SQLException {
        Signed user = client.signUp();
        for (int attempt = 1; attempt <= 4; attempt++) {
            assertThat(client.login(user.email(), "wrong-password-" + attempt)).hasStatus(401);
        }

        assertLocked(client.login(user.email(), "wrong-password-5"));
        assertLocked(client.login(user.email(), PASSWORD));

        // Committed although the answers were 401 and 429: read from a new connection.
        assertThat(column("locked_until IS NOT NULL", user)).isEqualTo("true");
        assertThat(column("failed_login_count", user)).as("the count starts again after the lockout").isEqualTo("0");
    }

    @Test
    void theLockoutLastsFifteenMinutesThenTheCountStartsAgain() throws SQLException {
        Signed user = client.signUp();
        lockOut(user);

        clock.advance(Duration.ofMinutes(14).plusSeconds(58));
        assertLocked(client.login(user.email(), PASSWORD));

        clock.advance(Duration.ofSeconds(3));
        assertThat(client.login(user.email(), "wrong-password")).as("one failure does not lock again").hasStatus(401);
        assertThat(client.login(user.email(), PASSWORD)).hasStatusOk();
        assertThat(column("failed_login_count", user)).isEqualTo("0");
        assertThat(column("locked_until IS NULL", user)).isEqualTo("true");
    }

    @Test
    void aSuccessfulLoginResetsTheCount() {
        Signed user = client.signUp();
        for (int attempt = 1; attempt <= 4; attempt++) {
            client.login(user.email(), "wrong-password-" + attempt);
        }
        assertThat(client.login(user.email(), PASSWORD)).hasStatusOk();

        for (int attempt = 1; attempt <= 4; attempt++) {
            assertThat(client.login(user.email(), "wrong-password-" + attempt)).as("consecutive failures only")
                    .hasStatus(401);
        }
    }

    @Test
    void failuresWhileLockedDoNotExtendTheLockout() throws SQLException {
        Signed user = client.signUp();
        lockOut(user);
        String lockedUntil = column("locked_until", user);

        clock.advance(Duration.ofMinutes(5));
        for (int attempt = 1; attempt <= 3; attempt++) {
            assertLocked(client.login(user.email(), "wrong-password-" + attempt));
        }

        assertThat(column("locked_until", user)).isEqualTo(lockedUntil);
    }

    @Test
    void lockingAnAccountDoesNotSignOutItsSessions() {
        // Anyone who knows an email can lock its sign-in: that must not become a way to sign its owner out.
        Signed user = client.signUp();
        lockOut(user);

        assertThat(client.me(user.accessToken())).hasStatusOk();
        assertThat(client.refresh(user.refreshToken(), ORIGIN)).hasStatusOk();
    }

    @Test
    void parallelFailuresLockAtExactlyTheFifth() throws Exception {
        // RC-12: the failures queue on the row and each sees the count the previous one left. A lost
        // increment would let a fifth guess through with 401, or more.
        Signed user = client.signUp();
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> attempts = new ArrayList<>();
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 10; i++) {
                String password = "wrong-password-" + i;
                attempts.add(executor.submit(() -> {
                    start.await();
                    return client.login(user.email(), password).getResponse().getStatus();
                }));
            }
            start.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> attempt : attempts) {
                statuses.add(attempt.get(30, TimeUnit.SECONDS));
            }
            assertThat(statuses).filteredOn(status -> status == 401).hasSize(4);
            assertThat(statuses).filteredOn(status -> status == 429).hasSize(6);
        }
        assertThat(column("locked_until IS NOT NULL", user)).isEqualTo("true");
    }

    @Test
    void theRightPasswordRacingTheLockingFailureIsRefused() throws Exception {
        // The right password is verified outside the transaction; meanwhile the fifth failure locks the
        // sign-in. The login re-reads the user FOR SHARE, waits for that update, and sees the lock.
        Signed user = client.signUp();

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
                LockHolder fifthFailure = LockHolder.rowLocks(database, """
                        UPDATE identity.app_user SET locked_until = now() + interval '15 minutes', failed_login_count = 0
                        WHERE email = '%s'""".formatted(user.email()))) {
            Future<MvcTestResult> login = executor.submit(() -> client.login(user.email(), PASSWORD));
            activity.awaitApplicationSessionsWaiting(1);
            fifthFailure.commit();

            assertLocked(login.get(10, TimeUnit.SECONDS));
        }
    }

    private void lockOut(Signed user) {
        for (int attempt = 1; attempt <= 5; attempt++) {
            client.login(user.email(), "wrong-password-" + attempt);
        }
        assertLocked(client.login(user.email(), PASSWORD));
    }

    private static void assertLocked(MvcTestResult result) {
        assertThat(result).hasStatus(429);
        assertThat(json(result).path("code").asString()).isEqualTo("LOGIN_TEMPORARILY_LOCKED");
        assertThat(result.getResponse().getHeader("Set-Cookie")).isNull();
        String retryAfter = result.getResponse().getHeader("Retry-After");
        assertThat(retryAfter).isNotNull();
        assertThat(Long.parseLong(retryAfter)).as("the rest of the lockout, in seconds").isBetween(1L, 900L);
    }

    /** A column of the user, as text, read from a new connection. */
    private @Nullable String column(String expression, Signed user) throws SQLException {
        try (Connection app = database.connectAsApp();
                PreparedStatement query = app.prepareStatement(
                        "SELECT (" + expression + ")::text FROM identity.app_user WHERE email = ?")) {
            query.setString(1, user.email());
            try (ResultSet result = query.executeQuery()) {
                result.next();
                return result.getString(1);
            }
        }
    }
}
