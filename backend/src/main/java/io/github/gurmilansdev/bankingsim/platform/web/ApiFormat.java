package io.github.gurmilansdev.bankingsim.platform.web;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/**
 * The formats of the API (specification §1): instants in ISO 8601, UTC, with exactly three
 * decimals ({@code 2026-11-14T10:15:30.123Z}), unlike {@code Instant.toString()}, which drops
 * trailing zeros.
 */
public final class ApiFormat {

    private static final DateTimeFormatter INSTANT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

    private ApiFormat() {
    }

    public static String instant(Instant instant) {
        return INSTANT.format(instant);
    }
}
