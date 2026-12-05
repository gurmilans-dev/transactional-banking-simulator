package io.github.gurmilansdev.bankingsim.shared;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.UUID;

/**
 * UUID version 7 (RFC 9562), the identifiers of the resources exposed by the API (domain model §4):
 * the first 48 bits are the Unix time in milliseconds, so new rows land at the end of the index;
 * the remaining 74 bits are random, so identifiers cannot be enumerated.
 */
public final class Uuids {

    private static final SecureRandom RANDOM = new SecureRandom();

    private Uuids() {
    }

    public static UUID v7(Instant now) {
        long millis = now.toEpochMilli();
        long mostSignificant = (millis << 16) | 0x7000L | RANDOM.nextInt(1 << 12);
        long leastSignificant = (RANDOM.nextLong() & 0x3FFF_FFFF_FFFF_FFFFL) | 0x8000_0000_0000_0000L;
        return new UUID(mostSignificant, leastSignificant);
    }
}
