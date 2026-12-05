package io.github.gurmilansdev.bankingsim.audit;

import static io.github.gurmilansdev.bankingsim.identity.IdentityClient.ORIGIN;
import static io.github.gurmilansdev.bankingsim.identity.IdentityClient.PASSWORD;
import static io.github.gurmilansdev.bankingsim.identity.IdentityClient.json;
import static io.github.gurmilansdev.bankingsim.identity.IdentityClient.refreshCookie;
import static io.github.gurmilansdev.bankingsim.identity.IdentityClient.uniqueEmail;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import io.github.gurmilansdev.bankingsim.identity.IdentityClient;
import io.github.gurmilansdev.bankingsim.identity.IdentityClient.Signed;
import io.github.gurmilansdev.bankingsim.ledger.Channel;
import io.github.gurmilansdev.bankingsim.ledger.LedgerPostingApi;
import io.github.gurmilansdev.bankingsim.ledger.PostingCommand;
import io.github.gurmilansdev.bankingsim.shared.Money;
import io.github.gurmilansdev.bankingsim.support.IntegrationTest;
import io.github.gurmilansdev.bankingsim.support.TestClock;
import io.github.gurmilansdev.bankingsim.support.TestDatabase;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The audit log (ADR-0012, INV-16): a confirmed action always has its entry and an undone one never
 * has an entry of success; negative outcomes are recorded too; the entries cannot be changed; and
 * they hold identifiers and facts, never personal data. Entries are read from a new connection.
 */
@IntegrationTest
class AuditIT {

    private static final String INSUFFICIENT_PRIVILEGE = "42501";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private TestDatabase database;

    @Autowired
    private AuditLog audit;

    @Autowired
    private LedgerPostingApi posting;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private TestClock clock;

    private IdentityClient client;

    @BeforeEach
    void setUp() {
        client = new IdentityClient(mvc);
    }

    @AfterEach
    void resetClock() {
        clock.reset();
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
            "UPDATE audit.audit_event SET outcome = 'SUCCESS'",
            "UPDATE audit.audit_event SET details = '{}'",
            "DELETE FROM audit.audit_event",
            "TRUNCATE audit.audit_event" })
    void theApplicationCanNeverChangeNorDeleteAnEntry(String sql) throws SQLException {
        // INV-16: by privilege, not by convention.
        try (Connection app = database.connectAsApp(); Statement statement = app.createStatement()) {
            assertThatThrownBy(() -> statement.execute(sql))
                    .isInstanceOfSatisfying(SQLException.class,
                            ex -> assertThat(ex.getSQLState()).isEqualTo(INSUFFICIENT_PRIVILEGE));
        }
    }

    @Test
    void aTransferLeavesOneEntryWithItsActorRolesAndRequest() throws SQLException {
        Signed alice = client.signUp("Alice Auditata");
        Signed bob = client.signUp();
        String from = fundedAccount(alice, 10_000);
        String to = accountNumber(bob, openedAccount(bob));
        String requestId = "audit-" + UUID.randomUUID();

        MvcTestResult created = transfer(alice, from, to, "25.00", requestId);
        assertThat(created).hasStatus(201);
        String transferId = json(created).path("id").asString();

        List<Entry> entries = entries("target_type = 'TRANSFER' AND target_id = ?", transferId);
        assertThat(entries).hasSize(1);
        Entry entry = entries.getFirst();
        assertThat(entry.action()).isEqualTo("TRANSFER_POSTED");
        assertThat(entry.outcome()).isEqualTo("SUCCESS");
        assertThat(entry.actor()).isEqualTo(alice.userId());
        assertThat(entry.roles()).isEqualTo("CUSTOMER");
        assertThat(entry.requestId()).isEqualTo(requestId);
        assertThat(entry.details().path("amountMinor").asLong()).isEqualTo(2500);
        assertThat(entry.details().path("currency").asString()).isEqualTo("EUR");
        assertThat(entry.raw()).as("identifiers and facts, no personal data").doesNotContain("Auditata", alice.email());
    }

    @Test
    void aPostingThatIsRolledBackLeavesNoEntryOfSuccess() throws SQLException {
        // The entry is written in the transaction of the action: undone with it.
        Signed owner = client.signUp();
        UUID account = UUID.fromString(openedAccount(owner));
        UUID operator = UUID.randomUUID();
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);

        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
            posting.post(new PostingCommand.Deposit(account, Money.of(5_000, "EUR"), Channel.OPERATOR, operator, "undone", null));
            throw new IllegalStateException("something fails later in the same transaction");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(entries("actor_user_id = ?::uuid", operator.toString())).isEmpty();

        posting.post(new PostingCommand.Deposit(account, Money.of(5_000, "EUR"), Channel.OPERATOR, operator, "kept", null));
        assertThat(entries("actor_user_id = ?::uuid", operator.toString())).extracting(Entry::action)
                .containsExactly("TRANSFER_POSTED");
    }

    @Test
    void aRefusedTransferIsRecordedAsAFailureAfterItsRollback() throws SQLException {
        Signed alice = client.signUp();
        Signed bob = client.signUp();
        String from = fundedAccount(alice, 1_000);
        String to = accountNumber(bob, openedAccount(bob));

        MvcTestResult refused = transfer(alice, from, to, "50.00", "audit-" + UUID.randomUUID());
        assertThat(json(refused).path("code").asString()).isEqualTo("INSUFFICIENT_FUNDS");

        List<Entry> rejected = entries("actor_user_id = ?::uuid AND action = 'TRANSFER_REJECTED'", alice.userId());
        assertThat(rejected).hasSize(1);
        assertThat(rejected.getFirst().outcome()).isEqualTo("FAILURE");
        assertThat(rejected.getFirst().targetId()).isEqualTo(from);
        assertThat(rejected.getFirst().details().path("code").asString()).isEqualTo("INSUFFICIENT_FUNDS");
        assertThat(entries("actor_user_id = ?::uuid AND action = 'TRANSFER_POSTED'", alice.userId())).isEmpty();
    }

    @Test
    void failedLoginsAndTheLockoutAreRecordedAlthoughTheAnswersAre401And429() throws SQLException {
        Signed user = client.signUp();
        for (int attempt = 1; attempt <= 5; attempt++) {
            client.login(user.email(), "wrong-password-" + attempt);
        }
        assertThat(client.login(user.email(), PASSWORD)).hasStatus(429);

        List<Entry> failures = entries("target_type = 'USER' AND target_id = ? AND outcome = 'FAILURE'", user.userId());
        assertThat(failures).extracting(Entry::action)
                .containsExactly("LOGIN_FAILED", "LOGIN_FAILED", "LOGIN_FAILED", "LOGIN_FAILED", "LOGIN_FAILED", "LOGIN_REFUSED");
        assertThat(failures).extracting(entry -> entry.details().path("lockedNow").asBoolean(false))
                .containsExactly(false, false, false, false, true, false);
        assertThat(failures.getLast().details().path("reason").asString()).isEqualTo("LOCKED");
        // Whoever is guessing is not the user: the user is the target, never the actor.
        assertThat(failures).allSatisfy(entry -> assertThat(entry.actor()).isNull());
    }

    @Test
    void aLoginWithAnUnknownEmailLeavesATraceWithoutTheEmail() throws SQLException {
        String email = uniqueEmail();
        String requestId = "audit-" + UUID.randomUUID();

        MvcTestResult result = mvc.post().uri("/api/v1/auth/login").header("X-Request-Id", requestId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\": \"%s\", \"password\": \"%s\"}".formatted(email, PASSWORD)).exchange();
        assertThat(result).hasStatus(401);

        List<Entry> entries = entries("request_id = ?", requestId);
        assertThat(entries).hasSize(1);
        assertThat(entries.getFirst().action()).isEqualTo("LOGIN_FAILED");
        assertThat(entries.getFirst().details().path("reason").asString()).isEqualTo("UNKNOWN_EMAIL");
        assertThat(entries.getFirst().targetId()).isNull();
        assertThat(entries.getFirst().raw()).doesNotContain(email);
    }

    @Test
    void aRefreshTokenReusedBeyondTheToleranceLeavesATraceWithTheRevocation() throws Exception {
        // US-02: "tutte le sessioni della stessa famiglia vengono revocate e l'evento finisce nell'audit".
        Signed user = client.signUp();
        client.refresh(user.refreshToken(), ORIGIN);
        clock.advance(Duration.ofSeconds(11));

        assertThat(client.refresh(user.refreshToken(), ORIGIN)).hasStatus(401);

        List<Entry> reuse = entries("action = 'REFRESH_TOKEN_REUSED' AND target_id = ?", familyOf(user.userId()));
        assertThat(reuse).hasSize(1);
        assertThat(reuse.getFirst().outcome()).isEqualTo("FAILURE");
        assertThat(reuse.getFirst().targetType()).isEqualTo("SESSION");
        assertThat(reuse.getFirst().details().path("revoked").asBoolean()).isTrue();
    }

    @Test
    void someoneElsesAccountAndAMissingOneGetTheSameAnswerAndTheSameTrace() throws SQLException {
        // DI-20: the 404 hides whether the resource exists, and both attempts are recorded alike.
        Signed alice = client.signUp("Alice Riservata");
        Signed bob = client.signUp();
        String alicesAccount = openedAccount(alice);
        String missingAccount = UUID.randomUUID().toString();

        MvcTestResult foreign = get(bob, "/api/v1/accounts/" + alicesAccount);
        MvcTestResult missing = get(bob, "/api/v1/accounts/" + missingAccount);
        MvcTestResult foreignStatement = get(bob, "/api/v1/accounts/" + alicesAccount + "/movements");

        for (MvcTestResult result : List.of(foreign, missing, foreignStatement)) {
            assertThat(result).hasStatus(404);
            assertThat(json(result).path("code").asString()).isEqualTo("RESOURCE_NOT_FOUND");
            assertThat(json(result).path("detail").asString()).isEqualTo("No such account.");
        }
        List<Entry> entries = entries("actor_user_id = ?::uuid AND action = 'RESOURCE_NOT_FOUND_OR_DENIED'", bob.userId());
        assertThat(entries).hasSize(3);
        assertThat(entries).extracting(Entry::targetId).containsExactly(alicesAccount, missingAccount, alicesAccount);
        assertThat(entries).allSatisfy(entry -> {
            assertThat(entry.targetType()).isEqualTo("ACCOUNT");
            assertThat(entry.outcome()).isEqualTo("FAILURE");
            assertThat(entry.details().isEmpty()).as("nothing tells the two cases apart").isTrue();
            assertThat(entry.raw()).as("nothing about the owner").doesNotContain(alice.userId(), "Riservata", alice.email());
        });

        // The same for a transfer the caller is not a party of, and for one that does not exist.
        String to = accountNumber(bob, openedAccount(bob));
        String transferId = json(transfer(alice, fundedAccount(alice, 5_000), to, "1.00", "audit-" + UUID.randomUUID())).path("id").asString();
        Signed carol = client.signUp();
        assertThat(get(carol, "/api/v1/transfers/" + transferId)).hasStatus(404);
        assertThat(get(carol, "/api/v1/transfers/" + UUID.randomUUID())).hasStatus(404);
        assertThat(entries("actor_user_id = ?::uuid AND action = 'RESOURCE_NOT_FOUND_OR_DENIED'", carol.userId()))
                .hasSize(2)
                .allSatisfy(entry -> assertThat(entry.targetType()).isEqualTo("TRANSFER"));
    }

    @Test
    void aRequestRefusedByTheSecurityChainIsRecorded() throws SQLException {
        String anonymousRequest = "audit-" + UUID.randomUUID();
        assertThat(mvc.get().uri("/api/v1/accounts?secret=value").header("X-Request-Id", anonymousRequest)).hasStatus(401);

        List<Entry> anonymous = entries("request_id = ?", anonymousRequest);
        assertThat(anonymous).hasSize(1);
        assertThat(anonymous.getFirst().action()).isEqualTo("ACCESS_UNAUTHENTICATED");
        assertThat(anonymous.getFirst().actor()).isNull();
        assertThat(anonymous.getFirst().details().path("path").asString()).isEqualTo("/api/v1/accounts");
        assertThat(anonymous.getFirst().raw()).as("the query string is not recorded").doesNotContain("secret");

        // A customer asking for the operators' section: denied, and recorded with who asked.
        Signed customer = client.signUp();
        assertThat(get(customer, "/api/v1/ops/users")).hasStatus(403);
        List<Entry> denied = entries("actor_user_id = ?::uuid AND action = 'ACCESS_DENIED'", customer.userId());
        assertThat(denied).hasSize(1);
        assertThat(denied.getFirst().roles()).isEqualTo("CUSTOMER");
        assertThat(denied.getFirst().details().path("method").asString()).isEqualTo("GET");
    }

    @Test
    void everyChangeOfAccountCredentialsAndProfileLeavesAnEntry() throws SQLException {
        Signed user = client.signUp("Nome Originale");
        openedAccount(user);
        client.patchProfile(user.accessToken(), "{\"fullName\": \"Nome Cambiato\"}");
        client.changePassword(user.accessToken(), "not-the-current-password", "another-long-test-passphrase");
        Signed other = client.signIn(user.email());
        client.logout(other.refreshToken(), ORIGIN);
        assertThat(client.changePassword(user.accessToken(), PASSWORD, "another-long-test-passphrase")).hasStatus(204);

        List<Entry> entries = entries("(actor_user_id = ?::uuid OR target_id = ?)", user.userId(), user.userId());
        assertThat(entries).extracting(Entry::action).containsExactly("USER_REGISTERED", "LOGIN_SUCCEEDED", "ACCOUNT_OPENED",
                "PROFILE_UPDATED", "PASSWORD_CHANGE_FAILED", "LOGIN_SUCCEEDED", "LOGOUT", "PASSWORD_CHANGED");
        assertThat(entries).allSatisfy(entry -> assertThat(entry.raw())
                .as("no name, email or password in %s", entry.action())
                .doesNotContain("Originale", "Cambiato", user.email(), PASSWORD, "another-long-test-passphrase"));
    }

    @Test
    void eachWayOfWritingRefusesTheWrongTransactionContext() {
        AuditEvent event = AuditEvent.success(null, "TEST_EVENT", null, null);

        // In the caller's transaction: there must be one.
        assertThatThrownBy(() -> audit.record(event)).isInstanceOf(IllegalTransactionStateException.class);
        // On its own: never from inside a transaction, which would be suspended holding its locks.
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> audit.recordOnItsOwn(event)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> AuditEvent.success(null, "not an action name", null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // --- helpers -----------------------------------------------------------------------------

    private record Entry(String action, String outcome, @Nullable String actor, @Nullable String roles,
            @Nullable String targetType, @Nullable String targetId, @Nullable String requestId, JsonNode details, String raw) {
    }

    /** The entries matching a condition, oldest first, read from a new connection. */
    private List<Entry> entries(String condition, String... parameters) throws SQLException {
        String sql = """
                SELECT action, outcome, actor_user_id::text, actor_roles, target_type, target_id, request_id,
                       details::text, e::text
                FROM audit.audit_event e WHERE %s ORDER BY id""".formatted(condition);
        try (Connection app = database.connectAsApp(); PreparedStatement query = app.prepareStatement(sql)) {
            for (int i = 0; i < parameters.length; i++) {
                query.setString(i + 1, parameters[i]);
            }
            List<Entry> entries = new ArrayList<>();
            try (ResultSet row = query.executeQuery()) {
                while (row.next()) {
                    entries.add(new Entry(row.getString(1), row.getString(2), row.getString(3), row.getString(4),
                            row.getString(5), row.getString(6), row.getString(7), JSON.readTree(row.getString(8)),
                            row.getString(9)));
                }
            }
            return entries;
        }
    }

    private String familyOf(String userId) throws SQLException {
        try (Connection app = database.connectAsApp();
                PreparedStatement query = app.prepareStatement(
                        "SELECT id::text FROM identity.refresh_token_family WHERE user_id = ?::uuid")) {
            query.setString(1, userId);
            try (ResultSet row = query.executeQuery()) {
                row.next();
                return row.getString(1);
            }
        }
    }

    private String openedAccount(Signed user) {
        MvcTestResult opened = mvc.post().uri("/api/v1/accounts").header("Authorization", "Bearer " + user.accessToken())
                .header("Idempotency-Key", UUID.randomUUID().toString()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"product\": \"CHECKING\"}").exchange();
        return json(opened).path("id").asString();
    }

    private String fundedAccount(Signed user, long cents) {
        String id = openedAccount(user);
        posting.post(new PostingCommand.Deposit(UUID.fromString(id), Money.of(cents, "EUR"), Channel.OPERATOR, null, "funding", null));
        return id;
    }

    private String accountNumber(Signed owner, String accountId) {
        return json(get(owner, "/api/v1/accounts/" + accountId)).path("accountNumber").asString();
    }

    private MvcTestResult transfer(Signed user, String sourceAccountId, String destinationNumber, String amount, String requestId) {
        return mvc.post().uri("/api/v1/transfers").header("Authorization", "Bearer " + user.accessToken())
                .header("Idempotency-Key", UUID.randomUUID().toString()).header("X-Request-Id", requestId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"sourceAccountId": "%s", "destinationAccountNumber": "%s",
                         "amount": {"amount": "%s", "currency": "EUR"}}"""
                        .formatted(sourceAccountId, destinationNumber, amount))
                .exchange();
    }

    private MvcTestResult get(Signed user, String path) {
        return mvc.get().uri(path).header("Authorization", "Bearer " + user.accessToken()).exchange();
    }
}
