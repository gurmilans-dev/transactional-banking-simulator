package io.github.gurmilansdev.bankingsim.shared;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class UuidsTest {

    @Test
    void isAVersion7UuidThatStartsWithItsTime() {
        Instant now = Instant.parse("2026-11-15T10:15:30.123Z");

        UUID uuid = Uuids.v7(now);

        assertThat(uuid.version()).isEqualTo(7);
        assertThat(uuid.variant()).isEqualTo(2);
        assertThat(uuid.getMostSignificantBits() >>> 16).isEqualTo(now.toEpochMilli());
    }

    @Test
    void laterIdentifiersSortAfterEarlierOnes() {
        UUID earlier = Uuids.v7(Instant.parse("2026-11-15T10:00:00Z"));
        UUID later = Uuids.v7(Instant.parse("2026-11-15T10:00:01Z"));

        // As strings, the way PostgreSQL orders uuid values: lexicographically by bytes.
        assertThat(later.toString()).isGreaterThan(earlier.toString());
        assertThat(Uuids.v7(Instant.EPOCH)).isNotEqualTo(Uuids.v7(Instant.EPOCH));
    }
}
