package io.github.gurmilansdev.bankingsim.identity;

import static io.github.gurmilansdev.bankingsim.identity.IdentityClient.ORIGIN;
import static io.github.gurmilansdev.bankingsim.identity.IdentityClient.PASSWORD;
import static io.github.gurmilansdev.bankingsim.identity.IdentityClient.json;
import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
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
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * The profile and the password of the signed-in person (FR-ID-07, FR-ID-08; API specification §11.2).
 * A password change must end every session, on every device, and take the power to move money away
 * from the access tokens issued before it (NFR-S8).
 */
@IntegrationTest
class ProfileIT {

    private static final String NEW_PASSWORD = "another-long-test-passphrase";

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
    void aPersonChangesTheirNameAndOnlyTheirs() {
        Signed anna = client.signUp("Anna Verdi");
        Signed bruno = client.signUp("Bruno Neri");

        MvcTestResult changed = client.patchProfile(anna.accessToken(), "{\"fullName\": \"  Anna   Maria Verdi \"}");

        assertThat(changed).hasStatusOk();
        assertThat(json(changed).path("fullName").asString()).isEqualTo("Anna Maria Verdi");
        assertThat(json(changed).path("email").asString()).isEqualTo(anna.email());
        assertThat(json(client.me(anna.accessToken())).path("fullName").asString()).isEqualTo("Anna Maria Verdi");
        assertThat(json(client.me(bruno.accessToken())).path("fullName").asString()).isEqualTo("Bruno Neri");
    }

    @Test
    void anInvalidNameIsRefusedAndNothingElseOfTheProfileCanBeChanged() {
        Signed user = client.signUp("Carla Bianchi");

        for (String invalid : List.of("{\"fullName\": \"   \"}", "{\"fullName\": \"Carla\\u0007Bianchi\"}",
                "{\"fullName\": \"" + "x".repeat(121) + "\"}", "{}")) {
            MvcTestResult refused = client.patchProfile(user.accessToken(), invalid);
            assertThat(refused).as(invalid).hasStatus(400);
            assertThat(json(refused).path("code").asString()).isEqualTo("VALIDATION_FAILED");
        }
        // Email, roles and identifier are not part of the request: an unknown field is refused, not ignored.
        MvcTestResult escalation = client.patchProfile(user.accessToken(),
                "{\"fullName\": \"Carla Bianchi\", \"roles\": [\"ADMIN\"], \"email\": \"other@example.com\"}");
        assertThat(escalation).hasStatus(400);
        assertThat(json(escalation).path("code").asString()).isEqualTo("MALFORMED_REQUEST");

        assertThat(mvc.patch().uri("/api/v1/me").contentType(MediaType.APPLICATION_JSON).content("{\"fullName\": \"X Y\"}"))
                .hasStatus(401);
        assertThat(json(client.me(user.accessToken())).path("fullName").asString()).isEqualTo("Carla Bianchi");
        assertThat(json(client.me(user.accessToken())).path("roles").get(0).asString()).isEqualTo("CUSTOMER");
    }

    @Test
    void aPasswordChangeEndsEverySessionAndTheOldPasswordNoLongerWorks() throws SQLException {
        Signed laptop = client.signUp();
        Signed phone = client.signIn(laptop.email());

        assertThat(client.changePassword(laptop.accessToken(), PASSWORD, NEW_PASSWORD)).hasStatus(204);

        MvcTestResult oldPassword = client.login(laptop.email(), PASSWORD);
        assertThat(oldPassword).hasStatus(401);
        assertThat(json(oldPassword).path("code").asString()).isEqualTo("INVALID_CREDENTIALS");
        for (Signed session : List.of(laptop, phone)) {
            MvcTestResult renewal = client.refresh(session.refreshToken(), ORIGIN);
            assertThat(renewal).as("a session opened before the change").hasStatus(401);
            assertThat(json(renewal).path("code").asString()).isEqualTo("REFRESH_TOKEN_INVALID");
        }
        assertThat(client.login(laptop.email(), NEW_PASSWORD)).hasStatusOk();
        assertThat(column("password_hash", laptop)).startsWith("{argon2}$argon2id$");
        assertThat(column("security_version::text", laptop)).isEqualTo("1");
    }

    @Test
    void anAccessTokenIssuedBeforeTheChangeNoLongerOpensAccountsNorChangesCredentials() {
        // NFR-S8, DI-19: the token is still valid for ten minutes, but not for the sensitive operations.
        Signed before = client.signUp();
        assertThat(client.changePassword(before.accessToken(), PASSWORD, NEW_PASSWORD)).hasStatus(204);

        MvcTestResult account = openAccount(before.accessToken());
        assertThat(account).hasStatus(401);
        assertThat(json(account).path("code").asString()).isEqualTo("ACCESS_TOKEN_OUTDATED");
        MvcTestResult again = client.changePassword(before.accessToken(), NEW_PASSWORD, "a-third-long-test-passphrase");
        assertThat(json(again).path("code").asString()).isEqualTo("ACCESS_TOKEN_OUTDATED");
        assertThat(json(client.patchProfile(before.accessToken(), "{\"fullName\": \"Mallory\"}")).path("code").asString())
                .isEqualTo("ACCESS_TOKEN_OUTDATED");

        // Reading one's own data keeps working until the token expires: the declared window.
        assertThat(client.me(before.accessToken())).hasStatusOk();

        Signed after = client.signIn(before.email(), NEW_PASSWORD);
        assertThat(openAccount(after.accessToken())).hasStatus(201);
        assertThat(client.login(before.email(), NEW_PASSWORD)).as("the refused second change changed nothing").hasStatusOk();
    }

    @Test
    void aWrongCurrentPasswordChangesNothingAndCountsAsAFailedLogin() throws SQLException {
        Signed user = client.signUp();

        MvcTestResult refused = client.changePassword(user.accessToken(), "not-the-current-password", NEW_PASSWORD);

        assertThat(refused).hasStatus(422);
        assertThat(json(refused).path("code").asString()).isEqualTo("CURRENT_PASSWORD_INCORRECT");
        assertThat(column("failed_login_count::text", user)).isEqualTo("1");
        assertThat(column("security_version::text", user)).isEqualTo("0");
        assertThat(client.refresh(user.refreshToken(), ORIGIN)).as("the session is untouched").hasStatusOk();
        assertThat(client.login(user.email(), PASSWORD)).hasStatusOk();
    }

    @Test
    void fiveWrongCurrentPasswordsLockTheChangeAndTheSignIn() {
        // Without this, a stolen session could try passwords here with no limit.
        Signed user = client.signUp();
        for (int attempt = 1; attempt <= 4; attempt++) {
            assertThat(client.changePassword(user.accessToken(), "wrong-current-" + attempt, NEW_PASSWORD)).hasStatus(422);
        }

        MvcTestResult fifth = client.changePassword(user.accessToken(), "wrong-current-5", NEW_PASSWORD);
        assertThat(fifth).hasStatus(429);
        assertThat(json(fifth).path("code").asString()).isEqualTo("LOGIN_TEMPORARILY_LOCKED");
        assertThat(Long.parseLong(fifth.getResponse().getHeader("Retry-After"))).isBetween(1L, 900L);

        assertThat(client.changePassword(user.accessToken(), PASSWORD, NEW_PASSWORD)).as("even with the right one").hasStatus(429);
        assertThat(client.login(user.email(), PASSWORD)).hasStatus(429);
    }

    @Test
    void theNewPasswordMustBeLongEnoughAndDifferentFromTheCurrentOne() {
        Signed user = client.signUp();

        for (String invalid : List.of("too-short", PASSWORD)) {
            MvcTestResult refused = client.changePassword(user.accessToken(), PASSWORD, invalid);
            assertThat(refused).as(invalid).hasStatus(400);
            assertThat(json(refused).path("code").asString()).isEqualTo("VALIDATION_FAILED");
        }
        assertThat(client.login(user.email(), PASSWORD)).hasStatusOk();
    }

    @Test
    void aChangeRacingAnotherChangeFindsItsVerifiedPasswordGone() throws Exception {
        // Forced order: another change is committed after this one verified the current password and
        // before its UPDATE. The update is conditional on the verified hash, so it changes nothing.
        Signed user = client.signUp();

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
                LockHolder otherChange = LockHolder.rowLocks(database, """
                        UPDATE identity.app_user
                        SET password_hash = '{argon2}changed-by-another-request', security_version = security_version + 1
                        WHERE email = '%s'""".formatted(user.email()))) {
            Future<MvcTestResult> change = executor.submit(() -> client.changePassword(user.accessToken(), PASSWORD, NEW_PASSWORD));
            activity.awaitApplicationSessionsWaiting(1);
            otherChange.commit();

            MvcTestResult result = change.get(10, TimeUnit.SECONDS);
            assertThat(result).hasStatus(422);
            assertThat(json(result).path("code").asString()).isEqualTo("CURRENT_PASSWORD_INCORRECT");
        }
        assertThat(column("password_hash", user)).isEqualTo("{argon2}changed-by-another-request");
        assertThat(column("security_version::text", user)).as("raised once, by the change that won").isEqualTo("1");
    }

    private MvcTestResult openAccount(String accessToken) {
        return mvc.post().uri("/api/v1/accounts").header("Authorization", "Bearer " + accessToken)
                .header("Idempotency-Key", UUID.randomUUID().toString()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"product\": \"CHECKING\"}").exchange();
    }

    /** A column of the user, as text, read from a new connection. */
    private String column(String expression, Signed user) throws SQLException {
        try (Connection app = database.connectAsApp();
                PreparedStatement query = app.prepareStatement(
                        "SELECT " + expression + " FROM identity.app_user WHERE email = ?")) {
            query.setString(1, user.email());
            try (ResultSet result = query.executeQuery()) {
                result.next();
                return result.getString(1);
            }
        }
    }
}
