package io.github.gurmilansdev.bankingsim.ledger.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import io.github.gurmilansdev.bankingsim.ledger.Channel;
import io.github.gurmilansdev.bankingsim.ledger.TransferType;
import io.github.gurmilansdev.bankingsim.platform.metrics.AfterCommit;
import io.github.gurmilansdev.bankingsim.platform.metrics.CachedGauges;
import io.github.gurmilansdev.bankingsim.platform.web.ErrorCode;
import io.github.gurmilansdev.bankingsim.shared.Money;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The metrics of the ledger (architecture §12.2). Labels: the type and channel of a transfer, the
 * code of a refusal, the outcome of a posting or of a reconciliation. All closed sets defined in code:
 * never an account, a user or an amount.
 */
@Component
class LedgerMetrics {

    /** The codes a posting can be refused with: their series exist from the start. */
    private static final List<ErrorCode> POSTING_REFUSALS = List.of(ErrorCode.UNSUPPORTED_CURRENCY,
            ErrorCode.AMOUNT_LIMIT_EXCEEDED, ErrorCode.SOURCE_ACCOUNT_NOT_FOUND, ErrorCode.DESTINATION_ACCOUNT_NOT_FOUND,
            ErrorCode.DESTINATION_ACCOUNT_UNAVAILABLE, ErrorCode.SAME_ACCOUNT_TRANSFER, ErrorCode.CURRENCY_MISMATCH,
            ErrorCode.ACCOUNT_NOT_ACTIVE, ErrorCode.INSUFFICIENT_FUNDS, ErrorCode.CONCURRENT_MODIFICATION,
            ErrorCode.ACCOUNT_BUSY, ErrorCode.SERVICE_UNAVAILABLE);

    private final MeterRegistry meters;

    private final JdbcClient jdbc;

    private final Clock clock;

    private final Timer lockWait;

    LedgerMetrics(MeterRegistry meters, JdbcClient jdbc, Clock clock, LedgerProperties properties,
            @Value("${bankingsim.metrics.gauge-refresh:5s}") Duration gaugeRefresh) {
        this.meters = meters;
        this.jdbc = jdbc;
        this.clock = clock;
        // Every series of a closed set exists from the start, at zero. A counter born at its first event
        // would start at 1, and Prometheus's increase() cannot see that first increment: the first
        // refusal of a kind, or the first transfer after a restart, would never show on a dashboard.
        for (TransferType type : TransferType.values()) {
            for (Channel channel : Channel.values()) {
                postedCounter(type, channel);
                for (String currency : properties.enabledCurrencies()) {
                    amountCounter(type, channel, currency);
                }
            }
        }
        POSTING_REFUSALS.forEach(this::rejectedCounter);
        List.of("PASSED", "FAILED").forEach(this::runsCounter);
        this.lockWait = Timer.builder("bankingsim.ledger.lock.wait")
                .description("Time spent acquiring the row locks of the two accounts of a posting")
                .register(meters);
        // Read from the table, not counted in memory: the latest run may have been made by another instance,
        // or before this one started.
        CachedGauges<LastRun> lastRun = new CachedGauges<>(this::lastReconciliation, gaugeRefresh);
        // strongReference: a gauge holds its object weakly by default, and nothing else holds this one. It
        // would be collected, and the gauge would report NaN for good.
        Gauge.builder("bankingsim.reconciliation.mismatches", lastRun, gauges -> gauges.value(LastRun::mismatches))
                .description("Mismatches found by the latest reconciliation; absent if none has run")
                .strongReference(true)
                .register(meters);
        Gauge.builder("bankingsim.reconciliation.last.run.age", lastRun, gauges -> gauges.value(this::ageSeconds))
                .description("Seconds since the latest reconciliation finished; absent if none has run")
                .baseUnit("seconds")
                .strongReference(true)
                .register(meters);
    }

    /** A posting written: counted when its transaction commits, never if it is rolled back. */
    void posted(TransferType type, Channel channel, Money amount) {
        AfterCommit.run(() -> {
            postedCounter(type, channel).increment();
            // A counter is a double: exact up to 2^53 minor units, far beyond any amount of the simulation.
            amountCounter(type, channel, amount.currencyCode()).increment((double) amount.amountMinor());
        });
    }

    /** A posting refused by a rule of the ledger, before or under the locks. */
    void rejected(ErrorCode reason) {
        rejectedCounter(reason).increment();
    }

    // Registering an existing meter returns it: these are lookups, not new series.

    private Counter postedCounter(TransferType type, Channel channel) {
        return Counter.builder("bankingsim.transfers.posted").description("Transfers posted and committed")
                .tag("type", type.name()).tag("channel", channel.name())
                .register(meters);
    }

    private Counter amountCounter(TransferType type, Channel channel, String currency) {
        return Counter.builder("bankingsim.transfers.amount").description("Sum of the amounts of the committed transfers")
                .baseUnit("cents").tag("type", type.name()).tag("channel", channel.name()).tag("currency", currency)
                .register(meters);
    }

    private Counter rejectedCounter(ErrorCode reason) {
        return Counter.builder("bankingsim.transfers.rejected").description("Postings refused by the ledger, by error code")
                .tag("reason", reason.name())
                .register(meters);
    }

    private Counter runsCounter(String status) {
        return Counter.builder("bankingsim.reconciliation.runs").description("Reconciliation runs recorded by this instance")
                .tag("status", status)
                .register(meters);
    }

    /** The duration of one posting, whatever its outcome: posted, rejected or failed. */
    void duration(long nanos, String outcome) {
        Timer.builder("bankingsim.transfer.duration").description("Duration of a posting, locks and writes included")
                .tag("outcome", outcome)
                .register(meters).record(Duration.ofNanos(nanos));
    }

    void lockWait(long nanos) {
        lockWait.record(Duration.ofNanos(nanos));
    }

    /** A reconciliation run recorded, by its outcome. */
    void reconciled(String status) {
        runsCounter(status).increment();
    }

    /** The latest run; no run yet is NaN and no instant. */
    private record LastRun(double mismatches, @Nullable Instant finishedAt) {
    }

    private double ageSeconds(LastRun run) {
        Instant finished = run.finishedAt();
        return finished == null ? Double.NaN : Duration.between(finished, clock.instant()).toMillis() / 1000.0;
    }

    private LastRun lastReconciliation() {
        return jdbc.sql("""
                SELECT mismatch_count, finished_at FROM ledger.reconciliation_run
                ORDER BY finished_at DESC LIMIT 1""")
                .query((row, number) -> new LastRun(row.getInt("mismatch_count"),
                        row.getTimestamp("finished_at").toInstant()))
                .optional()
                .orElse(new LastRun(Double.NaN, null));
    }
}
