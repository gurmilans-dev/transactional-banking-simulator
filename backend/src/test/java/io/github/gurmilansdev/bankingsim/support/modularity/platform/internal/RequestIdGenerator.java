package io.github.gurmilansdev.bankingsim.support.modularity.platform.internal;

import io.github.gurmilansdev.bankingsim.support.modularity.platform.web.RequestId;

/**
 * Fixture: {@code public} for the Java compiler, but in a sub-package that is not a named
 * interface, so internal to the module for the architecture check.
 */
public final class RequestIdGenerator {

    private RequestIdGenerator() {
    }

    public static RequestId next() {
        return new RequestId("fixture");
    }
}
