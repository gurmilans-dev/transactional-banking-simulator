package io.github.gurmilansdev.bankingsim;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.github.gurmilansdev.bankingsim.identity.IdentityClient;
import io.github.gurmilansdev.bankingsim.identity.IdentityClient.Signed;
import io.github.gurmilansdev.bankingsim.ledger.AccountProduct;
import io.github.gurmilansdev.bankingsim.ledger.AccountSummary;
import io.github.gurmilansdev.bankingsim.ledger.Channel;
import io.github.gurmilansdev.bankingsim.ledger.LedgerAccountsApi;
import io.github.gurmilansdev.bankingsim.ledger.LedgerPostingApi;
import io.github.gurmilansdev.bankingsim.ledger.LedgerReconciliationApi;
import io.github.gurmilansdev.bankingsim.ledger.LedgerReconciliationApi.Report;
import io.github.gurmilansdev.bankingsim.ledger.PostingCommand;
import io.github.gurmilansdev.bankingsim.platform.outbox.OutboxWorker;
import io.github.gurmilansdev.bankingsim.platform.web.ApplicationException;
import io.github.gurmilansdev.bankingsim.shared.Money;
import io.github.gurmilansdev.bankingsim.support.IntegrationTest;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The application's metrics (architecture §12.2, M9): each one moves when what it measures happens,
 * and only then; and what Prometheus reads carries no identifier, only labels from closed sets.
 */
@IntegrationTest
class MetricsIT {

    private static final String ANALYTICS = "analytics.movements";

    private static final Pattern UUID_TEXT =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private static final Pattern ACCOUNT_NUMBER = Pattern.compile("FB\\d{14}");

    private static final Pattern EMAIL = Pattern.compile("[\\w.+-]+@[\\w-]+\\.[\\w.]+");

    /** Every label name a series of the application may carry. Anything else is a new label someone must justify. */
    private static final Set<String> ALLOWED_LABELS = Set.of("application", "type", "channel", "currency", "reason",
            "outcome", "status", "handler", "operation", "le");

    private final HttpClient http = HttpClient.newHttpClient();

    @LocalServerPort
    private int port;

    @Autowired
    private MeterRegistry meters;

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private LedgerAccountsApi accounts;

    @Autowired
    private LedgerPostingApi posting;

    @Autowired
    private LedgerReconciliationApi reconciliation;

    @Autowired
    private OutboxWorker worker;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    void aCommittedTransferIsCountedWithItsAmountAndARolledBackOneIsNot() {
        AccountSummary source = fundedAccount(10_000);
        AccountSummary destination = fundedAccount(0);
        double posted = counter("bankingsim.transfers.posted", "type", "TRANSFER", "channel", "WEB");
        double amount = counter("bankingsim.transfers.amount", "type", "TRANSFER", "channel", "WEB", "currency", "EUR");
        long timed = timerCount("bankingsim.transfer.duration", "outcome", "posted");
        long lockWaits = timerCount("bankingsim.ledger.lock.wait");

        posting.post(transfer(source, destination, 2_500));

        assertThat(counter("bankingsim.transfers.posted", "type", "TRANSFER", "channel", "WEB")).isEqualTo(posted + 1);
        assertThat(counter("bankingsim.transfers.amount", "type", "TRANSFER", "channel", "WEB", "currency", "EUR"))
                .as("in cents").isEqualTo(amount + 2_500);
        assertThat(timerCount("bankingsim.transfer.duration", "outcome", "posted")).isEqualTo(timed + 1);
        assertThat(timerCount("bankingsim.ledger.lock.wait")).isEqualTo(lockWaits + 1);

        // Joined to a transaction that is then rolled back: the posting ran, but nothing was posted.
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            posting.post(transfer(source, destination, 1_000));
            status.setRollbackOnly();
        });

        assertThat(counter("bankingsim.transfers.posted", "type", "TRANSFER", "channel", "WEB"))
                .as("counted at commit, never at rollback").isEqualTo(posted + 1);
        assertThat(counter("bankingsim.transfers.amount", "type", "TRANSFER", "channel", "WEB", "currency", "EUR"))
                .isEqualTo(amount + 2_500);
    }

    @Test
    void aRefusedTransferIsCountedByItsErrorCode() {
        AccountSummary source = fundedAccount(1_000);
        AccountSummary destination = fundedAccount(0);
        double refused = counter("bankingsim.transfers.rejected", "reason", "INSUFFICIENT_FUNDS");
        long timed = timerCount("bankingsim.transfer.duration", "outcome", "rejected");

        assertThatThrownBy(() -> posting.post(transfer(source, destination, 5_000)))
                .isInstanceOf(ApplicationException.class);

        assertThat(counter("bankingsim.transfers.rejected", "reason", "INSUFFICIENT_FUNDS")).isEqualTo(refused + 1);
        assertThat(timerCount("bankingsim.transfer.duration", "outcome", "rejected")).isEqualTo(timed + 1);
    }

    @Test
    void theSeriesOfAClosedSetExistBeforeTheirFirstEvent() {
        // A counter born at its first event starts at 1, and Prometheus's increase() misses that event:
        // the first refusal of a kind would never reach a dashboard. So they are registered at startup.
        assertThat(meters.find("bankingsim.transfers.posted").tags("type", "REVERSAL", "channel", "OPERATOR").counter()).isNotNull();
        assertThat(meters.find("bankingsim.transfers.amount").tags("type", "WITHDRAWAL", "currency", "EUR").counter()).isNotNull();
        assertThat(meters.find("bankingsim.transfers.rejected").tag("reason", "ACCOUNT_BUSY").counter()).isNotNull();
        assertThat(meters.find("bankingsim.reconciliation.runs").tag("status", "FAILED").counter()).isNotNull();
        assertThat(meters.find("bankingsim.auth.logins").tag("outcome", "BUSY").counter()).isNotNull();
        assertThat(meters.find("bankingsim.auth.refreshes").tag("outcome", "REUSE_DETECTED").counter()).isNotNull();
        assertThat(meters.find("bankingsim.outbox.deliveries").tags("handler", ANALYTICS, "outcome", "dead").counter()).isNotNull();
    }

    @Test
    void aSeedStepAlreadyAppliedIsNotARefusal() {
        // The demo seed and the history generator state the entry sequence they expect: finding the account
        // further on means "already done" at every restart, and must not show up as refused transfers.
        AccountSummary account = fundedAccount(1_000);
        double refused = counter("bankingsim.transfers.rejected", "reason", "CONCURRENT_MODIFICATION");
        long applied = timerCount("bankingsim.transfer.duration", "outcome", "already_applied");

        assertThatThrownBy(() -> posting.post(new PostingCommand.Deposit(account.id(), Money.of(500, "EUR"),
                Channel.OPERATOR, null, "seed", 0L))).isInstanceOf(ApplicationException.class);

        assertThat(counter("bankingsim.transfers.rejected", "reason", "CONCURRENT_MODIFICATION")).isEqualTo(refused);
        assertThat(timerCount("bankingsim.transfer.duration", "outcome", "already_applied")).isEqualTo(applied + 1);
    }

    @Test
    void theOutboxGaugesFollowTheQueueAndTheDeliveriesAreTimed() {
        // Other tests may leave deliveries that are not due yet (a clock fixed ahead, a backoff): the queue
        // is shared, so the assertions are about the change this test makes, never about an empty queue.
        drainAll();
        AccountSummary account = fundedAccount(0);
        double pending = gauge("bankingsim.outbox.pending", "handler", ANALYTICS);

        posting.post(new PostingCommand.Deposit(account.id(), Money.of(700, "EUR"), Channel.OPERATOR, null, "metrics", null));

        assertThat(gauge("bankingsim.outbox.pending", "handler", ANALYTICS)).as("read from the table").isEqualTo(pending + 1);
        assertThat(gauge("bankingsim.outbox.oldest.pending.age", "handler", ANALYTICS)).isNotNaN().isGreaterThanOrEqualTo(0);
        double done = counter("bankingsim.outbox.deliveries", "handler", ANALYTICS, "outcome", "done");
        long lags = timerCount("bankingsim.outbox.lag", "handler", ANALYTICS);

        drainAll();

        // At most what was there: this delivery is done, and others may have become due and been delivered.
        assertThat(gauge("bankingsim.outbox.pending", "handler", ANALYTICS)).isLessThanOrEqualTo(pending);
        assertThat(counter("bankingsim.outbox.deliveries", "handler", ANALYTICS, "outcome", "done")).isGreaterThanOrEqualTo(done + 1);
        assertThat(timerCount("bankingsim.outbox.lag", "handler", ANALYTICS)).isGreaterThanOrEqualTo(lags + 1);
        assertThat(gauge("bankingsim.outbox.dead", "handler", ANALYTICS)).isNotNaN();
    }

    @Test
    void theReconciliationGaugesShowTheLatestRun() {
        // Whether it passes depends on what other tests left in the shared database: the gauge must say
        // what this run found, whichever it is.
        double runs = counter("bankingsim.reconciliation.runs", "status", "PASSED")
                + counter("bankingsim.reconciliation.runs", "status", "FAILED");

        Report report = reconciliation.reconcile("MetricsIT");

        assertThat(gauge("bankingsim.reconciliation.mismatches")).isEqualTo(report.mismatches().size());
        assertThat(gauge("bankingsim.reconciliation.last.run.age")).isNotNaN().isGreaterThanOrEqualTo(0);
        assertThat(counter("bankingsim.reconciliation.runs", "status", "PASSED")
                + counter("bankingsim.reconciliation.runs", "status", "FAILED")).isEqualTo(runs + 1);
        assertThat(counter("bankingsim.reconciliation.runs", "status", report.status().name())).isPositive();
    }

    @Test
    void signInsRefreshesAndReplaysAreCountedByOutcome() {
        IdentityClient identity = new IdentityClient(mvc);
        String email = IdentityClient.uniqueEmail();
        identity.register(email, IdentityClient.PASSWORD);
        double failed = counter("bankingsim.auth.logins", "outcome", "INVALID_CREDENTIALS");
        double succeeded = counter("bankingsim.auth.logins", "outcome", "SUCCEEDED");
        double refreshed = counter("bankingsim.auth.refreshes", "outcome", "REFRESHED");

        identity.login(email, "not-the-password-at-all");
        Signed user = identity.signIn(email);
        identity.refresh(user.refreshToken(), IdentityClient.ORIGIN);

        assertThat(counter("bankingsim.auth.logins", "outcome", "INVALID_CREDENTIALS")).isEqualTo(failed + 1);
        assertThat(counter("bankingsim.auth.logins", "outcome", "SUCCEEDED")).isEqualTo(succeeded + 1);
        assertThat(counter("bankingsim.auth.refreshes", "outcome", "REFRESHED")).isEqualTo(refreshed + 1);

        double replays = counter("bankingsim.idempotency.replays", "operation", "accounts.open");
        String key = UUID.randomUUID().toString();
        openAccount(user, key);
        assertThat(counter("bankingsim.idempotency.replays", "operation", "accounts.open"))
                .as("a first execution is no replay").isEqualTo(replays);
        openAccount(user, key);
        assertThat(counter("bankingsim.idempotency.replays", "operation", "accounts.open")).isEqualTo(replays + 1);
    }

    @Test
    void theScrapeExposesTheMetricsWithoutIdentifiersOrPersonalData() throws Exception {
        // Requests whose paths and bodies hold identifiers, so they would show if a label took the raw path.
        IdentityClient identity = new IdentityClient(mvc);
        Signed user = identity.signUp();
        AccountSummary account = fundedAccount(5_000);
        posting.post(transfer(account, fundedAccount(0), 100));
        get("/api/v1/accounts/" + account.id(), user.accessToken());
        get("/api/v1/accounts/" + UUID.randomUUID(), user.accessToken());
        get("/api/v1/no-such-thing/" + account.accountNumber(), user.accessToken());

        HttpResponse<String> scrape = get("/actuator/prometheus", null);

        assertThat(scrape.statusCode()).as("read by Prometheus without credentials").isEqualTo(200);
        String text = scrape.body();
        assertThat(text).contains("bankingsim_transfers_posted_total{", "bankingsim_transfers_amount_cents_total{",
                "bankingsim_transfer_duration_seconds_bucket{", "bankingsim_ledger_lock_wait_seconds_bucket{",
                "bankingsim_outbox_pending{", "bankingsim_reconciliation_mismatches{",
                "hikaricp_connections_active{", "hikaricp_connections_pending{",
                "http_server_requests_seconds_bucket{", "jvm_threads_live_threads{");
        assertThat(text).contains("uri=\"/api/v1/accounts/{accountId}\"");
        assertThat(UUID_TEXT.matcher(text).find()).as("no UUID in any series").isFalse();
        // The disk gauges stay, but name the configured directory: an absolute path would show the machine's
        // user and folders, and would make this test depend on where the project is checked out.
        assertThat(text).containsPattern("disk_free_bytes\\{[^}]*path=\"\\.\"");
        assertThat(ACCOUNT_NUMBER.matcher(text).find()).as("no account number in any series").isFalse();
        assertThat(EMAIL.matcher(text).find()).as("no email address in any series").isFalse();
        assertThat(bankingsimLabelNames(text)).isSubsetOf(ALLOWED_LABELS);

        assertThat(get("/actuator/metrics", null).statusCode()).as("not exposed").isEqualTo(401);
        assertThat(get("/actuator/prometheus", user.accessToken()).statusCode()).isEqualTo(200);
    }

    // --- helpers -----------------------------------------------------------------------------

    private AccountSummary fundedAccount(long cents) {
        AccountSummary account = accounts.openCustomerAccount(UUID.randomUUID(), AccountProduct.CHECKING, "Metrics", "EUR");
        if (cents > 0) {
            posting.post(new PostingCommand.Deposit(account.id(), Money.of(cents, "EUR"), Channel.OPERATOR, null,
                    "funding", null));
        }
        return accounts.account(account.id()).orElseThrow();
    }

    private static PostingCommand transfer(AccountSummary from, AccountSummary to, long cents) {
        return new PostingCommand.CustomerTransfer(from.ownerUserId(), from.id(), to.accountNumber(),
                Money.of(cents, "EUR"), "metrics", null, Channel.WEB);
    }

    private void openAccount(Signed user, String key) {
        assertThat(mvc.post().uri("/api/v1/accounts").header("Authorization", "Bearer " + user.accessToken())
                .header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON)
                .content("{\"product\": \"CHECKING\"}")).hasStatus(201);
    }

    private void drainAll() {
        while (worker.drain() > 0) {
            // until nothing is due
        }
    }

    private double counter(String name, String... tags) {
        Counter counter = meters.find(name).tags(tags).counter();
        return counter == null ? 0 : counter.count();
    }

    private long timerCount(String name, String... tags) {
        Timer timer = meters.find(name).tags(tags).timer();
        return timer == null ? 0 : timer.count();
    }

    private double gauge(String name, String... tags) {
        Gauge gauge = meters.find(name).tags(tags).gauge();
        assertThat(gauge).as(name + " is registered").isNotNull();
        return gauge.value();
    }

    private HttpResponse<String> get(String path, String accessToken) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET();
        if (accessToken != null) {
            request.header("Authorization", "Bearer " + accessToken);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    /** The label names of every bankingsim_ series in the scrape. */
    private static Set<String> bankingsimLabelNames(String scrape) {
        Set<String> names = new TreeSet<>();
        Pattern label = Pattern.compile("(\\w+)=\"");
        for (String line : scrape.lines().toList()) {
            if (line.startsWith("bankingsim_") && line.contains("{")) {
                Matcher matcher = label.matcher(line.substring(line.indexOf('{'), line.lastIndexOf('}')));
                while (matcher.find()) {
                    names.add(matcher.group(1));
                }
            }
        }
        return names;
    }
}
