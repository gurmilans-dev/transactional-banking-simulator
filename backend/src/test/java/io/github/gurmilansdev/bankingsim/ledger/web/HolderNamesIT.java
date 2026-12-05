package io.github.gurmilansdev.bankingsim.ledger.web;

import static io.github.gurmilansdev.bankingsim.identity.IdentityClient.json;
import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import io.github.gurmilansdev.bankingsim.identity.IdentityClient;
import io.github.gurmilansdev.bankingsim.identity.IdentityClient.Signed;
import io.github.gurmilansdev.bankingsim.ledger.Channel;
import io.github.gurmilansdev.bankingsim.ledger.LedgerPostingApi;
import io.github.gurmilansdev.bankingsim.ledger.PostingCommand;
import io.github.gurmilansdev.bankingsim.shared.Money;
import io.github.gurmilansdev.bankingsim.support.IntegrationTest;
import io.github.gurmilansdev.bankingsim.support.TestDatabase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import tools.jackson.databind.JsonNode;

/**
 * Holder names in the ledger's responses (DI-33, API specification §10.2, §11.4): in full only for
 * the caller's own accounts, masked for anyone else, decided from the token and nothing else; and,
 * once a response is saved for an idempotency key, replayed as it was.
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class HolderNamesIT {

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private LedgerPostingApi posting;

    @Autowired
    private TestDatabase database;

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping handlerMapping;

    // Surnames unique to each run, so that a search of the log output can only find this test's names.
    private final String aliceSurname = "Quintavalle" + letters();

    private final String bobSurname = "Zanardelli" + letters();

    private Signed alice;

    private Signed bob;

    private String aliceAccount;

    private String bobAccount;

    @BeforeEach
    void users() {
        IdentityClient identity = new IdentityClient(mvc);
        alice = identity.signUp("Alessandra Maria " + aliceSurname);
        bob = identity.signUp("Bartolomeo " + bobSurname);
        aliceAccount = openedAccount(alice);
        bobAccount = openedAccount(bob);
        posting.post(new PostingCommand.Deposit(UUID.fromString(aliceAccount), Money.of(10_000, "EUR"), Channel.OPERATOR,
                null, "funding", null));
    }

    @Test
    void eachPartySeesItsOwnNameInFullAndTheOtherMasked() {
        JsonNode sent = json(transfer(alice, newKey(), aliceAccount, accountNumber(bob, bobAccount), "12.00"));

        assertThat(sent.path("source").path("displayName").asString()).isEqualTo("Alessandra Maria " + aliceSurname);
        assertThat(sent.path("source").path("ownedByCaller").asBoolean()).isTrue();
        assertThat(sent.path("destination").path("displayName").asString()).isEqualTo("Bartolomeo Z.");
        assertThat(sent.path("destination").path("ownedByCaller").asBoolean()).isFalse();

        JsonNode received = json(get(bob, "/api/v1/transfers/" + sent.path("id").asString()));
        assertThat(received.path("source").path("displayName").asString()).isEqualTo("Alessandra Q.");
        assertThat(received.path("destination").path("displayName").asString()).isEqualTo("Bartolomeo " + bobSurname);
    }

    @Test
    void theStatementShowsMaskedCounterpartiesAndTheWorldByItsName() {
        transfer(alice, newKey(), aliceAccount, accountNumber(bob, bobAccount), "1.00");
        transfer(alice, newKey(), aliceAccount, accountNumber(bob, bobAccount), "2.00");

        JsonNode aliceItems = json(get(alice, "/api/v1/accounts/" + aliceAccount + "/movements")).path("items");
        assertThat(aliceItems).hasSize(3);
        assertThat(aliceItems.get(0).path("counterparty").path("displayName").asString()).isEqualTo("Bartolomeo Z.");
        assertThat(aliceItems.get(1).path("counterparty").path("displayName").asString()).isEqualTo("Bartolomeo Z.");
        assertThat(aliceItems.get(2).path("counterparty").path("displayName").asString())
                .as("the deposit comes from WORLD, a system account").isEqualTo("World");

        JsonNode bobItems = json(get(bob, "/api/v1/accounts/" + bobAccount + "/movements")).path("items");
        assertThat(bobItems.get(0).path("counterparty").path("displayName").asString()).isEqualTo("Alessandra Q.");
    }

    @Test
    void thePayeeCheckMasksEveryoneButTheCaller() {
        assertThat(json(get(alice, "/api/v1/payees/" + accountNumber(bob, bobAccount))).path("holderName").asString())
                .isEqualTo("Bartolomeo Z.");
        assertThat(json(get(alice, "/api/v1/payees/" + accountNumber(alice, aliceAccount))).path("holderName").asString())
                .isEqualTo("Alessandra Maria " + aliceSurname);
        JsonNode world = json(get(alice, "/api/v1/payees/FB97000000000001"));
        assertThat(world.path("holderName").asString()).isEqualTo("World");
        assertThat(world.path("canReceive").asBoolean()).isFalse();
    }

    @Test
    void nothingInTheRequestUnmasksAName() {
        String bobNumber = accountNumber(bob, bobAccount);

        // Parameters and headers that name someone else, or claim ownership, are ignored: the caller is the token.
        MvcTestResult payee = mvc.get().uri("/api/v1/payees/" + bobNumber + "?ownedByCaller=true&userId=" + bob.userId())
                .header("Authorization", "Bearer " + alice.accessToken()).header("X-User-Id", bob.userId()).exchange();
        assertThat(json(payee).path("holderName").asString()).isEqualTo("Bartolomeo Z.");

        // A body that claims ownership is not even read: unknown properties are refused, nothing moves.
        MvcTestResult claimed = mvc.post().uri("/api/v1/transfers").header("Authorization", "Bearer " + alice.accessToken())
                .header("Idempotency-Key", newKey()).contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"sourceAccountId": "%s", "destinationAccountNumber": "%s",
                         "amount": {"amount": "1.00", "currency": "EUR"}, "ownedByCaller": true}"""
                        .formatted(aliceAccount, bobNumber))
                .exchange();
        assertThat(claimed).hasStatus(400);
        assertThat(json(claimed).path("code").asString()).isEqualTo("MALFORMED_REQUEST");
        assertThat(json(get(alice, "/api/v1/accounts/" + aliceAccount)).path("balance").path("amount").asString())
                .isEqualTo("100.00");

        // Bob's own token is what shows Bob's full name; Alice's never does.
        String transferId = json(transfer(alice, newKey(), aliceAccount, bobNumber, "1.00")).path("id").asString();
        MvcTestResult asAlice = mvc.get().uri("/api/v1/transfers/" + transferId + "?caller=" + bob.userId())
                .header("Authorization", "Bearer " + alice.accessToken()).exchange();
        assertThat(json(asAlice).path("destination").path("displayName").asString()).isEqualTo("Bartolomeo Z.");
    }

    @Test
    void noEndpointLooksUpUsersByIdentifierOrName() {
        // The directory is an internal port with no endpoint of its own. Outside the operators' section,
        // the only things a request can name are an account, a transfer, an account number and the
        // caller's own idempotency key: never a user. (EndpointMatrixIT holds the whole list of
        // endpoints, so a new one cannot appear unnoticed.)
        Set<String> variables = new TreeSet<>();
        handlerMapping.getHandlerMethods().keySet().forEach(info -> info.getPatternValues().stream()
                .filter(pattern -> !pattern.startsWith("/api/v1/ops/"))
                .forEach(pattern -> {
                    assertThat(pattern).doesNotContainPattern("(?i)users?|holders?|directory|customers?|people");
                    java.util.regex.Matcher variable = java.util.regex.Pattern.compile("\\{([^}]+)}").matcher(pattern);
                    while (variable.find()) {
                        variables.add(variable.group(1));
                    }
                }));

        assertThat(variables).containsExactly("accountId", "accountNumber", "key", "transferId");
    }

    @Test
    void theLogsDoNotCarryHolderNames(CapturedOutput output) {
        String transferId = json(transfer(alice, newKey(), aliceAccount, accountNumber(bob, bobAccount), "3.00"))
                .path("id").asString();
        get(bob, "/api/v1/transfers/" + transferId);
        get(alice, "/api/v1/payees/" + accountNumber(bob, bobAccount));
        get(bob, "/api/v1/accounts/" + bobAccount + "/movements");

        assertThat(output.getAll()).doesNotContain(aliceSurname, bobSurname);
    }

    @Test
    void aReplayAfterANameChangeIsTheSavedResponseAndAGetShowsTheNewName() throws Exception {
        // ADR-0006 and API §8.2: the replay is the response saved at the first execution, byte for byte.
        // It must not be rebuilt by asking the directory again, or it would show the new name.
        String key = newKey();
        String bobNumber = accountNumber(bob, bobAccount);
        MvcTestResult original = transfer(alice, key, aliceAccount, bobNumber, "7.00");
        assertThat(original).hasStatus(201);
        assertThat(json(original).path("destination").path("displayName").asString()).isEqualTo("Bartolomeo Z.");

        rename(bob, "Ugo Renamed" + letters());
        rename(alice, "Beatrice Renamed" + letters());
        MvcTestResult replay = transfer(alice, key, aliceAccount, bobNumber, "7.00");

        assertThat(replay).hasStatus(201).hasHeader("Idempotent-Replayed", "true");
        assertThat(replay.getResponse().getContentAsString()).isEqualTo(original.getResponse().getContentAsString());
        assertThat(replay.getResponse().getHeader("Location")).isEqualTo(original.getResponse().getHeader("Location"));
        assertThat(replay.getResponse().getContentType()).isEqualTo(original.getResponse().getContentType());
        assertThat(original.getResponse().getHeader("Idempotent-Replayed")).isNull();
        assertThat(json(get(alice, "/api/v1/accounts/" + aliceAccount)).path("balance").path("amount").asString())
                .as("the money moved once").isEqualTo("93.00");

        // A plain GET reads the current names, with the same visibility rules.
        JsonNode now = json(get(alice, original.getResponse().getHeader("Location")));
        assertThat(now.path("destination").path("displayName").asString()).isEqualTo("Ugo R.");
        assertThat(now.path("source").path("displayName").asString()).startsWith("Beatrice Renamed");
    }

    // --- helpers -----------------------------------------------------------------------------

    private void rename(Signed user, String fullName) throws Exception {
        try (Connection app = database.connectAsApp();
                PreparedStatement update = app.prepareStatement(
                        "UPDATE identity.app_user SET full_name = ? WHERE id = ?::uuid")) {
            update.setString(1, fullName);
            update.setString(2, user.userId());
            assertThat(update.executeUpdate()).isEqualTo(1);
        }
    }

    private String openedAccount(Signed user) {
        MvcTestResult opened = mvc.post().uri("/api/v1/accounts").header("Authorization", "Bearer " + user.accessToken())
                .header("Idempotency-Key", newKey()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"product\": \"CHECKING\"}").exchange();
        return json(opened).path("id").asString();
    }

    private String accountNumber(Signed owner, String accountId) {
        return json(get(owner, "/api/v1/accounts/" + accountId)).path("accountNumber").asString();
    }

    private MvcTestResult transfer(Signed user, String key, String sourceAccountId, String destinationNumber,
            String amount) {
        return mvc.post().uri("/api/v1/transfers").header("Authorization", "Bearer " + user.accessToken())
                .header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"sourceAccountId": "%s", "destinationAccountNumber": "%s",
                         "amount": {"amount": "%s", "currency": "EUR"}}"""
                        .formatted(sourceAccountId, destinationNumber, amount))
                .exchange();
    }

    private MvcTestResult get(Signed user, String path) {
        return mvc.get().uri(path).header("Authorization", "Bearer " + user.accessToken()).exchange();
    }

    private static String newKey() {
        return UUID.randomUUID().toString();
    }

    private static String letters() {
        StringBuilder letters = new StringBuilder();
        ThreadLocalRandom.current().ints(8, 'a', 'z' + 1).forEach(letter -> letters.append((char) letter));
        return letters.toString();
    }
}
