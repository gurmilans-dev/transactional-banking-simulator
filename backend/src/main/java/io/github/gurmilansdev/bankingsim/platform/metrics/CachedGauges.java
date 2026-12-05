package io.github.gurmilansdev.bankingsim.platform.metrics;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.function.ToDoubleFunction;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A set of gauge values read together from the database, at most once per interval however many
 * gauges and scrapes ask for them. A gauge that queried on every read would multiply the queries by
 * the number of gauges and of scrapers.
 *
 * <p>The interval is measured on the machine's monotonic clock, not on the application's {@code Clock}:
 * it is about how often the database is queried, not about business time, and a clock fixed in tests
 * would otherwise never let it expire.
 *
 * <p>No lock: two scrapes at once may both refresh, which costs one query more and is harmless. A
 * failed read (the database is down) gives no value rather than a stale one: the gauges report NaN,
 * which Prometheus shows as missing data instead of a reassuring number.
 *
 * @param <T> the values read together
 */
public final class CachedGauges<T> {

    private static final Logger log = LoggerFactory.getLogger(CachedGauges.class);

    private record Reading<T>(long atNanos, T values) {
    }

    private final Supplier<T> read;

    private final long intervalNanos;

    private final AtomicReference<Reading<T>> last = new AtomicReference<>();

    private volatile boolean failing;

    public CachedGauges(Supplier<T> read, Duration interval) {
        this.read = read;
        this.intervalNanos = interval.toNanos();
    }

    /** The value of one gauge, from the current reading; NaN if the values cannot be read. */
    public double value(ToDoubleFunction<T> gauge) {
        Reading<T> reading = last.get();
        long now = System.nanoTime();
        if (reading == null || now - reading.atNanos() > intervalNanos) {
            try {
                reading = new Reading<>(now, read.get());
                last.set(reading);
                failing = false;
            }
            catch (RuntimeException ex) {
                // Once per outage, not once per scrape.
                if (!failing) {
                    failing = true;
                    log.warn("Gauge values could not be read: the gauges report no value until they can", ex);
                }
                last.set(null);
                return Double.NaN;
            }
        }
        return gauge.applyAsDouble(reading.values());
    }
}
