package io.github.gurmilansdev.bankingsim.identity;

import static io.github.gurmilansdev.bankingsim.identity.IdentityClient.ORIGIN;
import static io.github.gurmilansdev.bankingsim.identity.IdentityClient.PASSWORD;
import static io.github.gurmilansdev.bankingsim.identity.IdentityClient.json;
import static io.github.gurmilansdev.bankingsim.identity.IdentityClient.refreshCookie;
import static io.github.gurmilansdev.bankingsim.identity.IdentityClient.uniqueEmail;
import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import io.github.gurmilansdev.bankingsim.identity.IdentityClient.Signed;
import io.github.gurmilansdev.bankingsim.support.IntegrationTest;
import io.github.gurmilansdev.bankingsim.support.TestDatabase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

/** Registration, login, refresh and logout through the real security chain (ADR-0008). */
@IntegrationTest
class AuthenticationIT {

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private TestDatabase database;

    private IdentityClient client;

    @BeforeEach
    void client() {
        client = new IdentityClient(mvc);
    }

    @Test
    void aNewUserRegistersSignsInAndReadsTheirProfile() {
        String email = uniqueEmail();

        MvcTestResult registered = client.register(email, PASSWORD);
        assertThat(registered).hasStatus(201).hasHeader("Location", "/api/v1/me");
        assertThat(json(registered).path("roles").get(0).asString()).isEqualTo("CUSTOMER");

        MvcTestResult login = client.login(email.toUpperCase(Locale.ROOT), PASSWORD);
        assertThat(login).hasStatusOk();
        assertThat(login.getResponse().getHeader("Cache-Control")).contains("no-store");
        assertThat(login.getResponse().getHeader("Set-Cookie"))
                .startsWith("fb_refresh=")
                .contains("Path=/api/v1/auth", "HttpOnly", "Secure", "SameSite=Strict");
        JsonNode tokens = json(login);
        assertThat(tokens.path("tokenType").asString()).isEqualTo("Bearer");
        assertThat(tokens.path("expiresIn").asLong()).isEqualTo(600);

        MvcTestResult me = client.me(tokens.path("accessToken").asString());
        assertThat(me).hasStatusOk();
        assertThat(json(me).path("email").asString()).isEqualTo(email);
        assertThat(json(me).path("createdAt").asString()).matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{3}Z");
    }

    @Test
    void thePasswordIsStoredAsAnArgon2idHash() throws SQLException {
        String email = uniqueEmail();
        client.register(email, PASSWORD);

        assertThat(single("SELECT password_hash FROM identity.app_user WHERE email = ?", email))
                .startsWith("{argon2}$argon2id$v=19$");
    }

    @Test
    void anEmailIsRegisteredOnceWhateverItsCase() {
        String email = uniqueEmail();
        client.register(email, PASSWORD);

        MvcTestResult again = client.register(email.toUpperCase(Locale.ROOT), PASSWORD);

        assertThat(again).hasStatus(409);
        assertThat(json(again).path("code").asString()).isEqualTo("EMAIL_ALREADY_REGISTERED");
    }

    @Test
    void anUnknownEmailAndAWrongPasswordGetTheSameAnswer() {
        Signed user = client.signUp();

        MvcTestResult wrongPassword = client.login(user.email(), "not-the-password-at-all");
        MvcTestResult unknownEmail = client.login(uniqueEmail(), PASSWORD);

        for (MvcTestResult result : List.of(wrongPassword, unknownEmail)) {
            assertThat(result).hasStatus(401);
            assertThat(json(result).path("code").asString()).isEqualTo("INVALID_CREDENTIALS");
            assertThat(json(result).path("detail").asString()).isEqualTo("Invalid email or password.");
        }
    }

    @Test
    void parallelFailedLoginsAreAllCountedAndTheCountSurvivesThe401() throws Exception {
        // RC-12: an atomic increment, committed although the answer is 401. Four, one below the lockout
        // (LoginLockoutIT covers the fifth).
        Signed user = client.signUp();
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> attempts = new ArrayList<>();
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 4; i++) {
                attempts.add(executor.submit(() -> {
                    start.await();
                    return client.login(user.email(), "wrong-password-" + Thread.currentThread().threadId())
                            .getResponse().getStatus();
                }));
            }
            start.countDown();
            for (Future<Integer> attempt : attempts) {
                assertThat(attempt.get()).isEqualTo(401);
            }
        }

        assertThat(single("SELECT failed_login_count::text FROM identity.app_user WHERE email = ?", user.email()))
                .isEqualTo("4");
    }

    @Test
    void parallelRegistrationsOfOneEmailCreateOneUser() throws Exception {
        // RC-09: the unique index on lower(email) lets exactly one in.
        String email = uniqueEmail();
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> registrations = new ArrayList<>();
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 6; i++) {
                String variant = (i % 2 == 0) ? email : email.toUpperCase(Locale.ROOT);
                registrations.add(executor.submit(() -> {
                    start.await();
                    return client.register(variant, PASSWORD).getResponse().getStatus();
                }));
            }
            start.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> registration : registrations) {
                statuses.add(registration.get());
            }
            assertThat(statuses).containsOnlyOnce(201).containsOnly(201, 409);
        }
        assertThat(single("SELECT count(*)::text FROM identity.app_user WHERE lower(email) = ?", email)).isEqualTo("1");
    }

    @Test
    void aRefreshRotatesTheTokenAndTheOldOneNoLongerWorks() {
        Signed user = client.signUp();

        MvcTestResult refreshed = client.refresh(user.refreshToken(), ORIGIN);
        assertThat(refreshed).hasStatusOk();
        String successor = refreshCookie(refreshed);
        assertThat(successor).isNotEqualTo(user.refreshToken());
        assertThat(client.me(json(refreshed).path("accessToken").asString())).hasStatusOk();

        // At once: another tab's collision, not a reuse (RefreshReuseIT covers the tolerance).
        MvcTestResult again = client.refresh(user.refreshToken(), ORIGIN);
        assertThat(again).hasStatus(401);
        assertThat(json(again).path("code").asString()).isEqualTo("REFRESH_TOKEN_ROTATED");
        assertThat(again.getResponse().getHeader("Set-Cookie")).isNull();
        assertThat(client.refresh(successor, ORIGIN)).hasStatusOk();
    }

    @Test
    void logoutRevokesTheWholeSession() {
        Signed user = client.signUp();
        String successor = refreshCookie(client.refresh(user.refreshToken(), ORIGIN));

        MvcTestResult logout = client.logout(successor, ORIGIN);
        assertThat(logout).hasStatus(204);
        assertThat(logout.getResponse().getHeader("Set-Cookie")).contains("fb_refresh=;", "Max-Age=0");

        assertThat(client.refresh(successor, ORIGIN)).hasStatus(401);
        assertThat(client.logout(successor, ORIGIN)).as("logging out twice").hasStatus(204);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = { "null", "https://evil.example", "http://localhost:8080" })
    void refreshAndLogoutRequireTheApplicationOrigin(String origin) {
        Signed user = client.signUp();

        for (MvcTestResult result : List.of(client.refresh(user.refreshToken(), origin),
                client.logout(user.refreshToken(), origin))) {
            assertThat(result).hasStatus(403);
            assertThat(json(result).path("code").asString()).isEqualTo("ORIGIN_NOT_ALLOWED");
        }
        assertThat(client.refresh(user.refreshToken(), ORIGIN)).as("the session is untouched").hasStatusOk();
    }

    @Test
    void nothingOutsideAuthAnswersWithoutAToken() {
        assertThat(mvc.get().uri("/api/v1/me")).hasStatus(401).hasHeader("WWW-Authenticate", "Bearer");
        assertThat(mvc.get().uri("/api/v1/accounts")).hasStatus(401);
        assertThat(mvc.get().uri("/api/v1/me").header("Authorization", "Bearer not-a-jwt")).hasStatus(401);
    }

    private String single(String sql, String parameter) throws SQLException {
        try (Connection app = database.connectAsApp(); PreparedStatement statement = app.prepareStatement(sql)) {
            statement.setString(1, parameter);
            try (ResultSet result = statement.executeQuery()) {
                result.next();
                return result.getString(1);
            }
        }
    }
}
