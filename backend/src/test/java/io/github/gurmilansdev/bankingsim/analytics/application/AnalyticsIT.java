package io.github.gurmilansdev.bankingsim.analytics.application;

import static io.github.gurmilansdev.bankingsim.identity.IdentityClient.json;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import io.github.gurmilansdev.bankingsim.analytics.application.MovementProjector.EntryFact;
import io.github.gurmilansdev.bankingsim.identity.IdentityClient;
import io.github.gurmilansdev.bankingsim.identity.IdentityClient.Signed;
import io.github.gurmilansdev.bankingsim.ledger.Channel;
import io.github.gurmilansdev.bankingsim.ledger.LedgerPostingApi;
import io.github.gurmilansdev.bankingsim.ledger.PostingCommand;
import io.github.gurmilansdev.bankingsim.platform.outbox.OutboxWorker;
import io.github.gurmilansdev.bankingsim.shared.Money;
import io.github.gurmilansdev.bankingsim.support.IntegrationTest;
import io.github.gurmilansdev.bankingsim.support.TestClock;
import io.github.gurmilansdev.bankingsim.support.TestDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/**
 * The analytics of M8, level 1 (FR-AN-01, FR-AN-03; DI-27, DI-28): a projection fed by the
 * TransferPosted events, reports in the Italian calendar, transfers between one's own accounts left
 * out, reversals netted, and a rebuild that yields the projection the events built. The worker is
 * called by the test, so nothing depends on timing.
 */
@IntegrationTest
class AnalyticsIT {

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private LedgerPostingApi posting;

    @Autowired
    private OutboxWorker worker;

    @Autowired
    private MovementProjector projector;

    @Autowired
    private ProjectionRebuild rebuild;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private TestDatabase database;

    @Autowired
    private TestClock clock;

    private IdentityClient identity;

    private Signed anna;

    private String annaMain;

    private String annaSavings;

    private String bobAccountNumber;

    @BeforeEach
    void users() {
        identity = new IdentityClient(mvc);
        anna = identity.signUp("Anna Analisi");
        Signed bob = identity.signUp();
        annaMain = openAccount(anna, "CHECKING");
        annaSavings = openAccount(anna, "SAVINGS");
        bobAccountNumber = accountNumber(bob, openAccount(bob, "CHECKING"));
    }

    @AfterEach
    void resetClock() {
        clock.reset();
    }

    @Test
    void spendingByCategoryCountsTheUsersOwnPaymentsAndLeavesOutTransfersBetweenHerAccounts() {
        at("2027-03-10T10:00:00Z");
        deposit(annaMain, 200_000, "Stipendio");
        pay(annaMain, bobAccountNumber, "650.00", "HOUSING");
        pay(annaMain, bobAccountNumber, "40.00", "GROCERIES");
        pay(annaMain, bobAccountNumber, "60.00", "GROCERIES");
        pay(annaMain, bobAccountNumber, "12.50", null);
        pay(annaMain, accountNumber(anna, annaSavings), "500.00", "TRANSFER"); // a giroconto
        worker.drain();

        JsonNode report = json(get(anna, "/api/v1/analytics/spending?month=2027-03"));

        assertThat(report.path("total").path("amount").asString()).isEqualTo("762.50");
        assertThat(categories(report)).containsExactly("HOUSING 650.00 0.8525 1", "GROCERIES 100.00 0.1311 2",
                "OTHER 12.50 0.0164 1");

        JsonNode cashflow = json(get(anna, "/api/v1/analytics/cashflow?months=2"));
        assertThat(cashflow.path("months")).hasSize(2);
        JsonNode march = cashflow.path("months").get(1);
        assertThat(march.path("month").asString()).isEqualTo("2027-03");
        assertThat(march.path("inflow").path("amount").asString()).as("the giroconto is not income").isEqualTo("2000.00");
        assertThat(march.path("outflow").path("amount").asString()).isEqualTo("762.50");
        assertThat(march.path("net").path("amount").asString()).isEqualTo("1237.50");
        assertThat(cashflow.path("months").get(0).path("inflow").path("amount").asString())
                .as("a month without movements is a zero, not a gap").isEqualTo("0.00");

        // On one account only: the savings account received the giroconto and spent nothing.
        JsonNode savings = json(get(anna, "/api/v1/analytics/spending?month=2027-03&accountId=" + annaSavings));
        assertThat(savings.path("categories")).isEmpty();
        assertThat(savings.path("total").path("amount").asString()).isEqualTo("0.00");
    }

    @Test
    void aMovementAtHalfPastElevenUtcOnTheLastDayBelongsToTheNextItalianMonth() {
        at("2027-10-31T22:00:00Z");
        deposit(annaMain, 10_000, "Fondi");
        at("2027-10-31T23:30:00Z"); // 00:30 on 1 November in Italy (UTC+1)
        pay(annaMain, bobAccountNumber, "20.00", "DINING");
        worker.drain();

        assertThat(json(get(anna, "/api/v1/analytics/spending?month=2027-10")).path("categories")).isEmpty();
        assertThat(categories(json(get(anna, "/api/v1/analytics/spending?month=2027-11")))).containsExactly("DINING 20.00 1.0000 1");
    }

    @Test
    void anEventDeliveredTwiceProjectsOnce() throws SQLException {
        at("2027-05-05T10:00:00Z");
        deposit(annaMain, 10_000, "Fondi");
        pay(annaMain, bobAccountNumber, "15.00", "LEISURE");
        worker.drain();
        long before = rows(anna);

        // As a second instance, or a rebuild, would: the same deliveries applied again.
        try (Connection owner = database.connectAsOwner(); Statement statement = owner.createStatement()) {
            statement.executeUpdate("""
                    UPDATE platform.outbox_delivery SET status = 'PENDING', processed_at = NULL
                    WHERE handler = 'analytics.movements'
                      AND event_id IN (SELECT id FROM platform.outbox_event WHERE payload -> 'source' ->> 'ownerUserId' = '%s')"""
                    .formatted(anna.userId()));
        }
        worker.drain();

        assertThat(rows(anna)).isEqualTo(before);
        assertThat(categories(json(get(anna, "/api/v1/analytics/spending?month=2027-05")))).containsExactly("LEISURE 15.00 1.0000 1");
    }

    @Test
    void aReversalNetsTheSpendingOfTheOriginalCategoryInTheMonthOfTheReversal() {
        // DI-28. The ledger has no reversal command yet (M7): the facts are given to the projector directly,
        // as the event of a reversal would carry them.
        UUID user = UUID.randomUUID();
        UUID account = UUID.randomUUID();
        UUID original = UUID.randomUUID();
        UUID reversal = UUID.randomUUID();
        UUID payee = UUID.randomUUID();
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);

        // The reversal arrives first: the projector refuses it, so the outbox will try again later.
        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> projector.project(new EntryFact(-2, account, user,
                payee, reversal, "REVERSAL", "CREDIT", 5_000, "EUR", null, original, Instant.parse("2027-08-02T10:00:00Z")))))
                .isInstanceOf(MovementProjector.OriginalNotProjectedYet.class);

        transaction.executeWithoutResult(status -> {
            projector.project(new EntryFact(-1, account, user, payee, original, "TRANSFER", "DEBIT", 5_000, "EUR", "DINING",
                    null, Instant.parse("2027-07-30T20:00:00Z")));
            projector.project(new EntryFact(-2, account, user, payee, reversal, "REVERSAL", "CREDIT", 5_000, "EUR", null,
                    original, Instant.parse("2027-08-02T10:00:00Z")));
        });
        AnalyticsReports reports = reportsBean();
        assertThat(reports.spending(user, null, java.time.YearMonth.of(2027, 7)).total()).isEqualTo(Money.of(5_000, "EUR"));
        assertThat(reports.spending(user, null, java.time.YearMonth.of(2027, 8)).categories())
                .as("the refund lowers dining in August; it is not income")
                .singleElement().satisfies(category -> {
                    assertThat(category.category()).isEqualTo("DINING");
                    assertThat(category.amount()).isEqualTo(Money.of(-5_000, "EUR"));
                });
    }

    @Test
    void aRebuildGivesBackTheProjectionTheEventsBuiltWhateverWasWrongWithIt() throws SQLException {
        // DI-27, RC-22: a missing row, a wrong row and a row that should not exist.
        at("2027-06-01T09:00:00Z");
        deposit(annaMain, 50_000, "Stipendio");
        pay(annaMain, bobAccountNumber, "30.00", "GROCERIES");
        pay(annaMain, bobAccountNumber, "45.00", "TRANSPORT");
        pay(annaMain, accountNumber(anna, annaSavings), "100.00", null);
        worker.drain();
        List<String> built = snapshot(anna);
        assertThat(built).hasSize(5);

        try (Connection app = database.connectAsApp(); Statement statement = app.createStatement()) {
            statement.executeUpdate("DELETE FROM analytics.movement WHERE user_id = '%s' AND category = 'GROCERIES'".formatted(anna.userId()));
            statement.executeUpdate("DELETE FROM analytics.movement WHERE user_id = '%s' AND category = 'TRANSPORT'".formatted(anna.userId()));
            statement.executeUpdate("""
                    INSERT INTO analytics.movement (entry_id, user_id, account_id, transfer_id, direction, amount_minor, currency,
                                                    category, internal, booked_at, booked_on)
                    SELECT max(entry_id) + 1000000, '%s', gen_random_uuid(), gen_random_uuid(), 'DEBIT', 4500, 'EUR', 'HEALTH',
                           false, now(), current_date FROM analytics.movement""".formatted(anna.userId()));
            statement.executeUpdate("""
                    INSERT INTO analytics.movement (entry_id, user_id, account_id, transfer_id, direction, amount_minor, currency,
                                                    category, internal, booked_at, booked_on)
                    SELECT max(entry_id) + 2000000, '%s', gen_random_uuid(), gen_random_uuid(), 'DEBIT', 99900, 'EUR', 'SHOPPING',
                           false, now(), current_date FROM analytics.movement""".formatted(anna.userId()));
        }
        assertThat(snapshot(anna)).isNotEqualTo(built);

        rebuild.rebuild();

        assertThat(snapshot(anna)).isEqualTo(built);
    }

    @Test
    void aBackfillAddsTheMovementsThatHaveNoEventAndNothingTwice() throws SQLException {
        // Entries posted before the projection existed have no event: as if their rows had never been written.
        at("2027-09-01T09:00:00Z");
        deposit(annaMain, 30_000, "Stipendio");
        pay(annaMain, bobAccountNumber, "25.00", "HEALTH");
        worker.drain();
        List<String> built = snapshot(anna);
        try (Connection app = database.connectAsApp(); Statement statement = app.createStatement()) {
            statement.executeUpdate("DELETE FROM analytics.movement WHERE user_id = '%s'".formatted(anna.userId()));
        }
        assertThat(snapshot(anna)).isEmpty();

        assertThat(rebuild.backfill()).isGreaterThanOrEqualTo(built.size());
        assertThat(snapshot(anna)).isEqualTo(built);
        assertThat(rebuild.backfill()).as("a second backfill finds nothing missing").isZero();
        assertThat(snapshot(anna)).isEqualTo(built);
    }

    @Test
    void theReportsAreOnlyTheCallersAndRefuseWhatTheyDoNotUnderstand() {
        Signed other = identity.signUp();

        MvcTestResult foreign = get(other, "/api/v1/analytics/spending?accountId=" + annaMain);
        assertThat(foreign).hasStatus(404);
        assertThat(json(foreign).path("code").asString()).isEqualTo("RESOURCE_NOT_FOUND");
        for (String invalid : List.of("/api/v1/analytics/spending?month=2027-13", "/api/v1/analytics/spending?mese=2027-01",
                "/api/v1/analytics/cashflow?months=0", "/api/v1/analytics/cashflow?months=25", "/api/v1/analytics/cashflow?user="
                        + anna.userId())) {
            MvcTestResult refused = get(anna, invalid);
            assertThat(refused).as(invalid).hasStatus(400);
        }
        assertThat(mvc.get().uri("/api/v1/analytics/spending")).hasStatus(401);
        assertThat(json(get(other, "/api/v1/analytics/spending")).path("categories")).as("a new user has spent nothing").isEmpty();
    }

    // --- helpers -----------------------------------------------------------------------------

    @Autowired
    private AnalyticsReports reports;

    private AnalyticsReports reportsBean() {
        return reports;
    }

    /**
     * Moves the clock and signs Anna in again: an access token issued at the real time would be expired
     * for a clock set in the future.
     */
    private void at(String instant) {
        clock.fixAt(Instant.parse(instant));
        anna = identity.signIn(anna.email());
    }

    private static List<String> categories(JsonNode report) {
        List<String> lines = new ArrayList<>();
        report.path("categories").forEach(category -> lines.add("%s %s %s %d".formatted(category.path("category").asString(),
                category.path("amount").path("amount").asString(), category.path("share").asString(),
                category.path("movementCount").asLong())));
        return lines;
    }

    private void deposit(String accountId, long cents, String description) {
        posting.post(new PostingCommand.Deposit(UUID.fromString(accountId), Money.of(cents, "EUR"), Channel.OPERATOR, null,
                description, null));
    }

    private void pay(String fromAccountId, String toAccountNumber, String amount, String category) {
        String categoryField = category == null ? "" : ", \"category\": \"" + category + "\"";
        MvcTestResult result = mvc.post().uri("/api/v1/transfers").header("Authorization", "Bearer " + anna.accessToken())
                .header("Idempotency-Key", UUID.randomUUID().toString()).contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"sourceAccountId": "%s", "destinationAccountNumber": "%s",
                         "amount": {"amount": "%s", "currency": "EUR"}%s}""".formatted(fromAccountId, toAccountNumber, amount, categoryField))
                .exchange();
        assertThat(result).hasStatus(201);
    }

    private String openAccount(Signed user, String product) {
        MvcTestResult opened = mvc.post().uri("/api/v1/accounts").header("Authorization", "Bearer " + user.accessToken())
                .header("Idempotency-Key", UUID.randomUUID().toString()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"product\": \"" + product + "\"}").exchange();
        return json(opened).path("id").asString();
    }

    private String accountNumber(Signed owner, String accountId) {
        return json(get(owner, "/api/v1/accounts/" + accountId)).path("accountNumber").asString();
    }

    private MvcTestResult get(Signed user, String path) {
        return mvc.get().uri(path).header("Authorization", "Bearer " + user.accessToken()).exchange();
    }

    private long rows(Signed user) throws SQLException {
        return snapshot(user).size();
    }

    /** Every row of the user's projection, as text, in entry order. */
    private List<String> snapshot(Signed user) throws SQLException {
        try (Connection app = database.connectAsApp();
                PreparedStatement query = app.prepareStatement("""
                        SELECT entry_id || ' ' || direction || ' ' || amount_minor || ' ' || coalesce(category, '-') || ' '
                               || internal || ' ' || booked_on
                        FROM analytics.movement WHERE user_id = ?::uuid ORDER BY entry_id""")) {
            query.setString(1, user.userId());
            List<String> rows = new ArrayList<>();
            try (ResultSet row = query.executeQuery()) {
                while (row.next()) {
                    rows.add(row.getString(1));
                }
            }
            return rows;
        }
    }
}
