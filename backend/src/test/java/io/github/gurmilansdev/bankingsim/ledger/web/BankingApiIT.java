package io.github.gurmilansdev.bankingsim.ledger.web;

import static io.github.gurmilansdev.bankingsim.identity.IdentityClient.json;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import io.github.gurmilansdev.bankingsim.identity.IdentityClient;
import io.github.gurmilansdev.bankingsim.identity.IdentityClient.Signed;
import io.github.gurmilansdev.bankingsim.ledger.Channel;
import io.github.gurmilansdev.bankingsim.ledger.LedgerPostingApi;
import io.github.gurmilansdev.bankingsim.ledger.PostingCommand;
import io.github.gurmilansdev.bankingsim.shared.Money;
import io.github.gurmilansdev.bankingsim.support.IntegrationTest;
import io.github.gurmilansdev.bankingsim.support.LockHolder;
import io.github.gurmilansdev.bankingsim.support.TestClock;
import io.github.gurmilansdev.bankingsim.support.TestDatabase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

/** The accounts and transfers API over MockMvc, with real users, tokens and security chain. */
@IntegrationTest
class BankingApiIT {

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private LedgerPostingApi posting;

    @Autowired
    private TestDatabase database;

    @Autowired
    private TestClock clock;

    private Signed alice;

    private Signed bob;

    @BeforeEach
    void users() {
        IdentityClient identity = new IdentityClient(mvc);
        alice = identity.signUp();
        bob = identity.signUp();
    }

    @Test
    void openingAnAccountIsIdempotentAndTheReplayIsByteForByte() throws Exception {
        String key = newKey();

        MvcTestResult first = openAccount(alice, key, "{\"product\": \"CHECKING\", \"displayName\": \"Main\"}");
        MvcTestResult replay = openAccount(alice, key, "{ \"displayName\": \"Main\",   \"product\": \"CHECKING\" }");

        assertThat(first).hasStatus(201);
        assertThat(first.getResponse().getHeader("Location")).startsWith("/api/v1/accounts/");
        assertThat(json(first).path("balance").path("amount").asString()).isEqualTo("0.00");
        assertThat(replay).hasStatus(201).hasHeader("Idempotent-Replayed", "true")
                .hasHeader("Location", first.getResponse().getHeader("Location"));
        assertThat(replay.getResponse().getContentAsString()).isEqualTo(first.getResponse().getContentAsString());
        assertThat(json(get(alice, "/api/v1/accounts")).path("items")).hasSize(1);
    }

    @Test
    void aReplayDescribesTheResourceAsItWasAtTheFirstExecution() throws Exception {
        // API §8.2, rule 3: after the data the response shows has changed, the replay is still the
        // saved response, byte for byte; the current state is read with GET.
        String accountKey = newKey();
        MvcTestResult opened = openAccount(alice, accountKey, "{\"product\": \"CHECKING\"}");
        String accountId = json(opened).path("id").asString();
        deposit(UUID.fromString(accountId), 5_000);

        MvcTestResult replayedOpening = openAccount(alice, accountKey, "{\"product\": \"CHECKING\"}");
        assertThat(replayedOpening.getResponse().getContentAsString()).isEqualTo(opened.getResponse().getContentAsString());
        assertThat(json(replayedOpening).path("balance").path("amount").asString()).isEqualTo("0.00");
        assertThat(balance(alice, accountId)).isEqualTo("50.00");

        String transferKey = newKey();
        String destination = accountNumber(openedAccount(bob));
        MvcTestResult first = transfer(alice, transferKey, accountId, destination, "10.00");
        transfer(alice, newKey(), accountId, destination, "5.00");
        deposit(UUID.fromString(accountId), 1_000);

        MvcTestResult replay = transfer(alice, transferKey, accountId, destination, "10.00");
        assertThat(replay).hasHeader("Idempotent-Replayed", "true");
        assertThat(replay.getResponse().getContentAsString()).isEqualTo(first.getResponse().getContentAsString());
        assertThat(balance(alice, accountId)).isEqualTo("45.00");
    }

    @Test
    void theSameKeyWithAnotherRequestOrNoKeyAtAllIsRefused() {
        String key = newKey();
        openAccount(alice, key, "{\"product\": \"CHECKING\"}");

        MvcTestResult reused = openAccount(alice, key, "{\"product\": \"SAVINGS\"}");
        MvcTestResult missing = mvc.post().uri("/api/v1/accounts").header("Authorization", bearer(alice))
                .contentType(MediaType.APPLICATION_JSON).content("{\"product\": \"CHECKING\"}").exchange();

        assertThat(reused).hasStatus(422);
        assertThat(json(reused).path("code").asString()).isEqualTo("IDEMPOTENCY_KEY_REUSED");
        assertThat(missing).hasStatus(400);
        assertThat(json(missing).path("code").asString()).isEqualTo("IDEMPOTENCY_KEY_MISSING");
    }

    @Test
    void aTransferMovesTheMoneyAndItsReplayDoesNotMoveItAgain() throws Exception {
        String from = fundedAccount(alice, 10_000);
        String to = accountNumber(openedAccount(bob));
        String key = newKey();

        MvcTestResult created = transfer(alice, key, from, to, "30.00");
        MvcTestResult replay = transfer(alice, key, from, to, "30.00");

        assertThat(created).hasStatus(201);
        JsonNode body = json(created);
        assertThat(body.path("type").asString()).isEqualTo("TRANSFER");
        assertThat(body.path("source").path("ownedByCaller").asBoolean()).isTrue();
        assertThat(body.path("destination").path("ownedByCaller").asBoolean()).isFalse();
        assertThat(created.getResponse().getHeader("Location")).isEqualTo("/api/v1/transfers/" + body.path("id").asString());
        assertThat(replay).hasStatus(201).hasHeader("Idempotent-Replayed", "true");
        assertThat(replay.getResponse().getContentAsString()).isEqualTo(created.getResponse().getContentAsString());
        assertThat(balance(alice, from)).isEqualTo("70.00");
    }

    @Test
    void twentyIdenticalRequestsInParallelMakeOneTransfer() throws Exception {
        // RC-05: they queue on the key's advisory lock; one executes, nineteen replay the same bytes.
        String from = fundedAccount(alice, 10_000);
        String to = accountNumber(openedAccount(bob));
        String key = newKey();
        CountDownLatch start = new CountDownLatch(1);
        List<Future<MvcTestResult>> requests = new ArrayList<>();
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 20; i++) {
                requests.add(executor.submit(() -> {
                    start.await();
                    return transfer(alice, key, from, to, "10.00");
                }));
            }
            start.countDown();
            Set<String> bodies = new HashSet<>();
            int replayed = 0;
            for (Future<MvcTestResult> request : requests) {
                MvcTestResult result = request.get();
                assertThat(result.getResponse().getStatus()).isEqualTo(201);
                bodies.add(result.getResponse().getContentAsString());
                replayed += "true".equals(result.getResponse().getHeader("Idempotent-Replayed")) ? 1 : 0;
            }
            assertThat(bodies).hasSize(1);
            assertThat(replayed).isEqualTo(19);
        }
        assertThat(balance(alice, from)).isEqualTo("90.00");
    }

    @Test
    void aFailedTransferDoesNotConsumeTheKey() throws Exception {
        String from = fundedAccount(alice, 1_000);
        String to = accountNumber(openedAccount(bob));
        String key = newKey();

        MvcTestResult refused = transfer(alice, key, from, to, "20.00");
        assertThat(refused).hasStatus(422);
        assertThat(json(refused).path("code").asString()).isEqualTo("INSUFFICIENT_FUNDS");

        deposit(UUID.fromString(from), 5_000);
        assertThat(transfer(alice, key, from, to, "20.00")).as("same key, executed again").hasStatus(201);
        assertThat(balance(alice, from)).isEqualTo("40.00");
    }

    @Test
    void anotherUsersResourcesAreNotFound() throws Exception {
        String aliceAccount = fundedAccount(alice, 10_000);
        String bobAccount = openedAccount(bob);
        String transferId = json(transfer(alice, newKey(), aliceAccount, accountNumber(bobAccount), "5.00")).path("id").asString();
        Signed carol = new IdentityClient(mvc).signUp();

        assertThat(get(bob, "/api/v1/accounts/" + aliceAccount)).hasStatus(404);
        assertThat(get(bob, "/api/v1/accounts/" + aliceAccount + "/movements")).hasStatus(404);
        assertThat(get(bob, "/api/v1/transfers/" + transferId)).as("the destination owner sees it").hasStatusOk();
        assertThat(get(carol, "/api/v1/transfers/" + transferId)).hasStatus(404);
        // Using someone else's account as the source looks exactly like a missing account.
        MvcTestResult stolen = transfer(bob, newKey(), aliceAccount, accountNumber(bobAccount), "1.00");
        assertThat(json(stolen).path("code").asString()).isEqualTo("SOURCE_ACCOUNT_NOT_FOUND");
    }

    @Test
    void anOutdatedAccessTokenReadsButNoLongerMovesMoney() throws Exception {
        // NFR-S8, DI-19: the token was issued before the user's permissions changed (here the fixture
        // raises the security version, as a change of roles or of password does). It is still valid
        // for ten minutes, so reads work; a transfer and a new account are refused, and nothing moves.
        String from = fundedAccount(alice, 10_000);
        String to = accountNumber(openedAccount(bob));
        updateUser(alice, "security_version = security_version + 1");

        MvcTestResult refused = transfer(alice, newKey(), from, to, "25.00");
        assertThat(refused).hasStatus(401);
        assertThat(json(refused).path("code").asString()).isEqualTo("ACCESS_TOKEN_OUTDATED");
        assertThat(json(openAccount(alice, newKey(), "{\"product\": \"SAVINGS\"}")).path("code").asString())
                .isEqualTo("ACCESS_TOKEN_OUTDATED");
        assertThat(balance(alice, from)).as("a read still works, and the money is all there").isEqualTo("100.00");

        // A disabled user is refused too, whatever the version of the token.
        updateUser(bob, "status = 'DISABLED'");
        MvcTestResult disabled = transfer(bob, newKey(), openedAccountId(bob), accountNumber(from), "1.00");
        assertThat(json(disabled).path("code").asString()).isEqualTo("ACCESS_TOKEN_OUTDATED");
    }

    @Test
    void theStatementIsPaginatedByCursorWithoutGapsOrDuplicates() throws Exception {
        String from = fundedAccount(alice, 10_000);
        String to = accountNumber(openedAccount(bob));
        for (int i = 0; i < 4; i++) {
            transfer(alice, newKey(), from, to, "1.00");
        }

        List<Long> sequences = new ArrayList<>();
        String cursor = null;
        int pages = 0;
        do {
            JsonNode page = json(get(alice, "/api/v1/accounts/" + from + "/movements?limit=2"
                    + (cursor == null ? "" : "&cursor=" + cursor)));
            page.path("items").forEach(item -> sequences.add(item.path("sequence").asLong()));
            cursor = page.path("nextCursor").isNull() ? null : page.path("nextCursor").asString();
            pages++;
        }
        while (cursor != null);

        assertThat(sequences).containsExactly(5L, 4L, 3L, 2L, 1L);
        assertThat(pages).isEqualTo(3);
        MvcTestResult invalid = get(alice, "/api/v1/accounts/" + from + "/movements?cursor=bm90LWEtY3Vyc29y");
        assertThat(json(invalid).path("code").asString()).isEqualTo("INVALID_CURSOR");
    }

    @Test
    void theStatementIsFilteredByDirectionAndByDaysOfTheItalianCalendar() {
        // API §5: from and to are days in Europe/Rome, both included; the instants are stored in UTC.
        String account = openedAccount(alice);
        UUID id = UUID.fromString(account);
        try {
            clock.fixAt(Instant.parse("2027-06-30T22:30:00Z")); // 00:30 on 1 July in Italy (UTC+2)
            deposit(id, 1_000);
            clock.fixAt(Instant.parse("2027-10-31T22:30:00Z")); // 23:30 on 31 October in Italy (UTC+1)
            deposit(id, 2_000);
            clock.fixAt(Instant.parse("2027-10-31T23:30:00Z")); // 00:30 on 1 November in Italy
            deposit(id, 3_000);
            posting.post(new PostingCommand.Withdrawal(id, Money.of(500, "EUR"), Channel.OPERATOR, null, "cash"));
        }
        finally {
            clock.reset();
        }
        String movements = "/api/v1/accounts/" + account + "/movements";

        assertThat(sequences(movements)).containsExactly(4L, 3L, 2L, 1L);
        assertThat(sequences(movements + "?from=2027-11-01")).containsExactly(4L, 3L);
        assertThat(sequences(movements + "?to=2027-10-31")).containsExactly(2L, 1L);
        assertThat(sequences(movements + "?from=2027-07-01&to=2027-07-01")).containsExactly(1L);
        assertThat(sequences(movements + "?from=2027-06-30&to=2027-06-30")).isEmpty();
        assertThat(sequences(movements + "?direction=DEBIT")).containsExactly(4L);
        assertThat(sequences(movements + "?direction=CREDIT&from=2027-10-31")).containsExactly(3L, 2L);

        for (String invalid : List.of("?direction=UP", "?from=31-10-2027", "?from=2027-11-02&to=2027-11-01", "?direzione=DEBIT")) {
            MvcTestResult refused = get(alice, movements + invalid);
            assertThat(refused).as(invalid).hasStatus(400);
            assertThat(json(refused).path("code").asString()).isEqualTo("VALIDATION_FAILED");
        }

        // The cursor is bound to the filters it was issued with.
        String cursor = json(get(alice, movements + "?direction=CREDIT&limit=1")).path("nextCursor").asString();
        assertThat(sequences(movements + "?direction=CREDIT&limit=1&cursor=" + cursor)).containsExactly(2L);
        MvcTestResult otherFilters = get(alice, movements + "?limit=1&cursor=" + cursor);
        assertThat(json(otherFilters).path("code").asString()).isEqualTo("INVALID_CURSOR");
    }

    @Test
    void invalidRequestsAreRefusedAtTheBoundary() throws Exception {
        String from = fundedAccount(alice, 10_000);
        String to = accountNumber(openedAccount(bob));

        MvcTestResult tooPrecise = transfer(alice, newKey(), from, to, "10.005");
        assertThat(tooPrecise).hasStatus(400);
        assertThat(json(tooPrecise).path("code").asString()).isEqualTo("VALIDATION_FAILED");
        assertThat(json(tooPrecise).path("errors").get(0).path("field").asString()).isEqualTo("amount.amount");

        MvcTestResult unknownField = mvc.post().uri("/api/v1/accounts").header("Authorization", bearer(alice))
                .header("Idempotency-Key", newKey()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"product\": \"CHECKING\", \"balance\": \"1000000.00\"}").exchange();
        assertThat(unknownField).hasStatus(400);
        assertThat(json(unknownField).path("code").asString()).isEqualTo("MALFORMED_REQUEST");
        assertThat(balance(alice, from)).isEqualTo("100.00");
    }

    @Test
    void theWorldCannotBeAPayeeOfACustomer() throws Exception {
        String from = fundedAccount(alice, 10_000);

        JsonNode payee = json(get(alice, "/api/v1/payees/FB97000000000001"));
        MvcTestResult refused = transfer(alice, newKey(), from, "FB97000000000001", "1.00");

        assertThat(payee.path("canReceive").asBoolean()).isFalse();
        assertThat(json(refused).path("code").asString()).isEqualTo("DESTINATION_ACCOUNT_UNAVAILABLE");
        assertThat(get(alice, "/api/v1/payees/FB97000000000002")).hasStatus(400);
    }

    @Test
    void anOperationCanBeCheckedWithoutRepeatingIt() throws Exception {
        String from = fundedAccount(alice, 10_000);
        String to = accountNumber(openedAccount(bob));
        String key = newKey();
        MvcTestResult created = transfer(alice, key, from, to, "3.00");

        JsonNode completed = json(get(alice, "/api/v1/idempotency-keys/" + key));
        assertThat(completed.path("status").asString()).isEqualTo("COMPLETED");
        assertThat(completed.path("operation").asString()).isEqualTo("transfers.create");
        assertThat(completed.path("response").path("location").asString())
                .isEqualTo(created.getResponse().getHeader("Location"));
        assertThat(completed.path("response").path("body").path("id").asString()).isEqualTo(json(created).path("id").asString());

        assertThat(get(alice, "/api/v1/idempotency-keys/" + newKey())).hasStatus(404);
        assertThat(get(bob, "/api/v1/idempotency-keys/" + key)).as("another user's key").hasStatus(404);

        // RC-25: while the key is locked, the original request is still running.
        String running = newKey();
        try (LockHolder holder = LockHolder.advisoryKeyLock(database,
                "platform.idempotency:" + alice.userId() + ":" + running)) {
            MvcTestResult inProgress = get(alice, "/api/v1/idempotency-keys/" + running);
            assertThat(inProgress).hasStatusOk().hasHeader("Retry-After", "1");
            assertThat(json(inProgress).path("status").asString()).isEqualTo("IN_PROGRESS");
        }
    }

    // --- helpers -----------------------------------------------------------------------------

    private MvcTestResult openAccount(Signed user, String key, String body) {
        return mvc.post().uri("/api/v1/accounts").header("Authorization", bearer(user)).header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON).content(body).exchange();
    }

    private String openedAccount(Signed user) {
        return json(openAccount(user, newKey(), "{\"product\": \"CHECKING\"}")).path("id").asString();
    }

    private String fundedAccount(Signed user, long cents) {
        String id = openedAccount(user);
        deposit(UUID.fromString(id), cents);
        return id;
    }

    private void deposit(UUID accountId, long cents) {
        posting.post(new PostingCommand.Deposit(accountId, Money.of(cents, "EUR"), Channel.OPERATOR, null, "funding", null));
    }

    private String accountNumber(String accountId) {
        return json(get(alice.userId().equals(ownerOf(accountId)) ? alice : bob, "/api/v1/accounts/" + accountId))
                .path("accountNumber").asString();
    }

    private String ownerOf(String accountId) {
        return json(get(alice, "/api/v1/accounts/" + accountId)).has("id") ? alice.userId() : bob.userId();
    }

    private MvcTestResult transfer(Signed user, String key, String sourceAccountId, String destinationNumber,
            String amount) {
        return mvc.post().uri("/api/v1/transfers").header("Authorization", bearer(user)).header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"sourceAccountId": "%s", "destinationAccountNumber": "%s",
                         "amount": {"amount": "%s", "currency": "EUR"}, "description": "test"}"""
                        .formatted(sourceAccountId, destinationNumber, amount))
                .exchange();
    }

    /** A change to a user made behind the application's back, as another request or an operator would. */
    private void updateUser(Signed user, String assignment) throws Exception {
        try (java.sql.Connection app = database.connectAsApp();
                java.sql.Statement update = app.createStatement()) {
            assertThat(update.executeUpdate("UPDATE identity.app_user SET " + assignment + " WHERE id = '" + user.userId() + "'"))
                    .isEqualTo(1);
        }
    }

    /** The identifier of the first account of a user, read through the API. */
    private String openedAccountId(Signed user) {
        return json(get(user, "/api/v1/accounts")).path("items").get(0).path("id").asString();
    }

    private List<Long> sequences(String path) {
        MvcTestResult result = get(alice, path);
        assertThat(result).as(path).hasStatusOk();
        List<Long> sequences = new ArrayList<>();
        json(result).path("items").forEach(item -> sequences.add(item.path("sequence").asLong()));
        return sequences;
    }

    private String balance(Signed user, String accountId) {
        return json(get(user, "/api/v1/accounts/" + accountId)).path("balance").path("amount").asString();
    }

    private MvcTestResult get(Signed user, String path) {
        return mvc.get().uri(path).header("Authorization", bearer(user)).exchange();
    }

    private static String bearer(Signed user) {
        return "Bearer " + user.accessToken();
    }

    private static String newKey() {
        return UUID.randomUUID().toString();
    }
}
