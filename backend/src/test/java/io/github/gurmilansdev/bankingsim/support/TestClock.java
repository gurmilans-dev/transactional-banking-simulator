package io.github.gurmilansdev.bankingsim.support;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

/**
 * The clock of the integration tests: it follows the system clock, in UTC, until a test fixes or
 * advances it. A test that changes it calls {@link #reset()} afterwards, because the application
 * context, and so this bean, is shared by every integration test.
 */
public final class TestClock extends Clock {

    // volatile: the test thread sets it, the threads serving requests read it.
    private volatile Clock delegate = Clock.systemUTC();

    public void fixAt(Instant instant) {
        delegate = Clock.fixed(instant, ZoneOffset.UTC);
    }

    public void advance(Duration duration) {
        delegate = Clock.offset(delegate, duration);
    }

    public void reset() {
        delegate = Clock.systemUTC();
    }

    @Override
    public ZoneId getZone() {
        return delegate.getZone();
    }

    @Override
    public Clock withZone(ZoneId zone) {
        return delegate.withZone(zone);
    }

    @Override
    public Instant instant() {
        return delegate.instant();
    }
}
