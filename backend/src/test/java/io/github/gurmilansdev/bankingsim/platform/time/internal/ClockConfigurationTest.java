package io.github.gurmilansdev.bankingsim.platform.time.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

class ClockConfigurationTest {

    @Test
    void theApplicationClockFollowsTheSystemTimeInUtc() {
        Clock clock = new ClockConfiguration().clock();

        Instant before = Instant.now();
        Instant read = clock.instant();
        Instant after = Instant.now();

        assertThat(clock.getZone()).isEqualTo(ZoneOffset.UTC);
        assertThat(read).isBetween(before, after);
    }
}
