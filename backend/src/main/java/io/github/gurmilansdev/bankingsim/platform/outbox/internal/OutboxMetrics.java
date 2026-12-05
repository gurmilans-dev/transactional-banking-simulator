package io.github.gurmilansdev.bankingsim.platform.outbox.internal;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import io.github.gurmilansdev.bankingsim.platform.metrics.CachedGauges;
import io.github.gurmilansdev.bankingsim.platform.outbox.OutboxHandler;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The metrics of the outbox (architecture §12.2). The state of the queue is read from the table, not
 * counted in memory: it includes what other instances published and what was there before this one
 * started. The label is the handler's name, one of the consumers defined in code.
 */
@Component
class OutboxMetrics {

    private static final List<String> OUTCOMES = List.of("done", "retry", "dead");

    private final MeterRegistry meters;

    private final JdbcClient jdbc;

    private final Clock clock;

    OutboxMetrics(MeterRegistry meters, JdbcClient jdbc, Clock clock, OutboxHandlers handlers,
            @Value("${bankingsim.metrics.gauge-refresh:5s}") Duration gaugeRefresh) {
        this.meters = meters;
        this.jdbc = jdbc;
        this.clock = clock;
        CachedGauges<Map<String, Queue>> queues = new CachedGauges<>(this::readQueues, gaugeRefresh);
        // strongReference: a gauge holds its object weakly by default, and nothing else holds this one.
        for (OutboxHandler handler : handlers.all()) {
            String name = handler.name();
            // From the start at zero, so that increase() sees the first delivery of each outcome too.
            for (String outcome : OUTCOMES) {
                deliveries(name, outcome);
            }
            Gauge.builder("bankingsim.outbox.pending", queues, gauges -> gauges.value(all -> queue(all, name).pending()))
                    .description("Deliveries waiting to be processed, retries included")
                    .tag("handler", name).strongReference(true).register(meters);
            Gauge.builder("bankingsim.outbox.dead", queues, gauges -> gauges.value(all -> queue(all, name).dead()))
                    .description("Deliveries given up after the maximum attempts: an operator must look at them")
                    .tag("handler", name).strongReference(true).register(meters);
            Gauge.builder("bankingsim.outbox.oldest.pending.age", queues,
                            gauges -> gauges.value(all -> age(queue(all, name).oldestPending())))
                    .description("Seconds since the oldest pending event occurred; 0 with an empty queue")
                    .baseUnit("seconds").tag("handler", name).strongReference(true).register(meters);
        }
    }

    /** A delivery committed: how long after the fact it was applied (NFR-P4). */
    void delivered(String handler, Instant occurredAt, Instant deliveredAt) {
        deliveries(handler, "done").increment();
        Timer.builder("bankingsim.outbox.lag").description("Time from the event to its delivery to the handler")
                .tag("handler", handler)
                .register(meters).record(Duration.between(occurredAt, deliveredAt));
    }

    /** A failure recorded: retried later, or given up ({@code dead}). */
    void failed(String handler, boolean dead) {
        deliveries(handler, dead ? "dead" : "retry").increment();
    }

    private Counter deliveries(String handler, String outcome) {
        return Counter.builder("bankingsim.outbox.deliveries").description("Outbox deliveries attempted, by outcome")
                .tag("handler", handler).tag("outcome", outcome)
                .register(meters);
    }

    private record Queue(long pending, long dead, @Nullable Instant oldestPending) {
    }

    private static final Queue EMPTY = new Queue(0, 0, null);

    private static Queue queue(Map<String, Queue> all, String handler) {
        return all.getOrDefault(handler, EMPTY);
    }

    private double age(@Nullable Instant oldest) {
        return oldest == null ? 0 : Math.max(0, Duration.between(oldest, clock.instant()).toMillis() / 1000.0);
    }

    /** One query for every gauge: the partial indexes on PENDING and DEAD keep it off the delivered rows. */
    private Map<String, Queue> readQueues() {
        Map<String, Queue> queues = new HashMap<>();
        jdbc.sql("""
                SELECT d.handler,
                       count(*) FILTER (WHERE d.status = 'PENDING') AS pending,
                       count(*) FILTER (WHERE d.status = 'DEAD') AS dead,
                       min(e.occurred_at) FILTER (WHERE d.status = 'PENDING') AS oldest_pending
                FROM platform.outbox_delivery d JOIN platform.outbox_event e ON e.id = d.event_id
                WHERE d.status IN ('PENDING', 'DEAD')
                GROUP BY d.handler""")
                .query(row -> {
                    var oldest = row.getTimestamp("oldest_pending");
                    queues.put(row.getString("handler"), new Queue(row.getLong("pending"), row.getLong("dead"),
                            oldest == null ? null : oldest.toInstant()));
                });
        return queues;
    }
}
