package io.github.gurmilansdev.bankingsim;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import io.github.gurmilansdev.bankingsim.support.IntegrationTest;
import io.github.gurmilansdev.bankingsim.support.TestClock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

@IntegrationTest
class ClockIT {

    private static final Instant FIXED = Instant.parse("2026-10-31T23:30:00Z");

    @Autowired
    private Clock clock;

    @Autowired
    private TestClock testClock;

    @Autowired
    private ApplicationContext context;

    @AfterEach
    void resetTheSharedClock() {
        testClock.reset();
    }

    @Test
    void theApplicationDefinesAUtcClock() {
        Clock applicationClock = context.getBean("clock", Clock.class);

        assertThat(applicationClock).isNotInstanceOf(TestClock.class);
        assertThat(applicationClock.getZone()).isEqualTo(ZoneOffset.UTC);
    }

    @Test
    void injectionGetsTheTestClockWhichATestCanFixAndAdvance() {
        assertThat(clock).isSameAs(testClock);

        testClock.fixAt(FIXED);
        assertThat(clock.instant()).isEqualTo(FIXED);

        testClock.advance(Duration.ofHours(25));
        assertThat(clock.instant()).isEqualTo(FIXED.plus(Duration.ofHours(25)));
        assertThat(clock.getZone()).isEqualTo(ZoneOffset.UTC);
    }
}
